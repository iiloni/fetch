# The engine adapter: where the code is

`:core:engine`, the only module that depends on GeckoView. Interfaces are at its root, their GeckoView implementations in `gecko/`,
uBlock Origin in `extensions/`.

Decisions: ADR 0001 (why each of these works as it does, and what GeckoView 162 cannot tell), 0004 (uBlock Origin) and 0006 (dark
pages).

## Interfaces and implementations

- `BrowserEngine` (`GeckoBrowserEngine`) opens sessions and holds what is for all of them.
- `EngineSession` (`GeckoEngineSession`) is one page: state, scroll and events as flows, and navigation, desktop mode and dynamic toolbar calls.
- `PrivateSessions` keeps private browsing going from one private session to the next: the last one with a page closes only once the one being opened has its own, five seconds
  later at most. Until then it is hidden and silent, loads nothing more and is refused every permission. One that uses the camera or microphone closes at once.
- `EngineSurface` is the composable that shows a session, with a `RenderBackend` of `TextureView` or `SurfaceView`.
- `FetchGeckoView` is the view in it. It reports a finger pulling the page down at its top (`PagePull`), and up at its end where `EngineSurface`
  asks for that (`pullsUp`), and keeps the rest of the gesture from the page for whoever claims it. It marks itself important for autofill, whose delegate is GeckoView's own, installed by the view.
- **The keyboard.** `EngineSurface(keyboard = …)` tells its page how much of its own height the keyboard has, and whoever shows the page makes the surface that
  much shorter ([pages.md](pages.md)). `FetchGeckoView` keeps GeckoView's own listener for it to itself (`addWindowInsetsListener`), has the engine
  scroll to the field in use (`scrollToFocusedField`, in GeckoView's own package), and holds the last frame in place until there is one of the new size (`keepFrameInPlace`).
  `KeyboardRequests` is what the page asks of it, and passes over what it asks only because the app gave it the focus (`holdKeyboard`).
  Without a connection to a field, `FetchGeckoView` tells Android of none, or the input method would keep the keys.
- `BrowserEngine.setActivityLauncher` (and `releaseActivityLauncher`) takes the visible activity for the runtime's `ActivityDelegate` (`ActivityForwarder`), which fails at once without one.

## Addresses and apps

- `AddressResolver` turns typed input into a URL or a search. A bare dotted name loads only with a suffix `PublicSuffixes` knows: the Public
  Suffix List's top-level domains, generated into `PublicSuffixData.kt` by `scripts/update-public-suffixes.py`, and local names.
- `ExternalApps` has `LinkKind`, and `AndroidExternalApps`, which hands followed links to the app that Android's domain verification says owns them, or to the app for a
  non-web scheme, with intents that never reach a browser.

## Links and windows

- `EngineSession.loadUrl` is the user's own address. `EngineSession.loadLink` follows a link as if from its page, referrer and all, or from no website when there is no page to
  name.
- A link that asks for a new tab gets a window of the engine's (`EngineEvent.OpenInNewTab.session`, through `onNewSession`), loaded just as its page asked. It comes from a session
  that `setOpensWindows`, as tabs' and a preview's do, while it is on screen. Whoever hears of it makes it a tab's or closes it.
- One opened empty is held back (`holdEmpty`) until its page sends it to the web (`emptyWindowDecision`), and closes if that takes too long.
- `EngineEvent.WindowCalled` is GeckoView's `onFocusRequest`, with the page that has just sent the window on, if one has. `EngineEvent.PageTapped` is a finger's
  tap on the page (`FetchGeckoView.onTap`).
- `EngineSessionState.isCloseRequested` is a page's `window.close()`. Who heeds it is in [tabs.md](tabs.md).

## State and painting

- `EngineSessionState.url` is the page on screen. `loadingUrl` is what the user asked for while that page is still up, and `address` the one of them to
  show. `isAwaited` says that nothing has come of `url` yet, and `hasPage` that its page is there. Whatever goes by the page's site reads `url`; only the bar and the preview
  read `address`.
- `PageLoad` works them out from GeckoView's callbacks.
- `LayoutMode` holds the engine's desktop or mobile settings back until the tab requests another page, as the engine uses them on the page
  showing too: the viewport at its next resize, the user agent at once. It gives the page its own back when a load comes to nothing. `HistoryEntry.document`
  tells Back and Forward to another page from those within one (`pushState`), which load nothing.
- Sessions save and restore their engine state. `flushState` brings it up to date first. `FirstPageGate` keeps the blank document Gecko opens with from
  passing for the page asked for, and a restored new tab page's history, which Gecko never reports. `EarlySteps` holds Back and Forward until a
  restored page is there, for a second at most, as Gecko can lose them before.
- `hasPainted` says whether a session has painted, and `surfacePainted` whether the surface showing it has its page yet. `SurfacePaintGate` tells by the `TextureView`'s
  frames, passing over the engine's flat blank ones.
- `TextureSurface` takes the engine's surface away while the window is hidden and gives it back when shown, as a `SurfaceView`'s. It keeps GeckoView
  from taking it up again on every frame, which left pages black after coming back.
- `FetchGeckoView.clearToPageColor` reads the page's background off the `TextureView` just before its surface grows, and has the engine
  clear to it. GeckoView's own clear color is white, which showed beside a dark page after a fold until it was laid out again. For a
  fold while the window is hidden, when there is no frame to read, `samplePageEdgeColors` sets it as well.
- `withRenderBackendPerPage`, in GeckoView's package, has the engine start with a render backend for each page. Sharing one, a page lost its drawing to the memory
  another gave back, and was black when next resized.
- `EngineScroll.placements` tell a page put at a position, or moved by itself, from one the user scrolled there. They leave the bar as it is. `PagePlacement` takes every
  move for the page's own until the user first acts on it: a touch, the wheel or a key (`FetchGeckoView.onUserInput`), an action of TalkBack's (`PageAccessibility`) or
  find in page. From then on a page that scrolls itself passes for the user.
- `SelfScrollRepair` puts a page right that has scrolled itself to its foot. With the bar in view, Gecko's compositor stops short of where the page went, by the
  height of the bar, and the top of what is in sight stays blank. So a page that moved without the user is scrolled by nothing, twice, once it rests or is back in sight.
  That would stop a page in the middle of a smooth scroll, so it waits longer for a page that goes step by step, and after the wheel or a key that scrolls
  (`FetchGeckoView.onScrollInput`).
- `expectSize`, in GeckoView's package, gives a session's window the size and the room for the bar that its page will have on the screen, as it opens. Until its surface
  comes it would have none: a page that goes to its foot in that time could end a screen short of it, and any page would hear of a `resize` later (ADR 0001). The app says
  where pages go through `BrowserEngine.expectPagesAt` ([pages.md](pages.md)).
- Pictures: a session captures thumbnails, and with `captureFrame` the frame on screen, without having the engine draw.
- `samplePageEdgeColors` reads the colors behind the top and bottom of the page, from strips read back from the render view. `pageBackgroundColor` takes each one's most
  common shade, and `pageSideColor` the page's background from its sides, which buttons and pictures keep clear of.

## What a session offers

| What | Where |
| --- | --- |
| Find in page | `findState`, `findInPage`, `findNext`, `findPrevious`, `clearFind`; `PageFinder` over GeckoView's `SessionFinder`, keeping only the latest answer |
| Held links and images | `EngineEvent.LongPressed` with a `PageHold`: a `PageLink`, a `PageImage` or both |
| A held image's picture | `loadImage`, by `PageImageLoader` over `GeckoWebExecutor` in the session's browsing mode: cookies only to the page's own host or one above or below it, the page's origin as referrer, every redirect checked by `isLoadableImage`. It becomes a `DownloadRequest` named and typed by its first bytes, `ImageFormat` |
| Selected text | `selection`, a `PageSelection`, while `setOffersSelectionActions`. `GeckoSelectionDelegate` leaves fields, and everything otherwise, to GeckoView's own floating toolbar, `FetchGeckoView.selectionToolbar` |
| Translating the page | `translation`, a `PageTranslation`, with `translate` and `showOriginal`, by `TranslationTracker`; the languages are the engine's `translator` ([translate.md](translate.md)) |
| Visits | Reported as they happen, never for private sessions |
| Downloads | `EngineEvent.DownloadRequested`, for a response the engine will not display. `downloadRequestOf` builds the `DownloadRequest`: file name from `Content-Disposition` or the URL, type, length, the page it came from and Gecko's own response `body` |
| Media | `EngineSessionState.media` (`MediaPlaybackState`), from GeckoView's media session, with `playMedia`, `pauseMedia` and `stopMedia` |
| The fullscreen video | `video` (`PageVideo`), the page's word, with `controlVideo` (`VideoCommand`) |

## What a page waits on

- Each session queues one-shot requests (`EngineRequest`, `EngineRequestQueue`): `prompt` (`EnginePromptRequest`) and `permissionRequest` (`EnginePermissionRequest`), filled by `GeckoPromptDelegate` and
  `GeckoPermissionDelegate`.
- They are dismissed when the session closes or its content process dies, so no `GeckoResult` is left pending.
- Android runtime permission requests go to one queue the engine shares, which every session's `permissionRequest` shows first.
- `GeckoPermissionDelegate` looks a stored answer up before asking, as Gecko asks about location whatever it has stored.

## Site permissions and data

- `BrowserEngine.sitePermissions` (`GeckoSitePermissions`, over GeckoView's `StorageController`) lists and changes the site permissions Gecko stores.
- `BrowserEngine.siteData` (`GeckoSiteDataStore`) counts each site's regular cookies and clears a whole site with `clearDataFromBaseDomain`.
- `BrowserEngine.clearBrowsingData` clears the engine's cookies, site data, caches and site permissions for History's "Clear browsing data".
- `BrowserEngine.setTrackingProtection` changes the running engine's content blocking live, and is remembered until the runtime starts.

## Built-in extensions

GeckoView has no API for six things, so each has a small extension of Fetch's own in `assets/extensions`:

| Extension | Installed by | What it does |
| --- | --- | --- |
| `favicons` | `PageIconHelper` | Reports each page's `<link rel=icon>`s. `iconChoices` picks from them, then `/favicon.ico`, then SVGs, which `IsolatedSvgIconDrawer` has `SvgIconService` draw in an isolated process that ends with each. `PageIconLoader` fetches through `GeckoWebExecutor` without cookies, in the private context for private tabs, checking every address and redirect (`isLoadableIcon`). The result is `EngineSession.favicon` (`EngineFavicon`) |
| `darkpages` | `DarkPagesHelper`, the first time a page is to be darkened | Darkens light pages with Dark Reader's bundled engine |
| `sitedata` | `SiteDataHelper`, when first asked | Counts cookies, and passes on only sites and counts |
| `linkpreviews` | `LinkPreviewHelper`, while previews are on, or from the first preview on | Hands tapped links over rather than have them followed |
| `videocontrols` | `VideoControlsHelper`, while Fetch's video controls are not off | Tells of the video that has the whole screen, controls it and hides the site's controls under Fetch's ([downloads.md](downloads.md)) |
| `devconsole` | `DevConsoleHelper`, only while the dev console is on | Tells of one page's console, requests and storage, runs what the user types and changes what they edit ([devconsole.md](devconsole.md)) |

**Dark pages.** `BrowserEngine.setDarkPages` and `setDarkPageSites` feed `LiveDarkPages`, with `setDarkPagesPaused` over both. `DarkPagesHelper` sends the extension `DarkPages` over a native port and sets the preferred
color scheme while every page is darkened. Its `background.js` registers the content scripts only while needed, apart for regular and
private tabs. `content.js` darkens a page from its start and lets go of one that is dark by itself (`detector.js`, `sites.js`).
Unlike Dark Reader's, `detector.js` converts `oklch()`, `lab()`, `color()` and the like by arithmetic, not on a canvas (ADR 0006).
`scripts/tests/dark_pages.test.mjs` and the end-to-end `DarkPagesTest` test it.

**The device's theme.** `BrowserEngine.setDeviceTheme` (`LiveDeviceTheme`) is what pages are told otherwise. The activity gives it as it starts and with each change
(`AppContainer.onConfigurationChanged`): GeckoView hears of a change only through a view that shows a page, so not while there is no activity. The end-to-end
`DeviceThemeTest` tests it.

**Link previews.** `BrowserEngine.setLinkPreviews` (`LinkPreviews`, off by default) turns them on. The helper tells each page over a port which links to report: none
unless its session `setOffersLinkPreviews`, as tabs' do. A preview's `setKeepsTabLinks` instead: whatever the setting, its pages and their own
frames report only links for a new tab. For the length of a tap on a link or its card, `watchOpen` in `links.js` also looks at what the page asks `window.open` for. A tap becomes `EngineEvent.LinkTapped` (`LinkTap`, with the link's place in the window).
`scripts/tests/link_previews.test.mjs` tests it.

**Video controls.** `BrowserEngine.setVideoControls` turns them on. `video.js` is in every frame, as embedded players are, and connects to `VideoControlsHelper` only while
something in that frame is fullscreen. It picks the video that fills the window, in shadow trees too, and tells where it is once a second and with each change. While Fetch's controls show,
`background.js` adds a user style sheet to that frame which hides all but the video. `scripts/tests/video_controls.test.mjs` and the end-to-end `VideoControlsTest` test it. It
and `linkpreviews` come and go through the same `BuiltInExtension`.

## uBlock Origin

`BrowserEngine.extensions` is the `ExtensionManager`. When the runtime starts, `UBlockOriginInstaller`:

1. lists GeckoView's add-ons and, if uBlock Origin is missing or older than the release pinned in `UBlockOrigin`, downloads it from
   addons.mozilla.org (`HttpAmoClient`) and checks the pinned SHA-256;
2. installs it through `GeckoExtensionHost`, which denies every other add-on prompt, and allows it in private tabs;
3. reports `AdBlockerStatus`, and `isRunning` while a run is under way.

An upgrade that GeckoView postpones to its next start (`InstallPostponedException`) is no failure: the older copy stays `Installed`,
and the process doesn't download that release again. The `.xpi` stays until the next start, as GeckoView installs from it if
uBlock Origin restarts itself first.

Once a day it asks AMO's v5 API for newer releases without installing them. `scripts/ublock-bump.py` moves the pin, in a weekly PR.

## Fakes for other modules' tests

`testFixtures` hold `FakeBrowserEngine`, `FakeEngineSession` (with `startLoad` and `awaitPage` for a load whose page is still to come, `emptySurface`, `showPrompt`, `requestPermission`, `requestDownload`, `updateMedia`, `select` and find in page over `pageText`), `FakeSiteDataStore`, `FakeSitePermissions`, `FakePageTranslator` (and a session's `updateTranslation`),
`FakeDevConsoleBridge` (`tell` plays the page) and `FakeExtensionManager`. `EngineSurface` shows an empty tagged box for a fake session.
