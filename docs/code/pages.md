# Showing a page: where the code is

What happens between an engine session and the screen, in `ui/browser`. [The index](README.md) says how paths are shortened.

Behavior: `docs/spec.md`, "The bar" and "Gestures". Decisions: ADR 0001 (`TextureView`), 0002 (covers, tab switches, slides,
status bar and bottom edge).

## The page and its cover

- `BrowserScreen` shows the active tab's page through `EngineSurface`.
- `PageCover` lies over it until its session has painted and its surface shows it: the tab's last picture, blurred, if taken in the same
  layout, or Fetch's background, with a loader over either. So the engine's blank colors never show.
- `PictureBlur.kt` blurs the picture once, small and off the main thread, so it needs no live blur.
- `PageCoverLook` has how much of the blur and the loader is there. A page that has to load is blurred from the picture's first frame, and gets
  the loader after `LOADER_DELAY_MS`. One that is loaded and only waits for its surface (`PageCoverState.isBrief`) gets both after `BRIEF_MS`.
- The tab switcher's hero draws the same look over its sharp picture, by how near it is to the page (`SwitcherPull.covers`, `drawOnHero`), so the blur
  comes and goes on the way. A swipe's `PageFace` stays sharp and fades out over the blurred cover.
- The loader goes with the cover, or before it once there is nothing left to wait for (`PageCoverState.isLoading`).
- It stays, without the picture, over a session whose page never came (`EngineSessionState.isAwaited`). The controller drops the tab's
  picture once the tab is at another address without a page.
- A page given more room (a fold, a turn, a split screen) stays in sight without the cover. Until it is laid out again, the room it
  does not reach yet is in its own background color ([engine.md](engine.md), `clearToPageColor`).

## Switching tabs

- `PageStage` over `PageStack` keeps the last tab's live page up until the new one has drawn, for at most 300 ms. The new page
  then fades in on the quick spring, or replaces it at once with reduced motion.
- Tabs picked in quick succession never wait for each other's fades.
- These cut instead, under the cover: the tab switcher, a change between regular and private, picture-in-picture and a `SurfaceView`.
- A new tab's page brings itself in over the last one (`NewTabEntrance`, see [tabs.md](tabs.md)).
- The status bar goes with the page in sight. An expanding preview brings its own ([links.md](links.md)).
- A floating tab's page is a layer too, over the others (`PageStack.floating`, [floating-tabs.md](floating-tabs.md)). A page that comes from its window or goes
  there keeps its layer, and with it its surface.

## Sliding between tabs

A sideways swipe on the pill slides the pages with the finger: `PageSwipes` over `PageSlide`, except with reduced motion or a
`SurfaceView`.

- Each page has a slot on one strip. The page leaving is live. The one coming in is behind its `PageFace` (the tab's picture, a
  stand-in or the new tab page) until it is in place and drawn.
- `Modifier.slidingPage` draws both back a little into round-cornered cards on the way.

## Where the page sits

- `FetchTopSafeArea` keeps the page clear of the status bar and, in landscape, of a side navigation bar or cutout, except in
  fullscreen and picture-in-picture.
- `PagePlaces.kt` tells the engine that place, for pages that load before the screen shows them: `pagePlaceAtStart` as Fetch starts, by Android's word for the
  window, and `FollowPagePlace` from then on. **Whatever changes where a lone page is, or `ToolbarGeometry`, has to change them too**, or each new page is laid out twice
  (`PageTest`). A page in a pane, a floating window or a preview gets its own size only with its surface.
- What the page's place goes by is read as it is laid out, not composed: Android tells of its bars in between, at a start.
- `FetchStatusBarEdge` fills the status bar, but not over the new tab page. It takes the page's color at its very top, read once the page settles and a few
  times a second as it scrolls, and kept per tab. Once content scrolls under it, the page's top edge shows live, blurred
  under a veil of the page's background.
- `SystemBarIcons` suits the system bars' icons to the page's colors at any scroll position.
- `BarEdge` (`ui/bar`, over `fetchPageBottomEdge`) blurs the bottom of the page in its own colors, from below the full bar to
  halfway up it, between the page and the bar. `barEdgeVisible` has the rule: only while the bar is browsing a loaded page.
- `rememberSiteTint` (`SiteTint.kt`, over `rememberFetchSiteWash`) washes all glass over a regular tab's page in a hint of the color at the
  page's top, with Site tint on. It fades out for private tabs, the new tab page and the switcher.

## Above the keyboard

Every page on screen makes room for the keyboard by itself, whichever view got there first (`PageKeyboard.kt`; why, in ADR 0001).

- `rememberKeyboardHeight` is what the keyboard takes at the window's foot. It changes once as the keyboard comes, when it is up, and once
  as it goes, when it sets off, so no page is laid out on the way.
- `keyboardOver` is a page's own share, by how far above the window's foot the page ends. Whoever shows a page lays its `EngineSurface`
  out that much shorter (`Modifier.shorterBy`) and passes the same number as `keyboard`.
- `PageStage` does so for each page on it, both of two panes side by side too, while a page has the focus or Find in page is open. One
  above the other, only for the pane with the focus ([split-view.md](split-view.md)). For a floating tab with the focus, only for its page (`FloatingTabWindow.coveredBy`). The keyboard for the address only
  covers the page. `PeekWindow` does it for a link preview, whose window ends above the keyboard.
- `ToolbarGeometry` leaves the system's navigation bar out of what covers the page meanwhile, as that is behind the keyboard.

## The keyboard's keys

The page that the bar shows has the focus, and with it a hardware keyboard's keys, however it came up.

- `PageStage` puts `Modifier.takesKeys` (`PageKeys.kt`) on the `EngineSurface` of the page the bar is for, a floating tab's while its window has the focus. It asks for the focus once, as the page becomes the one that
  takes the keys, so the user can still move it to the bar.
- `BrowserScreen` says when nothing else has a use for them (`takesKeys`). **Whatever new takes the focus in the same window goes in there**; a dialog has
  a window of its own.
- `releaseKeyboard` lets go of the focus for nothing in particular, after which the page takes it again (`focusReleases`).
- A field that has the focus in the page brings up no keyboard with it: `EngineSession.holdKeyboard`, until the user does something to the page.
- It waits for a keyboard on the screen to go, and leaves the focus alone with TalkBack.

## Pulling down

- `rememberPullToRefresh` (`PullToRefresh.kt`) works over the plain `PullRefreshState`. Held armed for 600 ms, counted by a ring around the
  glass disc, the pull becomes a hard refresh, `reload(bypassCache = true)`. Its own haptic and a "Hard refresh" pill of accent-washed
  glass say so before the finger lifts, and pulling back drops it.
- By the user's choice (`PullDown`) it does nothing instead.
- The pull itself is reported by the engine's view as `PagePull` ([engine.md](engine.md)). A pull to refresh claims it from its start
  (`PullToRefresh.onPull`), so the page hears no more of that finger. Where there is none to begin, the page keeps the whole gesture.
