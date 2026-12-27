# 0008: Floating tabs, and windows at the edges

Status: accepted (2026-12-26)

## Context

Split view gives two pages an equal part of the screen. Something to glance at, listen to or open links from wants less than that,
and wants to be put away without being closed. The dev console had already brought a window that stands at an edge and parks over
it ([0003](0003-responsive-tiers-and-ergonomics.md)), with a note to decide who has the edge once a second one came.

## Decisions

**A floating tab is an ordinary tab whose page stands in a window.** It keeps its place in the list, its group, its chip and its card.
`FloatingTab` names a tab and holds a side, whether it is parked and whether it has the focus. There is one for each set of tabs, in memory
only, and every change goes through the pure transitions in `FloatingTabs.kt`. A list of floating tabs would have
asked for a memory limit, a stack of windows and a row of handles, for a wish that one of them covers.

**The stage and the focus are two things.** `stageTabId` is the tab under the window, or the focused pane there: what arranges pages, what a
restart brings back and what a swipe on the bar counts from. `activeTabId` is the page touched last, which is the floating one while its window has the
focus. What acts on a page reads that, so the bar, the menu, Find in page and Back work on the window without knowing about it, as they do on a pane.
The floating tab is never the stage's as well: one session cannot be shown twice.

**A window never floats over nothing.** When the last other tab closes, or there is no room for both, choosing the floating tab fills the screen with it.

**Parked, it is a background tab with a handle.** Its page leaves the screen as in any tab switch, so nothing runs for the sake of a handle, and it comes
back under the picture taken as it left, in the window's own shape. It counts among the tabs shown last, so it is suspended after the
others. Keeping it live would have cost a third page on the phones that can least afford it.

**Parked is the user's, aside is ours.** Parked, a window stays away as a handle until it is fetched. Aside, something else has the room for a moment: the
window goes without a handle, its page stays live, and it comes back by itself. For the keyboard of a field under it
the window goes with its handle showing, as the field could otherwise end up beneath it: Gecko scrolls a field into its page's view and cannot
know that something covers the top of that.

**One window is open at a time.** The dev console and the floating tab each park the other as they open, on every screen: two side windows would cover an
unfolded phone. Parked, both may be there. At the top their handles hang side by side from one shelf, as two
pieces of glass over the status bar would show as a darker one. At a side there are two at most, and a third parking there closes the library's window, the
cheapest to open again.

**Windows park at edges, things in passing are pills above the bar.** The pills make way for a window at a side, not it for them: its row is at the foot, where they float, so they share the side it leaves free.

**A window at the top has a pill above the bar as well** (added 2026-12-27). First the bottom edge got nothing for windows, so that a parked tab or console was told from a parked
preview by its place alone. But the top of a phone is out of a thumb's reach, for the handle and for a window that is in the way. So one pill there parks the window and brings it down. Its
arrow, which goes the way the window will, tells it from a preview's, and the handle stays what says where the window is. There is one pill for both windows, for the one used last, as
the row has Back and Forward, a closed tab and a parked preview on it too. At a side the handle is within reach, and there is none.

**The page is a layer of the page area, and its controls are glass over it.** Moving a page's view to another parent empties its surface, so a tab
must keep one view from full screen to window to pane, and the window's page is one more layer of `PageStage`. That is what the glass blurs, so
glass cannot be inside it, and the row, ring and handle are drawn above. Both take their place from one `EdgeWindowState`, and both have its
plan settle it as they are laid out: a place written by one of them would reach the other a frame late, and the two would part.

**The controls are at the window's foot.** There a thumb reaches them on every screen, the line an upright phone's window is resized by is on them, and a header with a grab
bar as well would have cost the page another row. The site's name is not among them: the window with the focus is the one the address bar names. Every drag of the window starts on them, never on the page, which has gestures of its own.

**A page is laid out once for a drag.** While a finger resizes the window its page keeps its size, cut off or followed by its own color, as a pane's does.

## Consequences

- Overlapping pages need the `TextureView` backend, Fetch's default. With the `SurfaceView` one the window comes and goes at once, on an opaque ground.
- At most three pages are live, as with a preview over a split view.
- Whatever brings a tab up must ask `BrowserTabsState.showing`, or the same rule by another name, or it could put the floating tab on the stage.
- Neither a floating tab nor a split view outlasts a restart. Both tabs are still there. **Revisit trigger:** a wish for that, which needs a database migration.
- **Revisit trigger:** a third window at the edges; then its place among the handles needs a rule rather than fixed shifts.
