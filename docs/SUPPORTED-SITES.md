# Supported sites

Trawl downloads from **everything yt-dlp supports** -- well over a thousand sites. That list is
yt-dlp's, not Trawl's, and it is maintained here:
<https://github.com/yt-dlp/yt-dlp/blob/master/supportedsites.md>

This page covers the smaller thing Trawl adds on top: the sites it can resolve **without** yt-dlp's
extractor, and the ones measured and rejected.

---

## Table of Contents

- [Trawl's own resolvers](#trawls-own-resolvers)
- [Measured and rejected](#measured-and-rejected)
- [Everything else](#everything-else)
- [Adult sites](#adult-sites)

---

## Trawl's own resolvers

Measured against live public links in December 2026. The details in the right-hand column are
load-bearing; they are not decoration.

| Site | What you get | What makes it work |
|---|---|---|
| **TikTok** | Clean and watermarked video, slideshows with their song | The mobile page, replaying the session cookies its CDN requires, then the TikWM mirror |
| **X / Twitter** | Every MP4 size with real bitrates, photos | The site's own guest API, then the FixTweet and vxTwitter mirrors for restricted posts |
| **Instagram**, **Threads** | Reels, videos, carousels | The public post page, asked for the way a browser navigates to it |
| **Facebook** | HD and SD | A desktop user agent **and** `Accept: text/html`. A mobile one gets a flat `400` |
| **Reddit** | Video with sound; galleries with your login | Reddit refuses signed-out apps, so the vxReddit mirror finds the post and `v.redd.it` serves it |
| **Pinterest**, **Bluesky**, **Tumblr** | Video pins and posts | Each site's public endpoint |
| **Snapchat Spotlight** | Public clips | Read as a link preview. Snapchat refuses clients that only claim to be a browser |
| **Twitch** | Clips and past broadcasts | The public web API |
| **Kick** | Clips | The clip API. It no longer lists files for past broadcasts |
| **Imgur**, **Streamable** | Videos, albums | Their public APIs |
| **Newgrounds** | 360p / 720p / 1080p, no account | The site checks your browser first; Trawl runs that check in the phone's own browser engine, then reads the portal data |
| **PornHub** | HLS up to 1080p | The player's own stream list |
| **A link that is already a file** | The file | Redirects followed, and the first bytes checked |

Every one of them falls back to yt-dlp when it comes up empty, and every one has an off switch in
Settings, under Direct sites.

## Measured and rejected

**Kick past broadcasts.** The API answers, but gives no file or stream address.

**Reddit without a login or a mirror.** `403` to every signed-out app.

## Everything else

Anything not listed above goes to yt-dlp, which is most things: YouTube, Vimeo, Dailymotion,
Bilibili, SoundCloud, and the rest of a very long list. A resolver is only
worth writing where yt-dlp's own extractor is unreliable on Android. A site yt-dlp handles well is
not a gap.

When yt-dlp fails too, Trawl opens the page in a browser nobody sees and takes the video its player
asks for. If that fails, **Show me the page** on the card opens it for you: play the video, and Trawl
offers it. Neither is a promise for a particular site. See
[Any other page](RESOLVERS.md#any-other-page). YouTube is left to yt-dlp alone.

Candidates being considered are in [ROADMAP.md](ROADMAP.md), all marked unprobed until someone
runs a probe against them.

## Adult sites

Several are in yt-dlp's catalogue and therefore work in Trawl, through yt-dlp like any other site.
One, PornHub, has a Trawl resolver. None is promoted in the app or the README.

Sites that mix general and adult content -- Newgrounds being the obvious one -- are listed by name
above, because that is what they are.

If you need the specific list, it is yt-dlp's, linked at the top of this page. Trawl neither
curates nor extends it.
