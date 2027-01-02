# Stored data: where the code is

`:core:data`, built by `DataModule`. Each table is behind a repository interface; nothing outside sees entities or DAOs.

Behavior: `docs/spec.md`, "Data stays local". Decisions: ADR 0003 (the bar's buttons), 0007 (tab groups) and 0009 (pinned tabs).

## Room

`FetchDatabase` is at version 8. `FetchMigrations.kt` has its migrations, and `core/data/schemas` its exported schemas. It holds:

- pinned shortcuts, history and downloads;
- bookmarks and their nested folders;
- site overrides: layout, dark pages, camera and microphone;
- saved tabs, whether each is pinned, and their groups.

## Bookmarks

- Folders are read together as a `BookmarkTree`, whose walks never recurse. A folder is moved and deleted with its contents in one transaction, never
  into itself.
- Each has a `position` among those beside it, with gaps. Whatever comes into a folder goes last, and `reorderFolders` and `reorderBookmarks` only trade
  the places of those they name. `BookmarkTree.sorted` has the same tree by name (`BookmarkOrder`); its lists of everything are always by name.
- `BookmarkFiles` reads and writes them as Netscape HTML or versioned JSON ([`docs/bookmark-files.md`](../bookmark-files.md)). It treats a file as untrusted: bounded in size, count
  and depth, flat rather than recursive, web addresses only.
- `import` merges a file in one transaction.

## Settings

`SettingsRepository` keeps them in DataStore:

| Setting | Type |
| --- | --- |
| Scroll collapse | `CollapseStrategy`, `expandOnlyOnTap` |
| The bar | `UrlPillSide`, `CompactBarStyle`, `ExpandedBarStyle`, each `BarForm`'s `BarButtons`, `pinnedTabsAsIcons`, the fixed `BarPosition` |
| Gestures | `BarGestures` |
| Search | the `SearchEngines` catalog |
| Appearance | `ThemeMode`, pure black, dark web pages, live blur and site tint |
| Floating tabs | `FloatedPageChoice`, and `FloatingSide`, which is remembered and has no row in Settings |
| Translation | `TranslationService`, `TranslationOfferSettings` |
| Bookmarks | `BookmarkOrder`, chosen in the sheet's menu |
| Privacy | `TrackingProtectionLevel` |
| Developer | `developerMode`, and `devConsoleEnabled`, the console's own switch, which counts only with it: `isDevConsoleOn` |
