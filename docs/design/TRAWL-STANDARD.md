# Trawl standard

The one place Trawl's look and words are decided, extracted on 2026-12-22 from what the app already
does. New work follows it. Anything that doesn't is listed in section 9, never silently kept. Rules
marked [M] are held by `tools/check-standard.mjs` and its baseline; the rest are held by review.

## 0. A new screen in ten lines

1. Compose the kit in `ui/component/` and `ui/theme/`. Never restyle a kit piece in a screen.
2. Colours come from `MaterialTheme.colorScheme`, or `tokens` for the status trio (ok, warn, bad),
   the accent and glass. No colour typed in as hex outside `ui/theme/`. [M]
3. Text uses `MaterialTheme.typography`. No raw `fontSize`. Nothing readable is under 10 sp. [M]
4. Corners come from `MaterialTheme.shapes` or `TrawlShape`. No raw `RoundedCornerShape(N.dp)`. [M]
5. Space in steps of 4 dp: 4, 8, 12, 16, 20, 24. A screen's side margin is 16.
6. A question or a short form is `SealDialog`. A long or scrolling choice is a kit sheet. [M]
7. A destructive button says the verb and what it hits ("Delete 3 files") in the error colour.
   The way out is "Cancel", on the left. Never "OK", "Okay" or "Yes". [M]
8. Icons are `Icons.Outlined`, 24 dp in bars and rows, 18 dp inside a chip or button. Filled only
   for an "on" state. [M]
9. Every list has an empty state: one line that says what goes there. A wait has the wavy progress
   bar or a spinner, never an empty state that says "loading".
10. Sentence case. Plain words. An error says what happened and what to do next.

## 1. Foundations

| | Rule | Source |
|---|---|---|
| Colour | Ember by default. Every theme fills the same roles and `TrawlTokens`. Wallpaper colours are an option, off by default | `ui/theme/TrawlThemes.kt` |
| Type | Inter for everything; Fraunces only for the wordmark and page headings | `ui/theme/TrawlType.kt` |
| Corners | chip 9-11, thumbnail and segment 12, tile 14, row 16, card 18, tool strip 20, URL bar 26, sheet 30, pill | `ui/theme/TrawlShape.kt` |
| Space | base 4; 16 at the screen's sides; 8 between related things; 24 between sections | |
| Motion | 150-300 ms, standard easing. Ambient motion follows the motion setting and stops with it | `ui/common/motion/` |
| Icons | Outlined, one weight | Material icons |
| Words | sentence case, short, no exclamation marks | `res/values/strings.xml` |

## 2. Dialogs

`SealDialog` (`ui/component/Dialogs.kt`): icon, title, text or a short form, then Cancel on the left
and the verb on the right. `SealDialogVariant` stacks full-width buttons, for three answers or more.
**Not for** a list longer than the screen or anything that scrolls far: that is a sheet.

## 3. Sheets

`SealModalBottomSheet` (Material 3) or, where a sheet must sit over another window,
`SealModalBottomSheetM2`. Top corners 28-30, a drag handle, 20 at the sides, the main action at the
bottom right with Cancel beside it. Both open fully; there is no half-open state.

## 4. Menus

`DropdownMenu`, opened by a three-dot button and anchored to it. Items are icon and verb. The
destructive item is last, in the error colour.

## 5. Cards

Radius 18, `surfaceContainer`, no border, 12-16 inside. The whole card is the tap target for its
main action; the three-dot menu holds the rest.
**Don't** put a second filled button on a card: two loud actions side by side hide which one the
card is for.

## 6. Bars

Home has its own top bar (`TrawlBrandHead` and the URL bar). Every other screen is a
`LargeTopAppBar` with a back button. The page switcher is `TrawlSwitcher`.

## 7. Rows, chips, badges and switches

- Settings rows: `PreferenceItem`, `PreferenceSwitch`, `PreferenceSingleChoiceItem`,
  under a `PreferenceSubtitle`.
- One of a few choices in place: `TrawlSegmented`.
- Which site and which engine: `PlatformBadge` and `ToolBadge`. Never a site's own logo.
- Section heading with an action beside it: `TrawlSectionHead`. A list-wide action ("Clear",
  "Retry all") lives there, as text, not as a floating button.
- Floating window: the same rows and words at a smaller scale, with its actions in the foot.

## 8. Gaps in the kit

Added to the kit before a second screen invents its own:

- a suggestion card (icon, one line, one action, "Don't show again"): first used under a failed
  download;
- one download as a row: `DownloadRow`, two lines, 60 dp, its steps under an arrow. Rows of a list lie
  against each other as one surface (`rowShape`). Used by the recents and the links;
- picking several rows: press and hold, then `SelectionTopBar` and `SelectionActions`;
- a filter row of chips with a count: first used on the history screen;
- a picture grid with check marks: first used for photo posts.

## 9. Known deviations

Counted per file in `tools/check-standard.baseline.json`; the numbers may fall and never rise.

| What | Where | Standard |
|---|---|---|
| Raw Material `AlertDialog` | the hidden-content, tools and settings pages from Seal Plus | `SealDialog` |
| Raw corner radii, 8 to 22 | most pages | `TrawlShape` or the shape slots |
| Raw text sizes, several under 10 sp | the floating window, badges, the switcher | the type scale, 10 sp at least |
| "OK" and "Okay" | six dialogs | the verb |
| Filled, Rounded and Default icons | the tools and hidden-content pages | Outlined |
