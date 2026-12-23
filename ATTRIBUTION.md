# Attribution

Trawl stands on other people's work. This file records the chain honestly and completely.
It is a **project requirement**, not merely licence compliance.

---

## The chain

```
  yt-dlp                          the actual download engine
     |                            github.com/yt-dlp/yt-dlp  ·  Unlicense
     v
  youtubedl-android               Android bindings + bundled Python runtime
     |                            github.com/yausername/youtubedl-android
     v
  Seal            by JunkFood02   the original app: Kotlin, Compose, Material You
     |                            github.com/JunkFood02/Seal  ·  GPL-3.0
     |                            last substantive commit 2025-04-06
     v
  Seal Plus       by MaheshTechnicals
     |                            github.com/MaheshTechnicals/Sealplus  ·  GPL-3.0
     |                            SDK 37, Kotlin 2.3.21, yt-dlp 2025.12.08
     v
  Trawl          this fork       UI rework and personalisation only
```

---

## Credit

**[JunkFood02](https://github.com/JunkFood02)** wrote [Seal](https://github.com/JunkFood02/Seal)
— the original application. The architecture, the Compose UI foundation, the Material You
theming and the yt-dlp integration are all theirs. Roughly 28,000 people starred it because
it was good. Everything here descends from that work.

**[MaheshTechnicals](https://github.com/MaheshTechnicals)** maintains
[Seal Plus](https://github.com/MaheshTechnicals/Sealplus), the fork this one is based on.
When the original went quiet after April 2025, they carried it forward — Android SDK 37,
Kotlin 2.3.21, and a current yt-dlp. That dependency catch-up is the reason a working app
exists to fork at all, and it was substantial, unglamorous work.

**[yt-dlp](https://github.com/yt-dlp/yt-dlp) and its contributors** do the genuinely hard
part. Every app in this chain is a user interface over their extractors, which they keep
working against sites that actively try to break them.

**[Brave's adblock-rust](https://github.com/brave/adblock-rust)** (MPL-2.0) decides what is an advert
on the pages Trawl opens. The scripts that disarm adverts, and the harmless stand-ins for them, are
[uBlock Origin's](https://github.com/gorhill/uBlock) (GPL-3.0), by Raymond Hill and contributors. The
rules come from the people who keep them up every day: [EasyList and EasyPrivacy](https://easylist.to),
[uBlock Origin's filter lists](https://github.com/uBlockOrigin/uAssets) by Raymond Hill and
contributors, and [Peter Lowe's list](https://pgl.yoyo.org/adservers/). The lists are
not part of Trawl: the phone fetches them from their authors, under their authors' terms. So is
DuckDuckGo's [tracker list](https://github.com/duckduckgo/tracker-blocklists), used by the Aggressive level.

**[RedDot](https://github.com/uukjtisa/reddot)** (GPL-3.0-only with additional terms), by Niccc2007, runs
inside Trawl's browser. What ships here is modified from it: `app/src/main/assets/reddot` is made from
RedDot's files by `tools/build_reddot.mjs`, with Trawl's own parts from `native/reddot`. Its licence and
additional terms travel with it. It reads and writes video with
[Mediabunny](https://mediabunny.dev) (MPL-2.0) by Vanilagy.

**All [original Seal contributors](https://github.com/JunkFood02/Seal/graphs/contributors).**

**Trawl's own contribution is the interface and personal customisation.** The engine, the
downloader, the yt-dlp integration and the app's architecture are inherited. Nothing in
this fork should be read as a claim over any of it.

---

## Licence obligations

Trawl is **GPL-3.0**, inherited from both upstreams. That is not optional and not a
choice — it is what the licence requires of a derivative work.

Concrete duties:

- [ ] `LICENSE` (GPL-3.0) kept intact and unmodified
- [ ] All existing copyright headers preserved — never stripped from inherited files
- [ ] **GPL §5(a)** — every modified file carries a prominent notice that it was changed,
      and the date. This is the clause forks most often miss
- [ ] The whole derivative work released under GPL-3.0
- [ ] Corresponding source available wherever binaries are distributed
- [ ] Application id changed from `com.maheshtechnicals.sealplus` so the app neither
      collides on device nor misattributes itself
- [ ] Attribution present in the README, the app's about screen, and this file

## Naming

The original project's README states:

> "Except for the source code licensed under the GPLv3 license, all other parties are
> prohibited from using Seal's name as a downloader app, and the same is true for Seal's
> derivatives. Derivatives include but are not limited to forks and unofficial builds."
>
> — `JunkFood02/Seal` README, verified verbatim 2026-08-24

Note the construction: the name is deliberately carved **out of** the GPL grant. The licence
conveys the code; the name is handled separately. This is legitimate — GPL §7(e) expressly
permits declining to grant trademark rights alongside the code. The position is: take all
the code, do not call it Seal.

**Trawl uses none of that name.** The project is named for the fishing method — a net
dragged to haul things up — not for the animal, and it carries no Seal wordmark, icon or
branding. The request above is honoured in full.

For the record, an earlier working title ("NxSeal") did contain it and was changed for
exactly this reason, before any code or release existed. Seal Plus still contains the name;
that makes it common practice among forks, not permitted.

## Bundled typefaces

Trawl ships two fonts as APK resources rather than requesting them at runtime, because the
target device has no Google Play Services and Android's downloadable-font provider cannot
resolve without it.

| Font | Author | Licence | Where |
|---|---|---|---|
| **Inter** | Rasmus Andersson | SIL Open Font License 1.1 | `app/src/main/res/font/inter.ttf` |
| **Fraunces** | Undercase Type (Phaedra Charles, Flavia Zimbardi) | SIL Open Font License 1.1 | `app/src/main/res/font/fraunces.ttf` |

Both licence texts are reproduced verbatim in `licenses/` and must ship with any build. The OFL
requires the licence to travel with the font; it does **not** require the whole application to be
OFL, and it does not conflict with Trawl being GPL-3.0 — a bundled font is an aggregate work, not
a derivative of the app.

The files are the upstream variable fonts with unused axes pinned (Inter: `opsz`; Fraunces:
`SOFT`, `WONK`, `opsz`), which is a permitted modification. Under OFL §3 a modified copy may not
be distributed under the Reserved Font Name, so if these are ever re-derived and shipped as
standalone font files rather than as app resources, they must be renamed.

## What Trawl must never do

- Present itself as Seal, Seal Plus, or an official build of either
- Use either project's icon, branding or store listing imagery
- Remove or obscure upstream attribution
- Ship without source availability
- Ship the bundled fonts without their OFL licence texts
