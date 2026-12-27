# Split view: where the code is

Two tabs side by side, or one above the other on a phone held upright, in `ui/split`. [The index](README.md) says how paths are shortened.

Behavior: `docs/spec.md`, "Split view". Decision: ADR 0003.

## The room

- `SplitRoom.of` (pure) says what a window gives two panes: the axis (`Across` or `Down`), their least share, the space around them, and
  whether both fit. `rememberSplitRoom` feeds it the window, the insets and the bar at rest, none of which lags behind a fold.
- `BrowserScreen` tells `BrowserController.onRoomForTwo`, but not in picture-in-picture. Without room `BrowserTabsState.split` is null and the
  pair waits in `normalSplit` or `privateSplit`.
- `SplitRoom.clamp` keeps the shown share within the least sizes. The tabs keep their own.
- `PaneArea` turns shares into pixels along the axis (`along`, and back with `shareOf`). `Down`, a share counts only what is above the bar;
  the last of them takes in what the bar covers (`foot`).

## The panes

- `SplitView` has the panes' places. `PageStack.companion` is the page beside the active one. Both pages stay in the layers
  and views they had.
- A pane one above the other shows the top of a picture of the whole page as its cover (`ImageBitmap.fits`).
- `Modifier.splitPane` lays a page out for its resting pane and draws it anywhere else as a scaled, rounded picture. `paneBlur`
  blurs that by how far off its width is. Each pane is on a `PaneMotion`, which is in place at once in another `SplitRoom`.
- `Down`, `PaneArea.frame` hangs a page from its top and only cuts it off. Where the page ends first, `splitPane` fills in its
  `ground`, the page's own bottom color, read as the divider is taken.
- `SplitView.clear` raises the lower pane for the keyboard. `PageStage` calls it, draws that pane over the upper one, and
  shortens only the page with the focus.
- `ToolbarGeometry` and `NewTabPage` leave no room for the bar in the upper pane (`isUnderBar`).
- Touching the other pane, or a floating tab's page (`focusesPane`), makes its tab the active one.
- `SplitDivider` is the slim handle in the gap, lying down between panes one above the other. A tap grows it into a pill of icon
  buttons (`SplitOption`), swap, float and exit, each named by a tooltip while held. Pushed well past the least share, it leaves the split with the other
  pane's tab still open.
- While a split view is on screen, or a neighboring tab would open one, `rememberPageSwipes` slides the addresses alone ([bar.md](bar.md)).

## To and from the tab switcher

`BrowserScreen` tells `TabSwitcherHost` where the `panes` rest, and `PageStage` records both live pages for a swipe up. The flight itself, for a
page alone and for two, is in [tabs.md](tabs.md).

## Choosing the other tab

- `TabPicker` (`ui/tabs`) is the state: the page it is for, whether there is still a tab to choose, and the choice until both pages are in place.
  `BrowserScreen` begins it from the menu (`toggleSplitView`) or as a drag lands, and ends it at once (`drop`) when the page is no
  longer on screen or there is no room. None of it is in `BrowserTabsState` before `openInSplit`.
- `TabSwitcherHost` shows it as a mode of the switcher: the grid without the page's card and beside it (`besidePage`), the same dock with
  other faces on two of its pieces (`PickFaces`), and a hole where the page is (`aroundPage`). One fraction runs the cards, the dock's glass and the page (`madeRoom`), under Back too.
- `SplitView.drawnBack` takes the page to its half by that fraction, and `drawnBackBy` says where it is. One above the other it is only cut off. Side by side, or in a
  `SurfaceView`, `PageStack.show` lays it out for the pane (`side`) from the start.
- The tab chosen flies from its card into the other pane (`TabPicker.slot` is the page's) as a `FlownPage`. The pane under it does not wait to be revealed (`SplitBeside.isCarried`).
- A new tab grows out of the bar's button into the pane (`NewTabEntrance`).
- `TabPicker.place` says what is chosen: `Pane`, or `Behind` for the tab a page is to float over ([floating-tabs.md](floating-tabs.md)). It has the texts, and `pageFor` where the page
  stands. `SplitView.stand` then takes the place of the pane's, and the tab chosen fills the screen under the page.

The drag into the upper half is in [tabs.md](tabs.md).

## Dragging a tab out of the strip

- `TabDrag` works over `Modifier.tabLifting` (`ui/bar`). The held chip rises into a card (`TabDragLayer`), and `SplitDropZone` shows where it lands: an outline while the finger is only
  `passing` over a side, for which nothing moves, and glass once it has rested there (`REST_MS`), when the side is `armed` and the page leans away from it (`SplitLean`). Let go, both count.
- **The middle of an edge** is a window's: `floatApproach` (pure) says so before the panes are asked, and `FloatZone` (`FloatTarget`, which the drag to all tabs draws too) grows from its slim tab into the
  window's outline (`TabDrag.windowAt`). Dropped, `BrowserController.dropInWindow` floats the tab, and the card flies on into it. The floating tab's own window crosses by itself.
- **Let go there**, the chip is back at once. The card, under the bar from then on, folds down to its picture and fades over
  the drawn page.
- **Let go elsewhere**, the card is the chip again by the time it is back: it draws the chip's own `ChipFace` and `ChipEndGlyph`, and
  goes to where `LiftedChip` says the chip is now.
- **Let go where it was held**, it also opens the `StripTabMenu` over the chip ([bar.md](bar.md)). Where pages cannot be cut to make room, holding opens
  only that.

## State

`BrowserController` holds at most one `SplitPair` for each set of tabs, never saved: `openInSplit`, `openPair` (two selected
tabs, by the pure `pairing`), `openLinkInSplit`, `swapSplit`, `setSplitRatio` and `exitSplit` (`browser/SplitTabs.kt`). `SplitSlot` is `First` (left or
upper) or `Second`. The focused pane is the stage's tab, `stageTabId`; `pairedSession` is the other's. While a
[floating tab](floating-tabs.md) has the focus, neither pane is the active tab, and `stageSession` is the focused one's.
