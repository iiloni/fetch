# Floating tabs: where the code is

A tab's page in a window over the others, in `ui/floating`. [The index](README.md) says how paths are shortened.

Behavior: `docs/spec.md`, "Floating tabs". Decision: ADR 0008. The frame it shares with the dev console is in [devconsole.md](devconsole.md).

## State

- `browser/FloatingTabs.kt` has `FloatingTab` (the tab, its side, `isParked`, `hasFocus`) and every pure transition. `BrowserTabsState` has at most one for each set
  (`normalFloating`, `privateFloating`). `floating` is that of the set showing, null without room for it (`hasRoomToFloat`).
- `stageTabId` is what is under the window, `activeTabId` the page touched last. Arrange pages by the first and act on a page by the second.
- `BrowserController` has `floatTab`, `floatOver` (over a tab that was chosen, which has the focus), `dropInWindow` (at the very side it was let go), `parkFloating`, `showFloating`, `flipFloating`, `fillWithFloating`, `unfloat` and `onRoomToFloat`. `openInSplit` takes the tab out of its window. `session`
  is that of `activeTabId`, `stageSession` and `floatingSession` those of the two places.
- **To bring up any tab, go through `selectTab`**, or `BrowserTabsState.showing` in a transition: it is what keeps the floating tab off the stage and brings its window out instead.
- What walks the tabs asks `stageTabsOf` or `adjacentTab`, which leave the floating one out.

## The window

It is drawn in two parts that meet at every frame, both by one `EdgeWindowState`:

- `FloatingTabWindow` (`rememberFloatingTabWindow`) holds that state, its plan and the size of the row. `floatingEdge` and `floatingSizing` say where it stands and how large it can be, and
  `hasRoomToFloat` whether it can at all.
- `sideToOpenAt` is the side of a window that is opened without naming one: `BrowserSettings.floatingSide`, or away from the pill while that is null. An effect of `BrowserScreen` stores the side of
  every window that stands at one, however it got there (`sideToRemember`). `sideToFloatAt` there is what callers ask.
- `Modifier.floatingPage` (`FloatingPage.kt`) lays out the page. It is a layer of `PageStage`, as the stage's are, so that a tab keeps its view between the screen, a pane and the window
  (`PageStack.float`, `takeFromStage` and `land`). It is laid out for where the window rests and only drawn on the way there. `FloatingShadow` lies under it.
- A window comes in from its edge, but a pane's page stays where it is as it becomes the window's (`EdgeWindowState.opensInPlace`): only the row fades in.
- A preview's page comes in under a picture of it. For as long as its tab is `carried` the window is aside, but its page is live and draws out of sight
  (`FloatingTabWindow.isCarried`), and then it `opensInPlace` ([links.md](links.md)).
- On its way from the window to the stage or a pane the layer is over the other one (`PageLayer.isLanding`), which still fills the screen at first.
- To the other side the window crosses the screen (`EdgeWindowState.crossing`, which page, shadow and glass all go by). A fold moves it at once.
- `FloatingTabHost` is the glass above `PageStage`: the row of controls, the ring and, parked, the handle. It has nothing where the page is, so touches go through.

`BrowserScreen` keeps one window for each set, by a `key` of the mode, and says when it is `aside`, when it `ducks` and when it is `maximized`:

- **aside**: out of sight for a moment, without a handle, its page live;
- **ducks**: as if parked, with its handle, for the keyboard of the page under it (`rememberDucksForKeyboard`, which waits for a keyboard that is only leaving);
- **maximized**: its page has the whole screen for its own video or picture-in-picture.

## Ways in

- `BrowserScreen` floats the page that is alone on a phone's screen through `chooseBehind`, whichever way it was asked for. That begins the `TabPicker` with `TabPickPlace.Behind`, or floats at once with
  *Show the last tab* (`FloatedPageChoice`). `leavesStage` says whether there is anything to choose.
- While choosing, nothing floats yet: the page is the stage's, drawn back to the window's place (`FloatingTabWindow.standAt`, `SplitView.stand`), and becomes the window's without moving
  (`opensInPlace`). The picker itself is in [split-view.md](split-view.md).
- The phone's drag is `DropTarget.Float` of `SwitcherPull` ([tabs.md](tabs.md)), and the strip's the `FloatZone` of `TabDrag` ([split-view.md](split-view.md)).
- A closed tab comes back in a window through `reopenTabIn` ([tabs.md](tabs.md)).

## Beside others

- `parkedHandles` (`FloatingRoom.kt`, pure) says where the handles of the floating tab, the dev console and a library window go at one edge, and when there is one too many.
- On the way to the top the row's glass is the `ParkShelf`'s ([devconsole.md](devconsole.md)), and the row only has its controls, which fade.
- `NavigationChrome.clearOf` has Back and Forward, and the parked preview's pill with them, on the side the window leaves free ([bar.md](bar.md)).
- At the top `WindowPill` over the bar parks the window and brings it down ([bar.md](bar.md)). It is one for this window and the dev console's.
- `ParkShelf` is drawn once for two at the top: a window's `beside` is the other one there.
- `isClearOf` hides split view's handle where the window lies over it.
- Whichever of the dev console and the floating tab comes out parks the other, in one effect of `BrowserScreen`.
- `Modifier.floatingBadge` marks the tab in the strip and the switcher.

## Changing it

- Another way to float a tab calls `floatTab` with the side (`sideToFloatAt`, unless it names one), which has it float over the tab shown last (`lastShown`). If it can be the page alone on a phone, it goes through `chooseBehind`.
- `FloatingTabsTest` has the state, `FloatingTabScreenTest` the window on the screen, `FloatPickerScreenTest` the choice of the tab behind it, `DragToFloatScreenTest` the drag out of the strip, `ParkedHandlesTest` the handles, `WindowPillScreenTest` the pill over the bar, `EdgeWindowTest` the frame, and the end-to-end `FloatingTabTest` and
  `KeyboardTest` what only the engine shows: that the page keeps its surface, and its room above the keyboard.
