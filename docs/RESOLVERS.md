# Direct resolvers

How Trawl resolves links without yt-dlp's extractors, why each route was chosen, and what each one
cannot do. X and TikTok are covered in depth because they are the awkward ones; the rest are listed
in [SUPPORTED-SITES.md](SUPPORTED-SITES.md) and registered in one place, `DirectResolvers`.

Every claim below was measured against the live endpoints before the code was written. The probes
that produced those measurements are in [`tools/`](../tools/) and can be re-run at any time — see
[Verifying this yourself](#verifying-this-yourself).

---

## The shape of it

Every resolver does the same job and none is a downloader:

```
link ──► resolver ──► direct media URL (+ headers, if the CDN needs them)
                          │
                          └──► yt-dlp fetches the bytes
```

**Extraction is ours. The transfer is still yt-dlp's**, and deliberately so. The transfer was never
the broken part, and it is what carries progress reporting, file naming, the history row,
notifications, resume and ffmpeg post-processing. Replacing all of that to save one HTTP GET would
trade a working system for a worse copy of it.

Every resolver returns `null` for every failure — switched off, not a supported link, no media,
endpoint down, endpoint changed. `null` means *hand the original URL to yt-dlp and carry on*, so
the worst case is the behaviour the app had before the resolver existed.

All are **bridges, not features**. They depend on undocumented endpoints and will eventually rot.
Each has a Settings switch that turns it off.

---

## X / Twitter

`app/src/main/java/com/junkfood/seal/util/TwitterCdn.kt`

### Why

yt-dlp's Twitter extractor needs a guest token and increasingly an authenticated session. On a
phone with no cookies it fails often, and confusingly.

### Tier 1 — the site's own guest API

x.com shows a single post to people who are not signed in. Its page asks for a guest token and then
runs one query, and Trawl does the same (`XGuest.kt`):

```
POST https://api.x.com/1.1/guest/activate.json
GET  https://x.com/i/api/graphql/<query id>/TweetResultByRestId?variables=...&features=...
```

The bearer token is the public one the web page ships. It identifies the site, not a person.

Until December 2026 this tier was the embed widget's syndication endpoint. X closed it: measured on
2026-12-22, it answers `403` for every post.

The response carries the full variant ladder, so the picker shows real resolutions. Sizes come from
a `HEAD` per variant: an absent size is honest, a guessed one is not. HLS variants are ignored.

### Tier 2 — a public mirror, for restricted posts

Age-restricted posts come back marked unavailable to signed-out visitors, with no media at all.
There is nothing in the response to parse and no cleverness that changes it.

For those, Trawl falls back to the public [FixTweet](https://github.com/FixTweet/FixTweet)
resolver, which does answer for them and returns the same `video.twimg.com` renditions plus a
variant ladder.

When FixTweet has nothing either, a second mirror is asked, vxTwitter (`XMirror.kt`). Restricted posts
hang on the mirrors alone, and on 2026-12-22 FixTweet answered `404` for one vxTwitter still had. It
names a single rendition instead of the ladder, so it goes last.

**Order matters, and so does the privacy cost.** Tier 1 is a direct request to X and involves
nobody else, so it stays first. The mirror is consulted only after X itself has refused — and even
then only the *lookup* crosses it. The video bytes still come straight from `video.twimg.com`.

> On "how did an assistant inside X get the link when the app could not": it was signed in. That
> is an account, not a technique, and it is not reproducible from an app that is not. The mirror
> is the reproducible equivalent.

### What it cannot do

- Protected (private) accounts, and deleted posts. Neither tier can see those, and the error says so.

---

## TikTok

`app/src/main/java/com/junkfood/seal/util/TikTokCdn.kt`

### Why

yt-dlp's TikTok web path fails with *"Unable to extract universal data for rehydration"* because
TikTok fingerprints the TLS handshake and expects `curl_cffi` impersonation, which the Android
build of yt-dlp does not ship.

### The route, and the three that were rejected

Measured, not assumed:

| Route | Result |
|---|---|
| Desktop page, plain HTTP | `200` with ~1.4 KB — a stub. No data at all. |
| Mobile API (`api22-normal-c-…`) | `200` with an **empty body**, or `429`. Requires request signing (`X-Gorgon`). |
| oEmbed | Works, but metadata only. No video URL. |
| **`m.tiktok.com/v/<id>.html`** | **The full ~290 KB page, rehydration JSON included.** |

So the mobile share page is the way in, and **no WebView is needed** — which was the open question.
A hidden WebView would have worked (a real Chromium engine has a real browser's TLS fingerprint)
but it is a great deal of lifecycle machinery to avoid, and this avoids it.

The **mobile user agent is load-bearing**. The same request with a desktop UA gets the stub.

The video URL is read from `__UNIVERSAL_DATA_FOR_REHYDRATION__`, under
`webapp.reflow.video.detail` on the mobile page (the desktop page uses `webapp.video-detail`; both
are read, so a change of entry point does not break it).

### The part that is not obvious: the URL is session-bound

A `playAddr` fetched this way returns **403 to any client that did not also fetch the page** —
verified, including with a correct `Referer`. It is tied to the cookies TikTok sets on that page
request: `msToken`, `tt_chain_token`, `tt_csrf_token`, `ttwid`.

This is why a TikTok CDN link copied out of a browser appears to "expire in a few hours". It was
never portable in the first place.

Consequently the resolver returns **headers alongside the URL**, and the download replays them.
Resolution and download therefore have to happen close together, and the result is cached for two
minutes rather than X's ten — a stale entry here is not a slow download, it is a 403.

### What it cannot do

- Private, removed or region-locked posts — the page has no `itemStruct` and the resolver says so.

---

## Any other page

When a site's own route and yt-dlp have both failed, Trawl opens the page itself. A site has to give
its own player an address that works, so the player is what Trawl listens to.

### Out of sight

`PageWatch` loads the page in a web view on a private screen, and `page_agent.js` starts its player:
it closes what covers the page, presses play, and waits through an intro. It is silent, and it never
answers a question that is the visitor's to answer, such as an age or a consent.

Android shows which addresses a page asks for, but not what came back. So every address that could be
a video is asked for once more and has to prove it: a playlist has to read like one, and a file has to
start like one. Protected and live video is left alone.

Which find is the page's own video is decided by the player's own length. If nothing fits, the answer
is no video rather than a likely one. If there are several and no telling, the card asks.

### In sight

"Show me the page" on a failed card opens the same page in Trawl's browser (`browser/BrowserTabs`), for
the person to use: a check for humans, an age gate and a sign-in are theirs to pass. `PageCatch` listens
the same way and presses nothing. Playing the video is what makes it show up in the bar below.

### RedDot

The panel over that bar is RedDot, running its own code. `RedDotHost` keeps one unseen page for its
worker, `native/reddot/host.js` answers what it asks of a browser (messages, storage, tabs, downloads),
and `native/reddot/page.js` is its agent in every page. A direct copy goes to Trawl's own queue; a
recording is written by `RedDotFiles`. To take a newer RedDot:

    node tools/build_reddot.mjs --reddot <RedDot checkout>/extension --esbuild <folder with esbuild>

### The steps

`StepLog` is told what is being tried, from the place that tries it, and the queue keeps the list with
the download. A resolver with more than one way to a site wraps each in `StepLog.route("name") { ... }`.

### Adverts

`PageShield` refuses adverts and trackers on both, using Brave's engine (`native/shield`) and the usual
public filter lists, which the phone fetches and renews every four days. It has four levels, one for all
sites and one for a site of its own (`ShieldState`). The native library is built with `tools/build_shield.py`.

### What it cannot do

- Protected (DRM) video, or a page that will not play in Android's web view at all.
- Pass a check for humans without a human.
- Block as much as a full browser extension does, on sites that fight blockers.

---

## Shared behaviour

### Format ladders

Handed a bare MP4, yt-dlp's generic extractor reports **one** format with no codec fields and no
size. That is not merely ugly: the app classified such a format as audio-only and downloaded it
with `-x`, so videos arrived as audio files. Publishing the real variants — with stated codecs — is
what makes format selection mean anything.

The underlying bug was in shared code and is fixed for every extractor:

```kotlin
// before
fun isAudioOnly(): Boolean = vcodec == null || vcodec == "none"
```

`"none"` means a stream is **absent**; `null` means yt-dlp does not **know**. Conflating them made
whole MP4s classify as audio-only. Unknown now falls back to the container.

### Identity

Resolved downloads state their own id — the status id, the aweme id — rather than letting yt-dlp
derive one from a signed CDN URL. Without this the temp directory was named after the URL's query
string, and the output filename exceeded the filesystem's limit.

### Duplicates

Resolved downloads are never refused. Upstream's download archive keys on the extractor's id,
which for a direct file differs per quality rung, so one successful download refused every later
attempt at the same post. Duplicate handling belongs to the visible history instead.

---

## Verifying this yourself

The probes in [`tools/`](../tools/) are Python, and they exist because **every one of these routes
was tested before it was written in Kotlin.** They are the record of that, and they are runnable:
if a resolver breaks, running the matching probe tells you within seconds whether the endpoint
changed or the app did.

```bash
python tools/probe_twitter.py 1491475671058681863
python tools/probe_tiktok.py  <aweme id>
```

They are Python and the app is Kotlin, so
[`tools/README.md`](../tools/README.md) maps every step of each probe to the function that
implements it, line for line. Where the two must agree exactly — the base-36 token derivation, the
JSON paths, the variant filtering — the mapping table says so explicitly.
