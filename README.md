<div align="center">

<img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="112" height="112" alt="Trawl">

# Trawl

**A general-purpose media downloader for Android, built to cover a wide range of platforms.**

[![Licence](https://img.shields.io/badge/Licence-GPL--3.0-D98E4A?style=for-the-badge)](LICENSE)
[![Android](https://img.shields.io/badge/Android-7.0%2B-D98E4A?style=for-the-badge&logo=android&logoColor=white)](#building-it-yourself)
[![Kotlin](https://img.shields.io/badge/Kotlin-Compose-D98E4A?style=for-the-badge&logo=kotlin&logoColor=white)](#building-it-yourself)
[![Release](https://img.shields.io/github/v/release/uukjtisa/trawl?style=for-the-badge&color=D98E4A&label=release)](https://github.com/uukjtisa/trawl/releases/latest)
[![Status](https://img.shields.io/badge/early%20development-C25E3A?style=for-the-badge)](docs/STATUS.md)
[![Support](https://img.shields.io/badge/Support-Ko--fi-C25E3A?style=for-the-badge&logo=kofi&logoColor=white)](https://ko-fi.com/thethirdy2007)

A personal fork of **[Seal Plus](https://github.com/MaheshTechnicals/Sealplus)**, itself a fork of
**[Seal](https://github.com/JunkFood02/Seal)**.
Built by **[Niccc2007](https://github.com/uukjtisa)**. Free and open source, always.

</div>

> [!WARNING]
> **Early development.** It started as something I built for my own phone, and I am still
> finding bugs in it. There is no store listing. What is written below is what the code does
> today, not what I hope it will do. See **[docs/STATUS.md](docs/STATUS.md)** for the honest
> list of what is finished, half-built and missing.

---

## Table of Contents

- [What Trawl is](#what-trawl-is)
- [A glimpse of it](#a-glimpse-of-it)
- [Which sites get what](#which-sites-get-what)
  - [How the resolvers behave](#how-the-resolvers-behave)
  - [What a resolver is for](#what-a-resolver-is-for)
  - [Checking any of this yourself](#checking-any-of-this-yourself)
- [The rest of the app](#the-rest-of-the-app)
- [What it is for, and what it will not do](#what-it-is-for-and-what-it-will-not-do)
- [Installing it](#installing-it)
- [Building it yourself](#building-it-yourself)
- [Project status](#project-status)
- [Support Trawl](#support-trawl)
- [Credits](#credits)
- [Licence](#licence)
- [Documentation](#documentation)

---

## What Trawl is

Every app in this family is a front-end for [yt-dlp](https://github.com/yt-dlp/yt-dlp). Trawl is
still one of those, so it downloads from the same thousand-plus sites Seal does, using the same
engine underneath.

What this fork adds is a second way in.

When yt-dlp's extractor for a site stops working, an ordinary front-end has nothing left to try. It
shows you an extractor error and that is the end of the download. Trawl reads sixteen sites
itself, without yt-dlp's extractor, plus any link that is already a media file, and only falls back
to yt-dlp when its own attempt comes up empty.

Every download card shows which route actually ran, `DIRECT` or `YT-DLP`, so you can check that
claim in the app instead of taking this file's word for it.

---

## A glimpse of it

<p align="center">
  <img src="docs/screenshots/home.jpg" width="31%" alt="Home screen with recent downloads">
  <img src="docs/screenshots/downloading.jpg" width="31%" alt="A download in progress">
  <img src="docs/screenshots/history.jpg" width="31%" alt="Links history">
</p>
<p align="center">
  <img src="docs/screenshots/sites.jpg" width="31%" alt="A switch for every direct site">
  <img src="docs/screenshots/formats.jpg" width="31%" alt="Format selection">
  <img src="docs/screenshots/float.jpg" width="31%" alt="Floating window">
</p>

<p align="center"><sub>
Home &middot; download in progress &middot; links history &middot; configure &middot; format
selection &middot; floating window
</sub></p>

---

## Which sites get what

Trawl tries its own route first on these, and yt-dlp when that comes up empty.

| Site | How Trawl gets it |
|---|---|
| **Instagram**, **Threads** | The public post page. Reels, videos and carousels |
| **TikTok** | The mobile page, then a public mirror for posts TikTok refuses. Slideshows with their song |
| **X / Twitter** | X's own guest API, then a public mirror for age-restricted posts. Photos too |
| **Facebook** | The watch page, in HD and SD |
| **Reddit** | Your own login if you added one, otherwise a public mirror to find the video. Galleries need the login |
| **Pinterest**, **Bluesky**, **Tumblr**, **Snapchat Spotlight** | Each site's own public endpoint |
| **Twitch** | Clips and past broadcasts |
| **Kick** | Clips only. Kick no longer lists the files of past broadcasts |
| **Imgur**, **Streamable** | Their public APIs, albums included |
| **Newgrounds** | Its portal data. The site checks your browser first, and Trawl passes that with the phone's own browser engine. No account needed |
| **A link that is already a file** | Follows redirects, lifts the media out of a player page, and checks the first bytes really are a video |

One adult site is on the list as well, and yt-dlp covers more of them. See
[docs/SUPPORTED-SITES.md](docs/SUPPORTED-SITES.md).

**Everything else goes to yt-dlp**, YouTube included, because yt-dlp is good at it.

Every site has its own switch in Settings, under Direct sites.

**What the mirrors see.** For X, TikTok and Reddit, a public mirror may be asked about a post when
the site itself refuses. It learns which post you wanted, and nothing about you beyond what any
website sees. The video still comes from the site. Switch the site off to avoid it.

### The one that is not a site

The last resolver does not belong to a platform. It handles a link that is already a media file,
and the ones that only look like it.

Some are honest, and a URL ending in `.mp4` serves an `.mp4`. Others are a shortener pointing at a
redirect pointing at a page that wraps the real file in a `<video>` tag, and that page is itself
served from an address ending in `.mp4`. Trawl walks the chain, following HTTP redirects,
`<meta refresh>` and JavaScript hops for up to six steps, and pulls the media out of whatever it
lands on.

Then it checks, because **the extension is not evidence**. One measured link answered with 5,979
bytes of HTML from an address ending in `.mp4`. Saved on the strength of its name, that web page
would have landed in the gallery as a video. So the `Content-Type` has to read as media, and the
**first bytes of the response have to carry a real container signature** -- mp4, WebM, Ogg, FLAC.
A file produces those bytes. A server cannot claim them. Anything that fails the check is refused,
with a reason, rather than downloaded.

It is checked last, behind its own switch, because it claims links by their shape rather than by
their host. Ahead of the others it would swallow a Facebook `.mp4` and hand back an anonymous file
with no title, uploader or thumbnail.

### How the resolvers behave

A resolver replaces one step: working out which URL holds the video. yt-dlp still fetches the bytes.

That split is deliberate. Transferring the file was never the broken part, and yt-dlp is what gives
you progress, resume, file naming, the history row, notifications and ffmpeg post-processing.
Replacing all of that to save a single HTTP request would trade a working system for a worse copy
of one.

When a resolver cannot answer it returns nothing, and nothing means *try the next route*. It never
raises an error of its own, so the worst case is the behaviour the app had before the resolver
existed. Every resolver has an off switch in Settings.

### What a resolver is for

A site earns one when yt-dlp's own extractor is unreliable on Android, and not otherwise. Sites
yt-dlp handles well are not gaps, and duplicating its work there would only add a second thing to
maintain.

The failures that qualify tend to be environmental rather than anything wrong with yt-dlp. Its
Twitter extractor wants a guest token and increasingly a logged-in session, which a phone with no
cookies does not have. Its TikTok path expects a TLS fingerprint the Android build cannot produce,
because `curl_cffi` is not bundled, and returns `Unable to extract universal data for rehydration`
on links that open fine in a browser. Others are one header away from working and nobody has
noticed, which is what the Facebook and Instagram resolvers turned out to be.

In every case the symptom is the same: a link you can watch on the page will not download.

### Checking any of this yourself

I measured every route against the live endpoints before writing a line of Kotlin, including three
TikTok approaches I tried and threw away. Those probes are in [`tools/`](tools/) and still run:

```bash
python tools/probe_twitter.py 1491475671058681863
python tools/probe_tiktok.py  <aweme id> --check-url
```

They answer the first question worth asking when a download breaks: did the endpoint change, or did
the app? No build, no device, a few seconds. [`tools/README.md`](tools/README.md) maps each probe
step to the Kotlin function that implements it, so the two cannot quietly drift apart.

---

## The rest of the app

- **Downloads that keep going** when you leave the app, and pick up again if the system closes it.
- **Failed downloads try again by themselves**, three times unless you choose another number.
- **Open a post in its own app** or your browser, from the three dots on any card or link.
- **A small browser for catching media**, in the side bar. Press play on a page and its video shows up
  below with a Download button. **RedDot** is built in: it catches a site's own video while it plays,
  records what can't be caught, trims, and saves sound and pictures. **Peek Shield** keeps the ads out,
  at four levels, for every site or just one. Eight tabs, bookmarks and a history, and no settings.
- **Sign in once.** For a video that needs an account, sign in to the site in that browser and tap
  *Use for downloads*. Only the sites you turn on are used, and a site's cookies only go to that site.
- **Show me the page.** When nothing could read a link, that browser opens it, so you can get past
  whatever is in the way.
- **Every download shows its steps**: which method it tried, what each one answered, and where it stopped.
- **A picker for posts with several items.** Choose the pictures and clips, save them as files, or
  make a slideshow video with the post's song. One photo works too.
- **Audio, properly.** M4A without re-encoding, or MP3, Opus and OGG at the bitrate you choose, with
  title and cover art. It also works on a video you already downloaded.
- **It asks before downloading something twice**, and only when the first file is still there.
- **A live trace** of which route is being tried while a link resolves, and what each one answered.
- **A floating window** that survives leaving the app: progress, pause, retry, a link field, and one
  tap to retry everything that failed.
- **Paste and go.** Set the floating window to Video or Audio and a pasted link downloads with no
  dialog.
- **A links history** you can filter by site and type and sort by date, size or name.
- **Playlist files.** Open an M3U8 and Trawl downloads its songs.
- **Works with [Filet](https://github.com/uukjtisa/filet).** With my file manager installed, a
  finished download opens there from its real folder, not from a copy.
- **Six palettes**, optional glass, an ambient background and an intro. All of it can be switched off.
- **No ads, analytics, telemetry or accounts.**

---

## What it is for, and what it will not do

Trawl saves media from public pages so you can keep it offline. That is the job a browser's "save
video" already does, for sites that do not offer one.

Use it for material you have the right to keep: your own uploads, content you have permission to
save, media offered for download, or work under a licence that allows it. Copyright law and site
terms still apply, they differ by country, and what you do with a file is on you.

It will not get past paywalls, DRM or private accounts. The resolvers read what a signed-out
browser can already see. Where a site gates something behind an account, Trawl says so instead of
failing vaguely.

---

## Installing it

Grab an APK from **[Releases](https://github.com/uukjtisa/trawl/releases)**. Android 7.0 or newer,
and you will need to allow installing from unknown sources.

**Coming from 0.1.x?** Trawl has a new signing key since 0.2.0, so Android will not install it over the old one.
Uninstall the old Trawl first. This happens once, and your downloaded files stay.

| File | For |
|---|---|
| `Trawl-*-universal.apk` | Anything. Pick this if you are not sure. |
| `Trawl-*-arm64-v8a.apk` | Almost every phone sold since roughly 2017, at a third of the size. |
| `Trawl-*-armeabi-v7a.apk` | Older 32-bit phones. |
| `Trawl-*-x86_64.apk`, `Trawl-*-x86.apk` | Emulators, and the few x86 Android devices. |

The APKs are signed with my own key rather than a store key, so Android will call the installer
untrusted. That is what a sideloaded build looks like.

---

## Building it yourself

```bash
git clone https://github.com/uukjtisa/trawl.git
cd trawl
./gradlew assembleGenericDebug
```

On Windows, `build.bat go` runs the tests, builds the debug app and installs it on a connected phone.

Android Studio opens the project as is. Gradle resolves the JDK 21 toolchain on its own.

| | |
|---|---|
| Min SDK | 24 (Android 7.0) |
| Target / compile SDK | 37 |
| Language | Kotlin, Jetpack Compose |
| Application id | `dev.niccc2007.trawl` |

`assembleGenericRelease` produces the five APKs above, but only if a `keystore.properties` pointing
at your own signing key sits in the project root. Without one the release build is unsigned and
will not install.

---

## Project status

**[docs/STATUS.md](docs/STATUS.md)** is the honest version: what works, what is half-built, what has
not been started, and what is missing deliberately.

---

<div align="center">

## Support Trawl

**Trawl is made by one person**, a student, in the hours around school. Nothing in it is locked, and
nothing ever will be. If it has saved you some trouble, even a little helps.

<a href="https://ko-fi.com/thethirdy2007"><img src="https://img.shields.io/badge/Support%20Trawl%20on%20Ko--fi-C25E3A?style=for-the-badge&logo=kofi&logoColor=white" height="44" alt="Support Trawl on Ko-fi"></a>

</div>

---

## Credits

Trawl is built on other people's work. [**ATTRIBUTION.md**](ATTRIBUTION.md) records the chain in
full.

| Project | What it does here |
|---|---|
| **[yt-dlp](https://github.com/yt-dlp/yt-dlp)** | The download engine, and the hard part |
| **[youtubedl-android](https://github.com/yausername/youtubedl-android)** | Android bindings and the bundled Python runtime |
| **[Seal](https://github.com/JunkFood02/Seal)** by JunkFood02 | The original app: its architecture, Compose UI and yt-dlp integration are what this is built on |
| **[Seal Plus](https://github.com/MaheshTechnicals/Sealplus)** by MaheshTechnicals | Carried the project forward when the original went quiet |
| **[FFmpeg](https://ffmpeg.org/)** | Media post-processing |
| **[adblock-rust](https://github.com/brave/adblock-rust)** by Brave, **[uBlock Origin](https://github.com/gorhill/uBlock)** by Raymond Hill, **[EasyList](https://easylist.to)** | The ad blocking on pages Trawl opens |
| **[RedDot](https://github.com/uukjtisa/reddot)** by Niccc2007, the developer of Trawl, with **[Mediabunny](https://mediabunny.dev)** | Catching and recording in the browser |
| **[FixTweet](https://github.com/FixTweet/FixTweet)**, **[vxTwitter](https://github.com/dylanpdx/BetterTwitFix)** | The public mirrors Trawl falls back to for restricted X posts |
| **[vxReddit](https://github.com/dylanpdx/vxReddit)**, **[TikWM](https://www.tikwm.com/)** | The same, for Reddit and TikTok |

Trawl is not an official build of Seal or Seal Plus, and is not affiliated with either project. It
uses neither project's name, icon nor branding in the app.

---

## Licence

[**GPL-3.0**](LICENSE), inherited and unchanged. The source is here, modified files carry a change
notice, and the attribution chain is intact.

---

## Documentation

| File | What is in it |
|---|---|
| [docs/STATUS.md](docs/STATUS.md) | What works, what is half-built, what is missing |
| [docs/SUPPORTED-SITES.md](docs/SUPPORTED-SITES.md) | Which sites get a Trawl resolver, and which were measured and rejected |
| [docs/ROADMAP.md](docs/ROADMAP.md) | Platforms worth probing next. Nothing here is a commitment |
| [docs/GOALS.md](docs/GOALS.md) | What Trawl is for, and how it differs from Seal and Seal Plus |
| [docs/RESOLVERS.md](docs/RESOLVERS.md) | How each resolver works, what it cannot do, and why |
| [tools/README.md](tools/README.md) | The probes, and how each maps to the Kotlin |
| [ATTRIBUTION.md](ATTRIBUTION.md) | The full upstream chain |
