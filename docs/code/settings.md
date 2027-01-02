# Settings: where the code is

In `ui/settings`. [The index](README.md) says how paths are shortened.

Behavior: `docs/spec.md`, "Settings (v1)" and "Buttons on the bar". Decision: ADR 0002 ("Settings goes back into the bar").

## Opening and closing

- `SettingsHost`, mounted by `MainActivity` over `BrowserScreen`, opens from the menu on its first page, Toolbar, or on another through `openPage`. It stays open on the same page across
  a fold, a tier change or a recreation. A link another app sends closes it.
- It covers the browser (`BrowserScreen`'s `covered`: hidden from accessibility, no keyboard or focus, status bar icons by theme, no ad blocker
  banner) without touching its tab or page.
- It fades in, and closes by its Back button or a predictive Back that the screen follows.
- In Compact, `SettingsSwipe` (over the sheets' `SwipeAway`, with `SwipeFeel.Screen`) takes it away with a page pulled down from its top or up from its bottom.
  `settingsCard` draws the pages as a card that goes into the dock, or over the top, while `settingsCardDock` stays and fades over the bar. A page
  with a `parent` goes back to that one instead.

## Pages

- `SettingsScreen` is stateless and shows one `SettingsPage` at a time: Toolbar, Links, Appearance, Search, Translation, Tracking, Ad blocker, Sites, Browsing data, Updates and
  About, with Customize toolbar and Developer a page further in, under `SettingsSection` headings. Every change goes to `SettingsRepository` at once.
- There is no top bar. The page's large title settles into a glass title pill as it scrolls, under `fetchGlassEdge` at the top and
  bottom. Its content is at most 640 dp wide.
- **Compact**: `SettingsDock` stands where the bar's pill does, with Back and the page's name. That opens `SettingsPicker`, a thick glass card of the
  pages that moves as the overflow menu does, by tap or by holding and sliding. Back closes the picker first.
- **Expanded**: `SettingsNavColumn` lists the pages beside the open one under a glass Back pill (`SettingsPageList`, whose selection slides).

What is worth knowing about each page:

| Page | Code |
| --- | --- |
| Toolbar | `GestureSettings`, a `SettingsDropdownRow` for each gesture (Swipe down and Swipe sideways have no unfolded choice; the latter's detail says which bar it is for), with a foldable's Unfolded gestures below. `FloatedPageGroup` (When you float a page), where the device has the phone's bar. Scroll collapse, with Expand only on tap muted under Hide. The Expanded URL pill side. Where the device has that bar, whether pinned tabs show as icons in it |
| Links | Whether tapped links open in a preview, and what expanding one does (`PreviewExpansion`) |
| Appearance | Theme, Pure black and dark web pages (both muted under the Light theme), live blur, which Settings' own glass follows, Site tint, and `AppIconPicker`, only where the channel has a choice |
| Translation | A `translationContent` slot ([translate.md](translate.md)) |
| Ad blocker | `AdBlockerStatusCard`, with retry and a forced update check followed through `ExtensionManager.isRunning` |
| Browsing data | History's `ClearBrowsingDataDialog`, over `BrowsingDataCleaner`, and a `siteDataContent` slot ([sites.md](sites.md)) |
| Sites | A `sitesContent` slot ([sites.md](sites.md)) |
| Updates | An `updatesContent` slot that `MainActivity` fills ([updates.md](updates.md)) |
| About | `AboutInfo`: version, channel, engine, license and the source link, which opens in a tab. Developer mode's switch, and below it the way to Developer while it is on |
| Developer | A switch for each tool for developers, so far the dev console's ([devconsole.md](devconsole.md)). Its `parent` is About |

`BarPosition` is not offered.

## Customize toolbar

`SettingsPage.ToolbarEditor` has a `parent`, the Toolbar page, so Back goes there and the lists of pages leave it out. `BarEditorPage` is made of:

- `BarPreview`: the real `BrowserBar` over a sketch of a page at the tier's width, scaled by its density;
- `BarBoard`: the bar's buttons over a tray, laid out by the pure `barEditorPlan` and dragged by `BarEditorState`. `dropAt` tells it where a held button lands, in the
  row it is held over and within its `BarCapacity`;
- a `HoldCard` between them for the button tapped. The tab count's and the menu's are the rows of `GestureSettings`.

Both tiers' bars show only where `rememberFoldsBetweenTiers`.

## The ad blocker's status

`ui/extensions` has the ad blocker banner (`AdBlockerBanner`), which `BrowserScreen` mounts above the pill while the chrome is at rest, and the
`AdBlockerStatusCard` that Settings mounts.
`AdBlockerSheet` there is uBlock Origin's popup, which the menu opens ([engine.md](engine.md)).
