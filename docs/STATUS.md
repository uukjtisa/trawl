# Status

What works, what is half-built, and what is missing on purpose. Written at v0.1.0, current for v0.2.2.

I keep this file because a feature list without one is a wish list. Everything below is checked
against the code, not remembered.

---

## Table of Contents

- [Works](#works)
- [Half-built](#half-built)
- [Not started](#not-started)
- [Deliberately absent](#deliberately-absent)
- [Known rough edges](#known-rough-edges)

---

## Works

| Area | State |
|---|---|
| Direct sites | Sixteen named sites, each with a switch. See [SUPPORTED-SITES.md](SUPPORTED-SITES.md) |
| Direct-file resolver | Bare CDN URLs, link shorteners, and player pages that serve HTML at a `.mp4` address. Walks HTTP, meta-refresh and JavaScript redirects, then verifies container magic before saving |
| Fallback chain | A resolver that cannot answer returns nothing, and nothing means "try yt-dlp" |
| Everything yt-dlp supports | Unchanged from Seal Plus |
| `DIRECT` / `YT-DLP` badge | On every history row and Recent card |
| Media scanner | Downloads appear in the gallery and in music players |
| Delete | Asks whether to remove the file too, and remembers the answer |
| Floating window | Overlay, drag to dismiss, link field, clipboard auto-paste, session list, clear |
| Themes, glass, ambient motion, intro | Six palettes, all effects switchable |
| Links history | Site and type filters, sorting, one-tap re-download |
| Background downloads | Carry on after you leave the app, on wake and Wi-Fi locks held only while something runs |
| Posts with several items | A picker, saved as files or as a slideshow video |
| Audio | M4A, MP3, Opus and OGG, with title and cover, from a link or from a video already saved |
| Duplicates | Asks first, and only when the earlier file still exists |
| Resolution trace | Shows each route as it is tried and what it answered |
| Failure reasons | The site's own answer on the card, such as a deleted post |

## Half-built

Nothing at the moment. What is untested is listed under the rough edges.

## Not started

- **Store listings.** Signed release APKs are built for five ABIs and published as GitHub
  releases, and the in-app updater installs from them. Still absent: any F-Droid or IzzyOnDroid
  listing.
- **Playlists and batch downloads** are inherited from Seal and untested against the resolvers.

## Deliberately absent

- **Translations.** Upstream shipped forty-odd locales and fastlane metadata for F-Droid. Both are
  gone. I cannot keep translations honest for strings I rewrite every day, and stale translations
  are worse than English.
- **Upstream's donation and sponsor links.** Deleted: they collect for other people's work. The
  Ko-fi link in the app is mine.
- **Analytics, telemetry, crash reporting to a server.** None, and none planned.
- **Anything that defeats a paywall, DRM or a private account.** Out of scope. See the README.

## Known rough edges

- **Huawei and other aggressive ROMs** kill the foreground service, which takes the floating
  window with it. Trawl asks for a battery-optimisation exemption on first launch, but that only
  covers the standard Android setting. On Huawei the deep link into the ROM's own startup manager
  is refused with a `SecurityException`, so the auto-launch and secondary-launch toggles there have
  to be set by hand. The dialog says so; it cannot do it for you.
- **If you build from source, do not keep the debug and release builds installed at once.** Only
  release APKs are published, so nobody downloading Trawl can hit this -- it is a bench hazard for
  anyone working on the code. The debug build carries a `.debug` package suffix, so the two are
  separate apps sharing `Download/Trawl`, and MediaStore records the owner per path: the second app
  gets `Postprocessing: Error opening input files: Permission denied` on any file the first one
  already downloaded. It looks like a broken build and is not one. Keep one installed, or give them
  different download directories.
- **Clipboard auto-paste only fires when the app or the floating panel has focus.** Since Android
  10 only the focused app may read the clipboard, so a true background watcher cannot exist. The
  panel reads it when you open it, which is the closest honest version.
- **`NewHomePage.kt` is 2,800 inherited lines** and I edited rather than replaced it. Every future
  merge from upstream on that file will be a manual conflict.
- **Age-gated TikTok posts** are refused to signed-out clients. A public mirror covers some of them;
  for the rest, sign in under Settings.
- **History rows written before the `DIRECT` badge existed** stored yt-dlp's extractor names, so
  they claimed yt-dlp did work the resolvers actually did. A one-off backfill relabels them at
  startup. If you saw a TikTok row marked `YT-DLP`, that was the bug, and it is fixed.
