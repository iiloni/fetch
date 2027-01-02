# Tabs, the switcher and the new tab page: where the code is

[The index](README.md) says how paths are shortened.

Behavior: `docs/spec.md`, "Reopening a closed tab", "Tab switcher", "Pinned tabs" and "New tab page". Decisions: ADR 0001 (suspending, windows that close themselves),
0002 (the switcher's motion), 0007 (tab groups) and 0009 (pinned tabs).

## The controller

`BrowserController` (`browser/`, held by `AppContainer`) owns the tabs. `BrowserTabsState` has ordered regular and private sets, each with its active tab, its groups
at most one `SplitPair` and one `FloatingTab` ([floating-tabs.md](floating-tabs.md)), and the mode showing. The controller:

- opens, selects (including the adjacent tab), closes and switches between tabs, and opens each tab's `EngineSession` lazily:
  restored tabs only when shown;
- shows the new tab page that is open already when a new tab is asked for (`openNewTabPage`, over the pure `newTabToReuse` in `NewTabReuse.kt`):
  an unused one, on screen or outside groups and split view. `openTab` always adds a tab;
- shows the new tab page in the active tab (`goHome`, over `EngineSession.loadBlank`): a blank page in the session's own history, so the tab is not an
  unused one and is saved, suspended and reopened with the page before it;
- routes Back from a tab's first page to the page a preview replaced, its opener or the app that sent it;
- tells the screen of a link another app sent (`appArrivals`). `BrowserScreen` closes whatever is over the page, the switcher at once by
  composing another (`switcherVisit`);
- records regular visits in `HistoryRepository`.

What it does with sites' choices is in [sites.md](sites.md), and with links in [links.md](links.md).

**Windows that close themselves.** `EngineSessionState.isCloseRequested` is a page's `window.close()`. The controller heeds it only from a window the engine opened for a page
(`LiveTab.isPagesWindow`), until the user types an address in it, and goes back to its opener. An opener is not suspended while its
window is kept open.

**Tabs that only led to a file.** `requestTabsDownload` hands a tab's `EngineEvent.DownloadRequested` on, and hears once the download has started or will not
(`onSettled`). `closeEmptied` then closes the tab if it is still at that address and `LiveTab.isEmpty`: it never drew a page, was not restored to one and has none before or after it.
The last private tab leaves a new one with a session open, so that neither Gecko's private context nor the download ends (`PrivateSessions` in [engine.md](engine.md)). The file of an empty tab out of sight waits as `LiveTab.heldDownload`
until the tab is shown.

**Windows that are used again.** `EngineEvent.WindowCalled` is a request for a window to be shown, from its opener or from itself. The controller passes it on (`windowCalls`)
only from a window of the active tab's page. `WindowCalls` tells who asked, by the address the window was just sent to or by the last `EngineEvent.PageTapped` and the sites of both.
`BrowserScreen` answers with `showCalledWindow` while nothing is over the page, and otherwise drops it.

**A page replaced by a preview.** The tab changes sessions, since a session's history cannot take in another's while its page is live. The last one
stays open, `setShelved`, as `LiveTab.before`, at most one to a tab, for `backFromFirstPage` to return to (`TabModel.hasPageBefore`). Only its state is kept once it has media, records
or memory is short, unless it is a page's window or may have one (`mayBeInTouch`) and does not record. `EngineSession.setHistoryBefore` has the tab's saved state hold both histories as one (`joinHistories`), so a tab
that was suspended or restored goes back in its own history.

## Groups

`TabModel.groupId` names a tab's `TabGroup`. The pure transitions in `TabGroups.kt` keep a group's tabs side by side and no group empty. Regular groups are saved with
the tabs; private ones are in memory only.

## Pinned tabs

`TabModel.isPinned`, changed by `pinTabs` and `unpinTabs` over the pure transitions in `PinnedTabs.kt`, which keep them first in their set and out of groups. Those of
`TabGroups.kt` keep to the same, as do `tidied` for tabs from disk and `positionAfterChildrenOf` for a link's tab. `closedByCloseAll` says which tabs Close all closes.

## Saving and pictures

- Regular tabs (order, active tab, engine state) go to `SavedTabRepository` and are restored at launch.
- `TabThumbnailStore` keeps tab pictures: cache files for regular tabs, memory only for private ones. Those used last are also decoded, in at
  most 32 MB, so that a card composed anew has its picture at once (`cached`).
- A picture is taken once a page has loaded, on leaving its tab and, in `onLeaving`, as the app is paused, while the page still has a
  surface.

## Reopening

- A regular tab closed with `closeTab` is kept at hand (`reopenable`), out of the tabs and never saved, at most 25 and in memory alone. `reopenTab` puts it
  back in its place, group, openers and split view (the pure `reopening` in `ClosedTabs.kt`).
- `reopenTabIn` puts it in a `ReopenPlace` instead, `Beside` the stage or `Floating` over it, in one change of the state (`reopeningBeside`, `reopeningInWindow`), so that it never
  fills the screen on the way. `canReopenIn` says whether it can.
- While it is the `reopenOffer`, its session stays open but `setShelved`. Only its state is kept from `endReopenOffer`, as the pill's time is up or the
  app leaves the screen, or once it has media, records or memory is short. For the switcher's tabs (`closeTabs`) that is at once.
- Tabs closed by Back, private ones and unused ones are gone at once.
- `forgetClosedTabs` drops them all. Clearing browsing data calls it.

## Suspending under memory pressure

- `FetchApplication.onTrimMemory` goes through `AppContainer`, which never starts anything for it, to `BrowserController.onTrimMemory`. `MemoryPressure.of` has the thresholds:
  hidden, all background tabs are suspended but the three shown last; in the background or low on memory, all of them.
- Suspending takes an `EngineSession.snapshot`, closes the session and reopens it from that state when the tab is next shown. Regular tabs' state is
  also saved to Room, private tabs' stays in memory.
- Skipped, and checked again after the snapshot: the tabs on screen, a floating one in its window too, and tabs loading, with media (paused too), capturing or waiting on
  a prompt or permission. One private session always stays open, since Gecko drops private cookies with the last.

## The tab switcher

In `ui/tabs`:

- `TabSwitcher` is a bottom-anchored grid of cards in two to four columns (`switcherColumns`), with pictures from `TabThumbnailStore` or a stand-in, over a dock of
  detached controls: the Tabs / Private toggle and Done on thick glass, with New tab between them.
- `SwitcherTopBar` has Select at the top left and Close all at the top right. Both lie flat until cards come under them (`SwitcherCover`). Every icon button names itself while held
  (`ui/HoldTooltip.kt`, shared with split view's handle).
- `TabGrid` is laid out by the pure `switcherPlan` rather than a Compose grid, from the bottom left upward in `inGridOrder`: pinned tabs, then the others from the newest.
  Places are measured from the grid's bottom, and the list scrolls from there (`reverseScrolling`), so what changes above a card never moves it. `SwitcherPlan.places` are from the top row down, as TalkBack
  reads them and scrolls. A tapped group header stays in place as the list scrolls along (`GridChanges.toScroll`). A group (`switcherEntries`; a collapsed one keeps its tabs on screen) is one tinted
  `TabGroupCard`, always the grid's whole width.
- `TabSelection` (an `ItemSelection`, `ui/`, shared with the library sheets) is hoisted in `BrowserScreen`. Holding a card or header, or Select, starts it, and a drag on from the hold extends it. The dock's glass widens into its bar
  (`DockMorph`, holding `BulkBar`: Select all, Group, Pin or Unpin, Bookmark, Split for exactly two, Close). `inOrder` has the tabs as they were chosen.
- `TabGroupDialogs.kt` has the group's name and color, the group picker and the confirmation before several private tabs close. `ClosePinnedTabsDialog` asks
  before a selection with pinned tabs does.
- **Pinned tabs** are first among the tabs and in the grid, where the last of the others follows them, so one unpinned there goes to the end of the others (`unpinTabs` with `asLast`). A selection dragged over the grid follows the order in which it fills up.
- **Undo** lasts a few seconds for closed regular tabs, which stay open but hidden until it is over. A card goes as the button is
  tapped or the swipe let go. The undo bar and the room the cards make for it move on one progress (`UndoRoom`), which stops while the
  switcher leaves. A long list makes room only at its bottom, and with reduced motion the bar fades in place.

## The way in and out of the switcher

- `TabSwitcherHost` adds the hero transition (`TabSwitcherTransition`): the tab's picture is carried with its card between the page and the grid, on `FetchMotion.zoom`'s
  eased curve, while the grid zooms. The switcher grows from the pill instead when nothing shows of that card (`canFly`). Part of it will do, as a phone on its side shows no whole one.
- Each page in flight is a `FlownPage`, drawn by a `SwitcherHero`. In split view there are two (`heroes`), from where `panes` has them at rest, and
  the grid goes as under a finger rather than zooming. One of the two cards in sight is enough:
  the grid's plan says where the other lies (`PlannedCards`), and its page goes that way as far as the screen's edge (`atTheEdgeAtMost`).
  `HandleStandIn` is the divider's handle between them.
- The page's surface stays mounted under it.
- The bar's pill, lent through `BarAnchor`, morphs into the dock's toggle and back. Its face blurs away as the toggle's segments come into
  focus, and the dock's other controls grow in once the glass has passed them.
- `StripStandIn` is the Expanded tab strip, lent with the pill, sliding off the bottom edge and back.
- `NavigationStandIn` is Back and Forward, flying past their screen edge however the switcher comes or goes. `NavigationPill` stays up to date behind it, so what
  comes back is the pill of the page it lands on. With reduced motion it only fades.

## The page under the finger

`SwipeUp.DragToTabs`, the default, takes the page into the switcher from the bar. `PullToTabs` (`ui/browser`) is its `SwipeUpFollower`, over `SwitcherPull`:

- How far in the switcher is comes from the finger's way, and the page is drawn off the zoom's path to stay under the finger (`offsetOf`).
- `TabSwitcherHost` lets it lead once the page's card is laid out (both pages', in split view), the others following two a frame (`rememberArrivals`), and takes over from the finger's place and
  speed on letting go.
- The other cards have a short way of their own meanwhile, `OtherCards`, by how far in the switcher is alone. They keep to it until the
  flight ends, whichever way that is (`byFinger`). A flight without a finger zooms the grid with the hero.
- In split view the page the finger is over leads, and the other stays on its side of it (`HeldPage.leader`, `Rect.beside`).
- The hero is the live page, recorded by `PageStage` (`recordedFor`, by tab), with `HeldStatusBar` for what it leaves.
- It ends at once with a fold, another page or the app being left.
- **The upper half of a phone** is a `DropTarget`: `SwitcherPull.target`, by the finger's share of `splitHeight`, which `BrowserScreen` sets only where
  there is one. A finger as fast as a flick only passes (`passedAt`) until it slows down or `rest`s. `aim` is how far the page has drawn in for it.
- **The middle of its top** is another, `DropTarget.Float`, where `BrowserScreen` sets `floatWidth`. `floatAim` is how far it has the page rather than the half. With *Show the last tab*
  (`floatsOverLast`) the cards don't sink for it, as `onTakeLast` floats the page as it lands, over the tab that comes up from its card.
- **The sides of a large screen or a phone on its side** are four more (`DropTarget.side`), where `BrowserScreen` sets `SwitcherPull.sides`. They use the strip's `floatApproach` and `FloatTarget`. The `TabPicker` then
  has the `side`, and the grid and the dock the rest of the width (`PageRoom`). The page is laid out anew for its place there, so its hero is frozen (`SwitcherPull.freeze`) and
  gives way to the page itself once it lies on it (`TabSwitcherTransition.uncover`).
- `DropTarget.kt` draws them: `DropZones` under the page and `DropName` over it. Let go there, the pull is `Landing`, `onLand` begins the
  `TabPicker`, and the hero flies on into the half with what each of its edges had left to go (`FlownPage.land`; [split-view.md](split-view.md)).

## The new tab page

- `NewTabPage` (`ui/browser`) has the stacked wordmark (the app icon in use, `AppIcon.brand`, over the tinted `fetch_lettering` outline) and the pinned shortcuts from
  `ShortcutRepository`. A private tab shows only its explanation.
- `ShortcutGlyph` draws the site's icon, found under any of `shortcutIconOrigins`, or the label's letter.
- `ShortcutDrag` lifts a held shortcut. Let go in place, the editor opens. Dragged, the others make room and the page scrolls at its ends. The
  order is written once on letting go, and shown until the repository has it. Back, a second finger, a fold or the
  shortcut being unpinned meanwhile calls it off. "Move earlier" and "Move later" are the same moves as accessibility
  actions.

## Pages on the home screen

- `HomeScreenShortcuts` (`homescreen/`) asks the launcher for a page's icon, which `homeScreenIcon` draws as an adaptive icon's one layer.
  `rememberAddToHomeScreen` (`ui/browser`) is the action's hook, null where the launcher takes none.
- The icon's intent goes to the manifest's `.PageShortcut`, an alias of `MainActivity` that is not exported. Android starts it as Fetch,
  so that name in the intent is what tells an icon from a link that any app can send. Never rename it.
- A shortcut belongs to `MainActivity`, not to the launcher entry (`*Icon`) that Android would pick: the launcher deletes the icons of an
  entry that a change of app icon turns off.
- `BrowserController.showPage` shows the tab that has the page (`tabShowing`), or opens one with `openFromApp`. Before the saved tabs are
  back it only notes the address (`awaitedPage`), for `restore` to show.
- `HomeScreenTest` covers this end to end, with the launcher and a change of app icon.

## A new tab's page coming in

`NewTabEntrance` (`ui/tabs`) shows the real page, cut to a rounded surface that grows on `FetchMotion.zoom` with the wordmark and shortcuts riding in it.

- It grows out of the bar's pill (from the held tab count, the strip's New tab or the menu), or out of the switcher's New tab
  button, over the grid as it was left, whose cards fall back and fade.
- The last tab's live page is kept under it until it is covered, when both are of the same mode and the page can be
  blurred (not in a `SurfaceView`).
- Opened from the bar over a new tab page of the same mode, the page stays put.
- The switcher, drawn above it, lets it through in the same shape (`underNewTab`).
- A tab that was open before comes in the same way, without the engine's blank surface (`PageStage`'s `newTabArriving`).
- The engine's warm-up waits for it. With reduced motion it only fades in.
