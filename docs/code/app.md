# The app: where the code is

How Fetch starts and what everything else hangs from. [The index](README.md) says how paths are shortened.

Decisions: ADR 0001 (engine, modules, dependency injection), 0002 (splash, icons, Back previews), 0003 (tiers).

## Starting up

- `FetchApplication` creates the hand-wired `AppContainer`, which holds everything that outlives the
  activity: the engine, `BrowserController`, repositories, downloads, media and the updater.
- `EngineSettingsBinding` follows the Tracking Protection, Dark web pages and link preview settings into the engine.
- `MainActivity` is edge-to-edge and `singleTask`. It handles size, fold, density, color mode and keyboard changes
  itself, so folding, rotating and resizing keep the page, its surface and whatever the chrome shows. It opens
  `http(s)` `ACTION_VIEW` links from other apps as new tabs, and the first link in text they share (`ACTION_SEND`, `SharedLink.kt`).
  Fetch's own share sheets leave it out (`ui/ShareSheet.kt`).
- It draws `BrowserScreen` (`ui/browser`), and over that, in this order: Settings, page prompts, the download prompt and
  the update prompt. It also starts the media bridge and the download notifications, and keeps picture-in-picture
  parameters in step with the active tab.
- It is the engine's `EngineActivityLauncher` (`ActivityResultEngineLauncher`, in `ui/prompts`), which starts WebAuthn's Google Play
  services sheets and returns their results.
- The manifest declares `CREDENTIAL_MANAGER_SET_ORIGIN` for passkeys; camera, microphone and location for sites the
  user allows; picture-in-picture for the activity; notifications and the foreground service
  for downloads; and another for media that plays out of sight (`mediaPlayback`, [downloads.md](downloads.md)).

## Theme and splash

- `FetchAppTheme` (`ui/`) wraps `FetchTheme`. The window's background and the system bars' icons follow `ThemeMode` and
  Pure black live, from `AppContainer.theme`.
- The splash is `Theme.Fetch`: the palette's paper around the app icon in use. `setSplashScreenTheme` is handed
  another theme for the next cold start when needed:

  | When | Theme |
  | --- | --- |
  | The Theme setting is not the device's mode | `Theme.Fetch.Splash.Light`, `.Dark` |
  | Pure black | `.Black`, `.SystemBlack` |
  | The chosen app icon is not the application's | the `StableIcon` and `PreviewIcon` variants of each |

- It is held until the setting and the saved tabs are read and the open page's picture is ready, at most 400 ms.
- `SplashHandoff` (`ui/splash`) hands over: its icon flies to the new tab page's wordmark and becomes it. Over anything
  else, and with reduced motion, it fades.

## The app icon

- `appicon/` (`AppIcon`, `AppIcons`) switches the launcher entry. The manifest's `MAIN`/`LAUNCHER` filter is on three
  `activity-alias`es of `MainActivity` (`.StableIcon`, `.PreviewIcon`, `.DevIcon`). Each channel enables its own by
  default (`res/values/app_icons.xml` in its source set).
- `AppIcons.select` enables the chosen alias before disabling the others, and restores them if that fails. Android keeps the
  choice; `AppIcons.current` carries it to the wordmark, the splash and Settings.
- The application icon, shown outside the launcher, is Stable's on stable and preview and Dev's on dev
  (`src/dev/AndroidManifest.xml`).

## Tiers

`LayoutTierPolicy` (`tier/`) picks Compact or Expanded from `WindowGeometry`: the window's size and `FoldingFeature`s, read by
`rememberWindowGeometry`. The thresholds and reasons are in ADR 0003.

## System Back

- One `BackStepHandler` (`ui/BackPreview.kt`) in `BrowserScreen` picks the top layer's `BackStep`, in this order: menu,
  library sheet, the switcher's selection, switcher, editing, find, the selected text's menu, the selected text,
  fullscreen, the dev console (`DevConsoleState.backStep`), a floating tab's window at its page's first page, then the Back of the tab with the focus.
- Split view's handle, an open bookmark folder, the link menu and the peek have handlers of their own above it. None takes Back
  while Settings covers the browser. Without a step, Back is Android's.
- Each step has a `BackPreview`, the predictive gesture's progress, which its surface draws:

  | Surface | Drawn by |
  | --- | --- |
  | Library sheets | `drawSheetBack` |
  | The peek | `FloatingWindow` |
  | The dev console, a floating tab's window | `EdgePark`'s `lean`, part of the way to being parked |
  | The switcher's selection bar | `DockMorph` |
  | The overflow and link menus, split view's pill, Settings' picker | `rememberFetchPopover`'s `back` |
  | The switcher | `TabSwitcherHost`'s scrub of its zoom |
  | The page, but not the companion pane | `Modifier.pageBack` (`PageBack.kt`), and the status bar's edge with it |
  | Settings | `SettingsHost`, by itself |

- Editing, find, selected text, fullscreen and going up a bookmark folder have no preview to draw.
- A gesture called off springs back. One that goes through hands over to the surface's exit where it is.

## Typing in private browsing

`KeyboardPrivacy` (`ui/KeyboardPrivacy.kt`) adds `IME_FLAG_NO_PERSONALIZED_LEARNING` to what the keyboard is told, also in dialogs
opened inside it. It wraps the bar's pill, the library sheets, Settings, a tab group's name (by the group's mode) and the
page prompts (by the asking session's). GeckoView does the same for private pages' own fields.

## Private browsing in Android's app switcher

- `showsPrivateBrowsing` (`ui/browser/RecentsPrivacy.kt`) is the rule for when private browsing shows. `RecentsPrivacy`, in `BrowserScreen`, feeds it and tells
  `RecentsCover` at once when it begins, and a second after it ends, once what was private has left the screen.
- `RecentsCover` (`ui/`, held by `MainActivity`) does two things, as the card is a picture only once Fetch has left the screen:
  - **The picture:** `setRecentsScreenshotEnabled(false)`, from Android 13. The task's background color is the card then, and what Fetch comes back
    from; without one it is near white in any theme.
  - **The live window,** which is in the card while the switcher was opened from Fetch: a plain color over every window of Fetch's, dialogs included, with "Private tab" on the main one (`CoverDrawable`).
    The sign for it is `onTopResumedActivityChanged(false)` with no pause after it. A share sheet, a permission's dialog and the home screen do pause Fetch,
    and the notification shade does neither. Seen on Android 16's own launcher (`RecentsTest`); another maker's may differ.
