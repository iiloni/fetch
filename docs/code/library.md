# The library sheets: where the code is

Bookmarks, History and Downloads, in `ui/library` and `ui/downloads`. [The index](README.md) says how paths are shortened.

Behavior: `docs/spec.md`, "Bookmarks and History" and "Downloads" under "Engine and privacy". Decisions: ADR 0002 (how sheets leave, tiles over a
dock) and 0003 (sheets at the side).

## What the sheets share

- `LibrarySheetHost` (`ui/browser`) shows them, over `LibraryRepositories` and `FetchDownloadManager`. The open site's settings and the page's translation are in the same host ([sites.md](sites.md), [translate.md](translate.md)).
- `SwipeAway` (`ui/`) swipes a sheet away, up or down. It follows the finger from the header, or from the list when the gesture
  starts at the end it pulls against, and leaves the way it was swiped in place of the host's exit.
- `LibraryListSheet` (`LibraryTiles.kt`) is the layout of all three: a header, rows on `libraryTile`s that round off at their group's ends
  (`TileCorners`), and at the foot a `LibraryDock` with search, Back and Add, behind which the list dissolves (`dissolvingEdges`).
- `LibraryMotion.kt` has the motion, all of it only fading with reduced motion:
  - `LibraryPlaces` slides between a folder and the one around it, and fades between a list, results and `LibraryEmptyState`. What leaves is out
    of reach at once.
  - `rowMotion` moves rows, and `StartsAtTop` is for a new search.
  - `RowFocus` hands keyboard and TalkBack focus on from a deleted row.
- `LibrarySelection.kt` has the header and the bar while several rows are being selected, over `ItemSelection` (`ui/`), which the tab
  switcher shares. Bookmarks and Downloads add their own actions (`BookmarkSelection.kt`, `DownloadSelection.kt`). A `LibraryRow` with `onHold` can be held, and shows whether it is `selected`.
- `LibraryPeriods.kt` groups rows by how long ago they were (`groupByPeriod`), anew as a day begins. Each list names the periods it uses.
- `SwipeRow` lets a row be swiped to either side for a `SwipeAction`. `SwipeReveal`, the tile that grows behind it, is History's too.

## At the side in the Expanded tier

- The host gives the sheets a `side` there: the URL pill's or, with two rows, the menu button's (`sideWindowSide`). They are a
  phone-wide window (`sideWindowSize`, both in `ui/window/SideWindow.kt`) between the status bar and the bar. A fold only changes the layout.
- `EdgePark` (`ui/window`, shared with the [dev console](devconsole.md)) parks the window when it is pushed out over that side, from anywhere but a row (`keepsSidewaysDrags`, in `libraryTile`).
  Only its `ParkHandle` is left at the edge to pull it back by, and `BrowserScreen` counts it as closed (`sheetOpen`). The
  handle is away while the dev console is open at the same side.

## Bookmarks

- `BookmarksSheet` shows one folder at a time over its path (`FolderPathRow`), its folders two abreast where the sheet is wide enough, with a More menu
  (`LibraryMenuButton`).
- `BookmarkEditor.kt` has a bookmark's dialog, and `AddedBookmarkEditor`, which opens it over the browser for a page that was just bookmarked:
  `rememberBookmarkToggle` (`ui/browser/PageActions.kt`) tells `BrowserScreen` which that is.
- `BookmarkFolders.kt` has the dialogs: a folder's name and place, the folder picker, which leaves out a folder being moved, and what
  deleting one takes along.
- `BookmarkSelection.kt` has what can be done with several: its bar, what is asked first, and sharing. `ChosenBookmarks` is what is
  chosen of the place on screen, and its `reach` everything in the folders among it. The tabs are opened by `BrowserController.openTabs`.
- `RowDrag` (`RowDrag.kt`) puts the rows of a lazy grid in order by hand, in groups that keep to themselves. `dragsRows` on the list follows the finger
  ahead of the rows, `draggedRow` draws a row where it is and has TalkBack's actions, and `RowDragOrder` shows a new order until it is stored. A hold
  both selects and lifts: moved on from there, `ItemSelection.undoHold` takes the choice back. Only in the user's own `BookmarkOrder`, and not in results.
- `BookmarkTransfer` imports and exports through Android's document picker, off the main thread, with a dialog from its progress to its
  result. The formats are in [`docs/bookmark-files.md`](../bookmark-files.md).

## History

`HistorySheet` lists visits, and its `ClearBrowsingDataDialog` works over `BrowsingDataCleaner`. Settings opens the same dialog.

## Downloads

In `ui/downloads`:

- `DownloadsSheet` lists downloads with size, status and progress. Progress is read by the row it is for (`DownloadRowActions.live`), so the list is not
  composed again as bytes arrive. It checks off one that finishes in sight. It also keeps which rows are swiped out and which dialog is open, by id: each is
  shown for what is in the list by then.
- `ManageDownloads.kt` has what can be done to them (`DownloadActions`), the share sheet's intent and what is said when something goes wrong.
- `DownloadDialogs.kt` asks before deleting and for a new name. `DownloadSelection.kt` has the header and the bar while several are being selected.

What saves, deletes and renames the files is in [downloads.md](downloads.md).
