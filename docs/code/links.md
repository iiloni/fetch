# Links and images: where the code is

[The index](README.md) says how paths are shortened.

Behavior: `docs/spec.md`, "Links and peek previews" and "Images". Decision: ADR 0001, whose sections on links, windows and
images also say what GeckoView cannot tell.

## Held links and images

- The engine reports a hold as `EngineEvent.LongPressed` and a tap to preview as `EngineEvent.LinkTapped`. `LinkPeeks` (`browser/LinkPeek.kt`) holds what
  they lead to: `linkMenu` and `peek`.
- `LinkMenu` (`ui/peek`) is thick glass at the finger. For a link: peek (after Open link while a tap would preview it), new tab, split view
  where two pages fit, copy and share, with only the last two for a link that is no web page. For an image: new tab, copy, copy
  address, save and share, without the addresses for a `data:` or `blob:` one. An image that is a link has both sets under a
  switch, one at a time, the menu's top staying where it is.
- `ImageHandoverHost` has the toasts and opens the share sheet.

## The picture itself

`ImageActions` (`images/`, one in `AppContainer`) saves a held image through `FetchDownloadManager.request`, and copies or shares it through
`ImageHandover`, at most 32 MB:

- **A regular tab's** is a file under `cacheDir/shared_images` behind `ImageFileProvider`. It is deleted at the first launch a day or more later
  (`tidy`) or with the browsing data.
- **A private tab's** is in memory alone (`PrivateImages`), given out by `PrivateImageProvider` through a proxy file descriptor until
  private browsing ends.

## The link preview

- `PeekWindow` (`ui/peek`) is a live page in a window that floats over the dimmed page and under the bar, which steps aside. Its
  controls are outside it.
- `PeekMenu` (`ui/peek`) is what a tap on the site opens. It is laid out in the preview's own window, as one of its own would take the keyboard from the
  page, and its glass has no live blur, which would be of the page under the preview. `PeekControls` has a button for Share too from a row of
  `ROOMY_ROW` on, and always in the column.
- `ui/window` has what is not the preview's own. `floatingWindowPlan` lays window and controls out. `FloatingWindow` moves it: out of the
  link's place (`LinkPeek.origin`), under a finger or a Back gesture, back into the link, or on to `fill` the page's. `drawFloating` draws content laid
  out once at rest.
- **Links and windows in it.** Its session `setKeepsTabLinks`: Fetch's helper hands over a tapped link that only asks for a new tab
  (`EngineEvent.LinkTapped`), and `LinkPeeks` loads it in place. A link that the page opens itself with `noopener` comes the same way, there and in a tab:
  `watchOpen` in the `linkpreviews` extension's `links.js` finds those. Any other window comes as `OpenInNewTab` with a session, and
  `openWindowOfPeek` makes tabs of the preview's page and the window at once (`LinkPeek.opened`). The screen then has the preview stay
  a moment longer (`PeekInSight`), for it to grow as when expanded. How the two are told apart is in ADR 0001.
- `peek` is a session that is no tab's, in the mode of the tab it is over, and closes with that tab. Dismissed
  (`LinkPeeks.dismiss`), it lasts until the window has left.
- **Parked** (`LinkPeeks.park`, `PeekEnd.Parked`), it is `parkedPeek` and no longer `peek`, so nothing that asks whether a preview is open has to
  know. `ParkedPeeks` has one for each browsing mode, shelves its session once the window has left (`EngineSession.setShelved`) and
  closes it at `MemoryPressure.Low`, keeping a snapshot. `unparkPeek` makes it the `peek` again, over the active tab.
- **A page that closes itself** (`isCloseRequested`) has its preview dismissed, open or parked, only if `LinkPeek.mayCloseItself`: the engine reports it
  for any page with nothing before it. `LinkPeeks.take` hands over none whose page is done.
- **The keyboard** goes with a preview whose page has the focus as it ends, however that is (`PeekActions.onFocusLeft`), unless it is `Kept`.
- `PeekDock` (`ui/peek`) is what the window and the pill know of each other: where the pill is, for `FloatingWindow.leave(into)` and the way
  back, and how much of the pill shows meanwhile (`handedOver`). The pill is `ParkedPill` ([bar.md](bar.md)).
- `PeekDrag` has the window follow a finger and says what letting go does: `DragAway.Sideways` closes and `UpOrDown` parks. `PeekPull` hands the engine's
  pulls on to one, for which the preview's `EngineSurface` alone `pullsUp`.
- Every way out of a preview into a tab goes through `promotePeek(place)`.
- `promotePeek` keeps it where `PeekPlace` says, its session handed over so that nothing reloads: as a new tab, in the place of the page it is
  over, as a split pane or in the floating window. Expand does the one `PreviewExpansion` says, and held the other.
- A picture of the page grows to the page's size, or its pane's, over the last page (`PageStack.isCovered`) until the tab has drawn it. For a
  new split pane the window only makes way.
- **The status bar** is taken in by that picture (`boundsAround`), in the page's color, read as the window sets off. `PeekHandover.onBehindStatusBar`
  has the icons suit it once it is behind them. The tab is given the color as its page comes in (`KeptPageColors` in `BrowserScreen`), and
  `PageStack.broughtIn` has `FetchStatusBarEdge` start anew with it rather than fade to it under the window. A pane and reduced motion have none of this.
- **Into the floating window** (`PeekPlace.Floating`) the picture goes where the page will be in it (`PeekHandover.window`, by `EdgeWindowPlan.restAt`, as the window is not
  there yet). Until it is there the window waits as `carried` ([floating-tabs.md](floating-tabs.md)). The window stands below the status bar, so that has no part in this.
- `ParkedPeekMenu` (`ui/peek`) is what holding the pill opens. `parkedPeekItems` are its rows and the pill's actions for assistive technology: a new row is
  a callback in `ParkedPeekActions` and a line there. The screen keeps whose menu is open, not that one is. They go through `promoteParkedPeek`.
- `PeekBar` turns the site into the bar meanwhile: it draws `BarAnchor`'s `face` and `addressFace` on glass of its own. The bar is in place from the
  start, but `carried`, drawn nowhere else, until the two meet, and the tab strip waits while they are `crossing`. Only then is a new tab counted or given its chip
  (`newcomer` in `BrowserScreen`).
- What replacing a page does to its tab is in [tabs.md](tabs.md).
- `followLink` opens a tapped link past the preview.

## Where a page's link loads

- `BrowserController` loads a page's link as one from that page. `TabModel.link` is its `LinkSource`, which says whether the tab
  it was in still shows its page (`EngineSessionState.hasPage`). It is null for an address of the user's own.
- A link that asks for a new tab comes with a session of the engine's (`EngineEvent.OpenInNewTab.session`), which the controller makes
  a tab's or closes. See [tabs.md](tabs.md) for windows that close themselves, and [engine.md](engine.md) for how they open.

## Links to apps

`AndroidExternalApps` (`:core:engine`) finds the app for a followed link. `AppLinkDialog` (`ui/browser/ExternalAppLinks.kt`) asks before one leaves a private
tab.

- Android shows Fetch only the apps that `:core:engine`'s manifest asks for in `<queries>`. Its `host="*"` is what brings in those that claim just their own domains.
- `SignIn` (`gecko/SignIn.kt`) keeps a sign-in at another site in Fetch, whoever owns the addresses. It knows one by the parameters that OAuth, OpenID and SAML
  requests carry, so a site with a way of its own is not recognized. It ends when the user goes on from a site it was for, types an address or follows a
  link from a page it did not lead through. It is not saved with the tab, so Android ending Fetch in the middle of one forgets it.
- `AppLinkTest` covers this end to end, with the apps of `:linkapps`.
