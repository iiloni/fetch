# Split view: where the code is

Two tabs side by side in the Expanded tier, in `ui/split`. [The index](README.md) says how paths are shortened.

Behavior: `docs/spec.md`, "Split view". Decision: ADR 0003.

## The panes

- `SplitView` has the panes' places. `PageStack.companion` is the page beside the active one. Both pages stay in the layers
  and views they had.
- `Modifier.splitPane` lays a page out for its resting pane and draws it anywhere else as a scaled, rounded picture. `paneBlur`
  blurs that by how far off its width is. Each pane is on a `PaneMotion`.
- Touching the other pane (`focusesPane`) makes its tab the active one.
- `SplitDivider` is the slim handle in the gap. A tap grows it into a pill of two icon buttons, swap and exit, each named by a tooltip
  while held. Pushed well past `MIN_PANE`, it leaves the split with the other pane's tab still open.
- A tier change to Compact ends the split in one frame.

## Dragging a tab out of the strip

- `TabDrag` works over `Modifier.tabLifting` (`ui/bar`). The held chip rises into a card (`TabDragLayer`), the page leans away from the side
  it nears (`SplitLean`), and `SplitDropZone` shows where it lands.
- **Let go there**, the chip is back at once. The card, under the bar from then on, folds down to its picture and fades over
  the drawn page.
- **Let go elsewhere**, the card is the chip again by the time it is back: it draws the chip's own `ChipFace` and `ChipEndGlyph`, and
  goes to where `LiftedChip` says the chip is now.

## State

`BrowserController` holds at most one `SplitPair` for each set of tabs, never saved: `openInSplit`, `swapSplit`, `setSplitRatio` and `exitSplit`
(`browser/SplitTabs.kt`). The focused pane is the active tab; `pairedSession` is the other's.
