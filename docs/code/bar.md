# The bar: where the code is

The bar, the tab strip on it and what floats around it, in `ui/bar` and `ui/browser`. [The index](README.md) says how paths are
shortened.

Behavior: `docs/spec.md`, "The bar" and "Responsive tiers". Decisions: ADR 0002 (glass, motion, the menu) and 0003 (tiers, two rows,
the user's buttons).

## States and forms

- `BrowserBar` draws one morphing pill. `barMode` picks its `BarMode`: Browsing, Collapsed, Editing or Find in page.
- `BrowserSettings.barForm` picks the `BarForm` for the tier, the window and the user's layout. The engine, `NavigationPill`, the banner and the new
  tab page go by `barHeight(form)`.

  | Form | Drawn as |
  | --- | --- |
  | Phone | The Compact pill |
  | Phone, `CompactBarStyle.TwoRows` | `PillContent.PhoneCard`: the address over a row of buttons (`BarButtons.below`, `LOWER_ROW_TAG`), except in a window too short for it (`isRoomForTwoRows`) |
  | Unfolded | A slim URL pill on `UrlPillSide` beside the `TabStrip` |
  | Unfolded, `ExpandedBarStyle.TwoRows` | `PillContent.Card`: the `TabStrip` laid bare (`onCard`) over a full-width address row |

- The address on either card is in a field of its own fill (`addressField`, in `glassField`), and the glass of both is a `BarCardShape`. The phone's
  field is all of the address's row (`ADDRESS_ROW_TAG`), buttons and all. The unfolded card's (`hasButtonsOutsideField`, `ADDRESS_FILL_TAG`) has only
  what stands between the buttons, a `fieldGap` from them that goes with the last one on its side. Either card is the
  pill again to edit, find and collapse.
- A tier change morphs the pill on the bar spring. The strip steps aside while editing (the address field opens in the
  middle of the row), finding or collapsed.
- The tab count stands on a rounded square (`FetchShapes.pillBadge`), filled in private mode. The mini-pill's press is clipped to
  its shape.
- `PageChrome` has what the bar says of the page: `EngineSessionState.address` as its label, with no icon (`PageGlyph`) while that is still loading, and the page's own
  name for everything else.
- Editing and Find in page go in a `FieldWithKeyboard` (`ui/FieldKeyboard.kt`), which gives the field the focus and the keyboard. A tap in the
  field while no keyboard shows first takes back the last request, as Android can drop one and still count it as made.
- `BarAnchor` tells everything else where the bar's parts are: the pill, `menuButton`, `moreButton`, and the `buttons` showing. While it is `carried`,
  a preview that is being kept draws the bar ([links.md](links.md)).

## Buttons and actions

- `BarAction` names each button. `pageActions` (`ui/browser/PageActions.kt`) makes one `BrowserAction` (`ui/actions`) for each, and both the bar and the menu
  draw from it.
- The user's buttons are `pinned`, a `BarButtons` for each `BarForm`: as many as `buttonsThatFit` and, below the address, `lowerButtonsThatFit`.
- `NavigationPill` leaves out the buttons that `BarAnchor.buttons` has.
- Holding one of the user's own buttons does its `ButtonHold`, one of the button's `holds` with the default first (`BarGestures.buttonHold`).
  `holdButtons` has that as a `GestureAction` for each button on the bar: null with nothing to act on, and absent when Off. `ButtonHold.NewTab` is in the mode showing for Home, and regular for New private tab.
  `Modifier.holdToName` (`ui/HoldTooltip.kt`) does it, says what it did (`GestureAction.done`) or only names the button.

## The tab strip

- `TabStrip` holds chips with the site's icon or, without one, its host's monogram. The active one is in the accent or private
  accent, on one backing that slides between tabs on the bar spring, lifted with a shadow while it moves.
- `StripLayout` shares the width: chips go down to a minimum and then the strip scrolls, keeping the active tab in view.
  Group labels are of their own width, and so are pinned tabs shown as icons (`TabStripItem.asIcon`, `iconChipWidth`).
- `StripMove` (`StripMotion.kt`) is the one spring on which chips make room for one another. The active backing and the groups' tints
  follow it too. A tab that is pinned or unpinned closes up where it stood and grows where it goes (`movedTabs`).
- A floating tab's chip has a badge (`isFloating`), and brings its window out. While the window has the focus the stage's chip stays in sight in a folded group (`isOnStage`).
- A chip is one surface. Its circular close control is laid over its end while chips are wide enough, and always on the
  active one. In split view both chips have an "Exit split view" control in its place. Every chip has a "Close" accessibility
  action.
- New tab is a bare plus over the strip's end, and chips slip under it through a feathered blur.
- Tab groups: `stripEntries` puts a group's label before its chips, on one tint drawn as one shape under the active backing
  (`GroupTints`). A tap folds the group; holding the label opens its name and color.
- A swipe up anywhere on the strip opens the switcher and is claimed before its list can scroll. A sideways drag
  scrolls it. Lifting a chip out is in [split-view.md](split-view.md).
- `StripTabMenu` is the menu of a chip that was held and let go in place, to pin its tab or close it. `TabDrag` opens it.

## Gestures

- `PillGestures` only tells the way a drag went (`PillSwipe`). What each gesture does is the user's choice, `BarGestures` in `:core:data`.
- `barGestureActions` (`ui/browser/BarGestureChoices.kt`) turns the choices into a `GestureAction` each (`BarGestureActions`). Its label is what assistive technology is
  offered, and it is null where a gesture is off.
- A drag the pill has no use for is `Ignored`, but no tap. One on the strip is `Left` to it.
- **Swipe up** goes to a `SwipeUpFollower` instead while the choice is `SwipeUp.DragToTabs` and there is a page to follow it
  (see [tabs.md](tabs.md)). One that rests past where it commits (`DragRest`) is `UpHold`, before the finger lifts. A bar whose
  swipe up is `DragToTabs` has no hold. As that is the default, `Preferences.swipeUp` (`SettingsRepository`) reads a hold stored without a swipe up,
  from before it was, as `TabSwitcher`.
- **Unfolded choices**: `BarGestures.swipeUp(unfolded)` and `swipeUpHold(unfolded)` have a foldable's own. `SwipeUp.ToggleRows` switches the `CompactBarStyle` or
  `ExpandedBarStyle` of the bar it is used on (`SettingsWriter`, shared with Settings).
- **Swipe down** is `SwipeDown`, the same on every form. `CollapseBar` is `BarCollapse.collapse`, null without a page and on a
  collapsed bar.
- **Swipe sideways**, in Compact and on the Expanded mini-pill, has a `PillSwipeFollower` move the pages with the finger ([pages.md](pages.md)), with rubber-band ends. The pill
  stays put while the tabs' addresses slide through it (`AddressSlide`, off the pages' own strip). It has "Next tab" and
  "Previous tab" accessibility actions, and the Expanded pill has "Show all tabs". To and from a split view the pages stay put and
  `AddressTurn` moves the addresses alone (`PageNeighbor.opensSplit`).
- **Swipe through the history** has `HistorySwipes` lean the page through system Back's `BackPreview`, with an arrow, `HistorySwipeCue`, from the edge
  it leaves.
- **Holds and double taps**: the tab count opens a new tab in the mode showing by default. The address, held or
  double-tapped, does a `BarShortcut`, the menu button a `MenuHold` and the mini-pill a `MiniPillHold`: those and Toggle two rows, or Edit address. The bar stays collapsed
  after all of the mini-pill's but Edit address, New tab and what loads the page anew.

## While something is going on

Selected text, a download's notice and the media controls are no `BarMode` but an `AddressStandIn`: `Selection`, `Download` or `Media`.

- `addressStandIn` picks one, and `StandIns.kt` draws it in the address's place. `BarActivities` are the small media and download buttons before
  the address.
- `BarForm.roomFor` says which of the user's own buttons step aside (`BarAnchor.yielding`). They are in the menu as ever, and Back and Forward on
  `NavigationPill`.
- A collapsed or hidden bar comes back for one as `PillContent.Alone`.
- `ui/browser` feeds them:
  - `MediaControls`, from the media that the notification has.
  - `DownloadControls.kt`, whose `DownloadProgress` is read only while drawing the ring.
  - `TextSelection.kt`, with other apps' `ACTION_PROCESS_TEXT` in an `OverflowMenu` over `BarAnchor.moreButton`.
- `showsPrivate` decides whether a private tab's media or file is named.

## Addresses and suggestions

- Typed input goes through the engine's `AddressResolver` with the search engine setting.
- `AddressSuggestions` is a thick-glass `FetchPopover` over the editing pill, placed by `BarAnchor` and drawn under the bar, best match at the bottom.
- `localSuggestions` looks in shortcuts, bookmarks and, except in private tabs, history. `rankSuggestions` (`SuggestionRanking`) ranks and deduplicates.
- Nothing shows until the text differs from what editing began with. Another tab showing ends editing.

## Find in page

The query field, the `3/12` count, previous, next and close. A tab switch, a new page or address, Back or close ends it and clears
the highlights. The engine's side is `PageFinder`.

## Scroll collapse

- `BarCollapse` follows `ScrollCollapse` on every frame. Its only snapshot state is whether the bar is collapsed.
- `ScrollCollapsePolicy.of` turns Expand only on tap into a policy whose upward scrolls never expand the bar, except under `Hide`.
- `ScrollCollapse.byHand` tells a bar swiped away from one collapsed by scrolling: a page put at its place late (`placedAt`) leaves it be.
- `BarCollapse.keep` holds the Expanded mini-pill small through a sideways swipe: new pages and their requests for the bar don't bring it back until
  `BrowserScreen` calls `settled`, once the page has loaded. Compact expands instead.
- `Modifier.recallsBar` (`ui/browser/BarRecall.kt`), on the page while the bar is hidden, brings it back by a drag down at the page's
  top, where no scroll may ever be reported.
- The bar expands without a haptic. `movedTo` leaves it as it is when the focus moves between split view's panes.

## Back, Forward and Reopen tab

- `NavigationPill`, from `NavigationChrome`, floats in either tier while the pill browses a loaded page: above the Compact pill's start, lifted
  with it by a swipe up, or at the Expanded screen edge away from the URL pill. It flies in from and out past that side.
  A floating tab's window at a side has it at the other one (`NavigationChrome.clearOf`).
- Holding either, or the same button on the bar with `ButtonHold.TabHistory`, opens `HistoryMenu` (`ui/browser`): a `PeekMenuFrame` over `BarAnchor.floatingNavigation`, or
  `navigationOnBar`, which `GestureAction.onPlace` keeps. `EngineSession.historyPages` has the pages and `goToHistoryPage` goes to one. `BrowserController.pageBeforeFirst` is the last row,
  which takes the step of `backFromFirstPage`. `HistoryMenuState.keepFor` closes it for another page, tab or layer of the chrome.
- Back takes system Back's steps in the tab. The ad blocker banner moves up above the pill, and the toolbar height the
  engine is told counts it. It steps aside with the bar's pill and for the menu, sheets and switcher.
- `ReopenPill`, from `ReopenChrome`, stands beside it for a few seconds with the tab the user closed last, or in its place where there is
  none. `rememberReopenableTab` (`ui/browser`) keeps its time: longer by Android's own setting or with a screen reader,
  and standing still while the pill is held.
- `ReopenChrome.hold` opens `ReopenMenu` (`ui/browser`), a `PeekMenu` over `BarAnchor.reopenBounds` like the parked preview's. Its `reopenItems` are also the pill's
  `moreActions`, and go by `BrowserController.canReopenIn`.

## The parked preview

- `ParkedPill`, from `ParkedChrome`, is across from `NavigationPill`, or beside it with `clearOf`, and `ReopenPill` leaves it room. `ParkedPlace` says whether
  it is the icon alone. `BrowserBar` places it over the full bar, or beside the mini-pill (`ParkedPlace.beside`), on the inner side of one that is at a side. That leaves it room
  (`miniPillMaxWidth`), and it goes there in one curve (`FetchMotion.land`) that stays clear of the shrinking bar, and is held above its round end if that is ever late.
- It is composed for as long as there is a parked preview, shown or not, so that `PeekDock.bounds` always says where the window has to go.
- `ParkedChrome.hold` and `moreActions` are for what else it may do one day.
- The toolbar height the engine is told leaves it out: the page under it would be laid out anew each time a preview is parked.
- The preview itself is in [links.md](links.md).

## The pill of a window at the top

- `WindowPill`, from `WindowChrome`, is at the end of the row, outside `ParkedPill`, which is then the icon alone. `BrowserScreen` makes the chrome (`windowAtTop`) for a floating tab or the dev
  console, whichever was used last, and `toggleParked` is its tap.
- `Modifier.overTheBar` in `BrowserBar` places both pills, over the full bar and beside the mini-pill, and on the way between. Each is given how far it is from the end of the row and from the
  mini-pill. Another pill on this strip needs those two, and its share in `miniPillMaxWidth` and `reopenRoom`.
- From left to right the pills keep their order as the bar collapses, whichever side it goes to, so that they never cross.
- As with the parked preview's, the toolbar height the engine is told leaves it out.

## The button to the page's top

- It shows with the full bar, or beside a small one where that would have come back (`BarCollapse.isScrolledBack`), while `rememberIsFarDown` (`ui/browser/ToTop.kt`), which follows every scroll report but only changes state
  at a screen's height, says so.
- `ToTopPill`, from `ToTopChrome`, is placed by `BrowserBar` over the full bar. The other pills move `toTopRoom` inwards for
  it, and it only shows as they have left its place. Without room for all (`toTopFits`), or on Back and Forward's side, it takes the row above. `ToTopChrome.side` and `paneFoot` are for split view.
- Beside the mini-pill it is the outermost (`goesBesideMini`), placed by `Modifier.overTheBar` like the others, with its share in `miniPillMaxWidth`.
- The ad blocker banner goes above it (`BarAnchor.toTopRow`). The toolbar height the engine is told leaves it out.
- `EngineSession.scrollToTop` does the scrolling. `SelfScrollRepair` leaves the page alone until it is there.

## The offer of a translation

- `TranslationOfferPill`, from `TranslationOfferChrome`, has its place in the row between a window's pill and `ParkedPill`, and beside the mini-pill, both by `Modifier.overTheBar`.
- It takes what the others leave (`offerSpace` in `BrowserBar`): its name, the icon alone, or nothing (`BarAnchor.showsOffer`), which also stops its time. Another pill on this strip has to count there.
- `ParkedPill` and `ReopenPill` leave it `offerRoom`, and the mini-pill `takenByOffer`. The toolbar height the engine is told leaves it out.
- `PillSweep` is the swipe that sends it or a parked preview away.
- With `isSmall` it is the icon alone. With `isTranslated` it is too, in the accent: the page is translated, and the pill is the way back.
- Its hold opens a `PeekMenu` over `BarAnchor.offerBounds`. The rest is in [translate.md](translate.md).

## The menu

- `OverflowMenu` opens just above the bar's pill with its end over the menu button, which `BarAnchor` follows in either tier and on
  either side. As a `FetchPopover` it grows out of that button and shrinks back into it, keeping its rows but taking no more taps on its way out.
- All that is tapped in it shows `glassPress` (`ui/GlassGroup.kt`), which the menu provides as `LocalIndication`.
- `menuActions` are the captioned icons at the top. `menuGroups` (`PageActions.kt`) are the `MenuGroup`s that `MenuLayout.Grid` lays out:
  - `MenuBlock.Switches`, in one `glassGroup`: Desktop site and Dark page, with their `BrowserAction.state` only where there is more to say than that they are off.
  - `MenuBlock.Icons`: Split view, Floating window, Translate page, Site settings and Settings, with the `tools` before the last: `devConsoleMenuItem` while the dev console is on.
    `MenuIconRow` gives each a full touch target first and then what its name needs (`shareWidth`). Six, or little room, take each `tightLabel`.
  - `MenuBlock.Tiles`, in a `hue` each: Bookmarks, History and Downloads.
- The captioned icons share their row evenly. A word wider than its button reaches past it, over the room its neighbors leave (`MenuCaption`).
- At its `foot` are Home and the tab actions (`menuTabActions`), icons alone that name themselves in the screen's `HoldTooltip` while held.
- The rows of icons never scroll. With large text, what is between them is a list (`roomFor`). On a phone on its side, switches
  and settings share a row (`isFlat`), or with six icons switches and tiles.
- The Downloads tile appears once `BrowserScreen` is given `downloads`, and Settings once its `onOpenSettings` hook is passed. `MainActivity` does both.
- `MenuLayout.List` is the plain list for the selected text's menu.
