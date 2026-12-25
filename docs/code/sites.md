# Sites: where the code is

What Fetch keeps and asks per site. [The index](README.md) says how paths are shortened.

Behavior: `docs/spec.md`, "Engine and privacy" and "Responsive tiers". Decisions: ADR 0001 (site data, icons), 0003 (desktop sites) and 0006
(dark pages).

## Choices per site

- Each kind of choice is a `SiteChoices` (`browser/`): regular ones in Room, private ones in memory.
- `BrowserController.siteSettings` (`SiteSettings`) joins them with the engine's `SitePermissions` for the site sheet and Settings. It also answers the engine's `CapturePolicy`:
  camera and microphone, which GeckoView never stores.
- `ui/sites` shows them. `SiteSheet` is the open site's, over `SiteControls`, its permissions one card of `SettingsDropdownRow`s. `SitesPageHost` is Settings' Sites page:
  every site with choices, its controls opening in place, reset one or all.

## Desktop and mobile sites

- Pages are desktop ones in Expanded and mobile ones in Compact, unless the site has an override. The menu's toggle stores one per
  origin in `SiteOverrideRepository`; private tabs keep theirs in memory. Choosing the tier's own mode removes it.
- A fold changes only each tab's next navigation. Each session's `DesktopModePolicy` picks the destination's mode before its request is
  sent, and `SiteModeNavigation` keeps a site's `m.` and `www.` hosts from looping.
- `desktopSite` (`DesktopSiteState`) tells the menu or Settings whether the active site follows the tier.

## Dark pages

- `DarkSites` does the same for darkened pages. `toggleDarkPage` stores a site's choice where it differs from the Dark web pages setting, and `darkSite`
  (`DarkSiteState`) tells the menu.
- While the app is light (`AppContainer.isAppDark`, the Theme setting with the device's mode that `MainActivity` reports), the setting and every choice are
  paused: kept but not applied (`BrowserEngine.setDarkPagesPaused`).
- The engine applies each change live, and the page's edge colors are read again.

## Cookies and site data

- `BrowserController.siteData` (`SiteDataManager`) lists and clears what sites keep. It joins the engine's `SiteDataStore` with the hosts in history and site settings, and reloads
  the page a clear was asked from.
- `SiteDataSection`, in the site sheet, has the site's cookie count and, except in private tabs, clearing its cookies and site data after
  `ClearSiteDataDialog`.
- `SiteDataListHost` fills Settings' `siteDataContent` slot: the sites with cookies, then those only known to Fetch, each cleared behind the
  same dialog. Its search is `SettingsSearchPill`, floating on glass while the list is long. `SiteDataListState`, held by `SettingsScreen`, keeps list, search and
  dialog across a fold.

## Page prompts and permissions

`EnginePromptHost` (`ui/prompts`) serves the session that asks: the preview's first, then the active tab's, then the other pane's
(`rememberAskingSession`). It has:

- glass dialogs for page prompts (alert, confirm, text, HTTP sign-in, `<select>` lists, leaving a page, resending a form)
  and for site permissions;
- the system document picker for file inputs;
- Android's permission dialog for the runtime permissions the engine needs.

## Site icons

- `FaviconStore` (`browser/`) keeps one per origin, from each session's `favicon`: PNG files under `cacheDir/favicons` for regular tabs, at most 500, the least
  recently used going first, with a bounded memory cache over them. Private tabs' are in memory only until the last one closes.
- `isAwaited` marks one that only has to be read back. The switcher's cards then leave the plate empty rather than show the initial.
- Clearing browsing data clears them but for open regular tabs' sites. Pinned shortcuts' outlast both.
- `ui/Favicons.kt` draws them on an `iconPlate` (`rememberFavicon`, `FaviconPlate`, over `LocalFavicons`), read off the main thread, in the strip, the switcher, Bookmarks and
  History, each falling back to the monogram.
