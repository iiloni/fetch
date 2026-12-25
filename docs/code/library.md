# The library sheets: where the code is

Bookmarks, History and Downloads, in `ui/library` and `ui/downloads`. [The index](README.md) says how paths are shortened.

Behavior: `docs/spec.md`, "Bookmarks and History" and "Downloads" under "Engine and privacy". Decision: ADR 0002 (how sheets leave, tiles over a
dock).

## What the sheets share

- `LibrarySheetHost` (`ui/browser`) shows them, over `LibraryRepositories` and `FetchDownloadManager`. The open site's settings are in the same host ([sites.md](sites.md)).
- `SwipeAway` (`ui/`) swipes a sheet away, up or down. It follows the finger from the header, or from the list when the gesture
  starts at the end it pulls against, and leaves the way it was swiped in place of the host's exit.
- `LibraryListSheet` (`LibraryTiles.kt`) is the layout of all three: a header, rows on `libraryTile`s that round off at their group's ends
  (`TileCorners`), and at the foot a `LibraryDock` with search, Back and Add, behind which the list dissolves (`dissolvingEdges`).
- `LibraryMotion.kt` has the motion, all of it only fading with reduced motion:
  - `LibraryPlaces` slides between a folder and the one around it, and fades between a list, results and `LibraryEmptyState`. What leaves is out
    of reach at once.
  - `rowMotion` moves rows, and `StartsAtTop` is for a new search.
  - `RowFocus` hands keyboard and TalkBack focus on from a deleted row.

## Bookmarks

- `BookmarksSheet` shows one folder at a time over its path (`FolderPathRow`), its folders two abreast on a wide sheet, with a More menu
  (`LibraryMenuButton`).
- `BookmarkFolders.kt` has the dialogs: a folder's name and place, the folder picker, which leaves out a folder being moved, and what
  deleting one takes along.
- `BookmarkTransfer` imports and exports through Android's document picker, off the main thread, with a dialog from its progress to its
  result. The formats are in [`docs/bookmark-files.md`](../bookmark-files.md).

## History

`HistorySheet` lists visits, and its `ClearBrowsingDataDialog` works over `BrowsingDataCleaner`. Settings opens the same dialog.

## Downloads

`DownloadsSheet` lists downloads with size, status and progress. Progress is read by the row it is for, so the list is not composed again
as bytes arrive. It checks off one that finishes in sight, opens finished files and cancels or removes entries. What saves them is in
[downloads.md](downloads.md).
