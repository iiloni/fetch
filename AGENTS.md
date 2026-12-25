# Fetch — agent guide

Fetch is a standalone, open-source native Android browser for phones, foldables and
tablets: Kotlin, Jetpack Compose and raw GeckoView. It shares a design language with
[Catch](https://github.com/iiloni/catch), [Throw](https://github.com/iiloni/throw) and
[Bounce](https://github.com/iiloni/bounce), but no code, accounts or data.

Read `docs/spec.md` before building a feature: it says what v1 is and what is out of scope.
Read `docs/decisions/` before changing architecture. If a decision or the spec no longer
holds, update it in the same change rather than working around it.

## What exists

Multiple GeckoView tabs, regular and private, with the floating bar. Four Gradle modules
build, test and lint. `:app` has `FetchApplication`, the hand-wired `AppContainer` and
`MainActivity` (edge-to-edge, drawn in the Theme setting by `FetchAppTheme` (`ui/`:
`FetchTheme`, the window's background and the system bars' icons follow `ThemeMode` and the Pure black
setting live, from `AppContainer.theme`), opened from a splash in the palette's paper around the app icon in use
(`Theme.Fetch`, with `Theme.Fetch.Splash.Light` and `.Dark` handed to `setSplashScreenTheme`
for a Theme setting other than the device's, `.Black` and `.SystemBlack` for Pure black, and their `StableIcon` and `PreviewIcon` variants
for a chosen app icon that is not the application's, and held until the setting and the saved tabs are
read and the open page's picture is ready, at most 400 ms), which `SplashHandoff` (`ui/splash`)
hands over: its icon flies to the new tab page's wordmark and becomes it, or it fades over
anything else and with reduced motion),
`singleTask`, handling size, fold, density, color mode and keyboard changes itself, so folding, rotating and resizing in multi-window keep the page,
its surface and whatever the chrome shows, and opening `http(s)` `ACTION_VIEW` links from
other apps as new tabs) showing `BrowserScreen`: the active tab's page through
`EngineSurface`, under `PageCover` until its session has painted and its surface shows it (the tab's
last picture, if taken in the same layout, or Fetch's background, so the engine's blank colors never
show), and on a tab switch in either tier under the last tab's live page until then (`PageStage` over
`PageStack`: at most 300 ms, then the new page fades in over it on the quick spring, or replaces it
at once with reduced motion; tabs picked in quick succession never wait for each other's fades, and
the tab switcher, a change between regular and private, picture-in-picture and a `SurfaceView` cut
instead, under the cover, while a new tab's page brings itself in over the last one; the status bar
goes with the page in sight; a sideways swipe on the pill
slides the pages with the finger instead (`PageSwipes` over `PageSlide`: each page in a slot of one
strip, the page leaving live and the one coming in behind its `PageFace`, the tab's picture, a
stand-in or the new tab page, until it is in place and drawn, both drawn back a little into
round-cornered cards on the way, `Modifier.slidingPage`), except with reduced motion or a
`SurfaceView`), or, in the Expanded tier, two tabs side by side in split view (`ui/split`, ADR 0003:
`SplitView` has the panes' place, `PageStack.companion` the page beside the active one, both in the
layers and views they had; `Modifier.splitPane` lays a page out for its resting pane and draws it
anywhere else as a scaled, rounded picture that `paneBlur` blurs by how far off its width is, each on
a `PaneMotion`; touching the other pane (`focusesPane`) makes its tab the active one; `SplitDivider`
is the slim handle in the gap, which a tap grows into a pill of two icon buttons, swap and exit, each named by
a tooltip while held, and which, pushed
well past `MIN_PANE`, leaves the split with the other pane's tab still open; a tier change to Compact ends the split in one frame), opened by holding a
chip and dragging it out of the strip (`TabDrag`, over `Modifier.tabLifting` in `ui/bar`: the chip
rises into a card (`TabDragLayer`), the page leans away from the side it nears (`SplitLean`), and
`SplitDropZone` shows where it lands; let go there, the chip is back at once and the card, under the bar
from then on, folds down to its picture and fades over the drawn page; let go elsewhere, it is the chip again by the time
it is back: it draws the chip's own `ChipFace` and `ChipEndGlyph`, and goes to where `LiftedChip` says the chip is now), the
bar (`BrowserBar`: the Compact pill in Browsing, Collapsed, Editing and
Find in page states with the tab count on a rounded square (`FetchShapes.pillBadge`), filled in
private mode, and the mini-pill's press clipped to its shape, or the Expanded row
with a slim detached URL pill on `UrlPillSide` and the `TabStrip` (chips with the site's
icon or, without one, its host's monogram, the active one in the accent or private accent on one accent-washed backing that
slides between tabs on the bar spring, lifted with a shadow behind them while it moves, with
no press tint on the chips, that share the strip down to a
minimum width and then scroll (`StripLayout`, as group labels are of their own width), keeping the active tab in view, their titles
fading out where their room ends, and that make room for one another on one spring as tabs come, go and move to the end (`StripMove` in `StripMotion.kt`, which
the active backing and the groups' tints follow too), each one surface with a
circular close control laid over its end while chips are wide enough and always on the
active one, or in split view an "Exit split view" control in its place on both chips, a "Close" accessibility action on every chip, and New tab, a bare plus over the
strip's end that chips slip under through a feathered blur; a tab group's label stands before
its chips, on one tint of its color drawn as one shape under the active backing (`stripEntries`, `GroupTints`), folding them with a tap and opening its name and color when held; a swipe up anywhere
on it opens the switcher, while a sideways drag scrolls it); the
strip steps aside while editing (the address field opening in the middle of the row), finding or collapsed, and a tier change morphs the pill on
the bar spring; `barMode` picks the state; with `ExpandedBarStyle.TwoRows` the Expanded bar is one card,
`PillContent.Card`, the `TabStrip` laid bare (`onCard`) over a full-width address row, a field of its own fill (`glassField`), and with `CompactBarStyle.TwoRows` the phone's is
`PillContent.PhoneCard`, the address, in that same field, over a row of buttons (`BarButtons.below`, `LOWER_ROW_TAG`), the glass of both a `BarCardShape`, except in a window too short for it
(`isRoomForTwoRows`); either is that pill again to edit, find and
collapse, `BrowserSettings.barForm` picking the `BarForm` and `barHeight(form)` being what the engine, `NavigationPill`, banner and new tab page go by), its buttons, the tab count and the menu among them,
(`pinned`, a `BarButtons` per `BarForm`, as many as `buttonsThatFit` and, below the address, `lowerButtonsThatFit`; `BarAnchor.buttons` are those showing, which
`NavigationPill` leaves out, while the menu has every action but those two wherever its button is; bar and menu both draw from `pageActions` (`ui/browser/PageActions.kt`), one `BrowserAction`
(`ui/actions`) for each `BarAction`; the menu opens over `BarAnchor.menuButton`), what goes on beside the page
(spec: While something is going on; no `BarMode` but an `AddressStandIn`, one of `Selection`, `Download` and `Media`, picked by `addressStandIn`,
drawn by `StandIns.kt` in the address's place, while `BarActivities` are the small media and download buttons before the address; `BarForm.roomFor` says which of the
user's own buttons step aside, `BarAnchor.yielding`, which are in the menu as ever, and on `NavigationPill` for Back and Forward; a collapsed or hidden bar comes back for one as `PillContent.Alone`;
`ui/browser` feeds them: `MediaControls` from the media the notification has, `DownloadControls.kt`, whose `DownloadProgress` is read only while drawing the ring, and
`TextSelection.kt`, with other apps' `ACTION_PROCESS_TEXT` in an `OverflowMenu` over `BarAnchor.moreButton`; `showsPrivate` decides whether a private tab's
media or file is named), suggestions while typing (`AddressSuggestions`: a thick-glass
`FetchPopover` over the editing pill, placed by `BarAnchor` and drawn under the bar, best match
at the bottom; `localSuggestions` looks in shortcuts, bookmarks and, except in private tabs,
history, and `rankSuggestions` (`SuggestionRanking`) ranks and deduplicates; nothing shows until
the text differs from what editing began with, and another tab showing ends editing), Back and Forward (`NavigationPill`, from
`NavigationChrome`: in either tier, while the pill browses a loaded page, a glass pill above the
Compact pill's start, lifted with it by a swipe up, or at the Expanded screen edge away from the
URL pill, flying in from and out past that side, Back taking system Back's steps in the tab, each
dimmed where there is nowhere to go, the ad blocker banner moving up above it, counted in the
toolbar height the engine is told, and stepping aside with the pill and for the menu, sheets
and switcher), beside it for a few seconds the tab the user closed last (`ReopenPill`, from `ReopenChrome`, whose time
`rememberReopenableTab` in `ui/browser` keeps: longer by Android's own setting or with a screen reader; in the pill's place where there is none), pill gestures (`PillGestures`, which only tells the way a drag
went (`PillSwipe`); what each gesture does is the user's choice, `BarGestures` in `:core:data`, which `barGestureActions`
(`ui/browser/BarGestureChoices.kt`) turns into a `GestureAction` each for the bar (`BarGestureActions`), its label
being what assistive technology is offered, and null where a gesture is off: a drag the pill has no use for is `Ignored` but no tap, and
one on the strip is `Left` to it; a swipe up goes to a `SwipeUpFollower` instead while the choice is `SwipeUp.DragToTabs` and there is a page to follow it. A swipe up that rests past where it commits (`DragRest`) is `UpHold`, before the finger lifts;
Holding one of the user's own buttons does its `ButtonHold`, one of the button's `holds` with the default first (`BarGestures.buttonHold`), which
`holdButtons` has as a `GestureAction` for each button on the bar, null with nothing to act on and absent when Off, for `Modifier.holdToName` (`ui/HoldTooltip.kt`) to do it, say what it did (`GestureAction.done`) or only name the button;
`BarGestures.swipeUp(unfolded)` and `swipeUpHold(unfolded)` have a foldable's own choices for its unfolded bar, where
`SwipeUp.ToggleRows` switches the `CompactBarStyle` or `ExpandedBarStyle` of the bar it is used on (`SettingsWriter`, shared with Settings), and a bar whose swipe up is `DragToTabs` has no hold. As they start: in
Compact, swipe sideways to the adjacent tab with rubber-band ends, the pill staying put while a
`PillSwipeFollower` moves the pages with the finger and the tabs' addresses slide through the pill
(`AddressSlide`, off the pages' own strip), with
"Next tab" and "Previous tab" accessibility actions; in both tiers, swipe up for the
switcher, which the Expanded pill also offers as a "Show all tabs" action; the Expanded
strip takes the same swipe up, claiming it before its list can scroll; holding the tab count opens a new tab in the mode showing.
Sideways swipes through the history instead have `HistorySwipes` lean the page through the system Back's `BackPreview`,
with an arrow, `HistorySwipeCue`, from the edge it leaves; the address can also be held or double-tapped, each for a `BarShortcut`, the menu button held for a `MenuHold` and the mini-pill held for a `MiniPillHold`, those and Edit address, collapsed still after all but that), Find in page (query field, `3/12`
count, previous / next, close; a tab switch, a new page or address, Back or close ends it
and clears the highlights), scroll collapse (`ScrollCollapse`, followed per frame by `BarCollapse`, whose only snapshot
state is whether the bar is collapsed, with `ScrollCollapsePolicy.of` turning the Expand only on
tap setting into a policy whose upward scrolls never expand the bar, except under `Hide`; the
bar expands without a haptic, and `movedTo` leaves it as it is when the focus moves between split view's panes), pull-to-refresh (`PullToRefresh`: `rememberPullToRefresh` over the
plain `PullRefreshState`; held armed for 600 ms, counted by a ring around the glass disc, the pull
becomes a hard refresh, `reload(bypassCache = true)`, told by its own haptic and a "Hard
refresh" pill of accent-washed glass before the finger lifts, and pulling back drops it), or, by the user's choice (`PullDown`), pulling
the page into the tab switcher instead, or, with `SwipeUp.DragToTabs`, dragging it up there from the bar (`PullToTabs` for both, over `SwitcherPull` in `ui/tabs`: how far in the switcher is comes from the
finger's way, and the page is drawn off the zoom's path to stay under it (`offsetOf`); `TabSwitcherHost` lets it lead once the
page's card is laid out, the others following two a frame (`rememberArrivals`), and takes over from the finger's place and speed on
letting go; the hero is the live page, recorded by `PageStage` (`recordedFor`), with `HeldStatusBar` for what it leaves;
a flick only counts on a page that had come to rest; it ends at once with a fold, another page or the app being left), the page
kept clear of the status bar and, in landscape, of a side navigation bar or cutout (`FetchTopSafeArea`, except in fullscreen and picture-in-picture),
the status bar taking the page's color at its very top (read once the page settles and a few times a second as it scrolls, kept per
tab) and its top edge live, blurred under a veil of the page's background and feathered into the
page, once content scrolls under it (`FetchStatusBarEdge`, not over the new tab page), the system
bars' icons suiting the page's colors at any scroll position (`SystemBarIcons`), with Site tint on, all
glass over a regular tab's page washed in a hint of the color at the page's top (`rememberSiteTint`, over
`rememberFetchSiteWash`; faded out for private tabs, the new tab page and the switcher), the bottom of
the page blurred in its own colors from below the full bar to halfway up it, in either tier (`BarEdge`, over
`fetchPageBottomEdge`, between the page and the bar; `barEdgeVisible`: only while the bar is browsing
a loaded page, fading out as it collapses, hides, edits or finds, for the page's keyboard,
fullscreen and picture-in-picture, and under the tab switcher and Settings), the thick-glass
overflow menu (`OverflowMenu`, opened just above the bar's pill with its end over the menu
button, which `BarAnchor` follows in either tier and on either side; it grows out of that button
and shrinks back into it (`FetchPopover`), keeping its rows and place but taking no more taps on
its way out: captioned icons for reload or stop, share, bookmark, pin and find (`menuActions`), over `MenuGroup`s (`menuGroups` in `PageActions.kt`) laid
out by `MenuLayout.Grid`: `MenuBlock.Switches` on one shared ground for Desktop site and Dark page, with their `BrowserAction.state` only where there is more to say than
that they are off, `MenuBlock.Icons` for Site settings and Settings, `MenuBlock.Tiles` in a `hue` each for Bookmarks, History and Downloads, and at its `foot` the tab actions (`menuTabActions`), icons
alone that name themselves in the screen's `HoldTooltip` while held, dimmed ones too: New tab, New private tab, Reopen closed tab
(with that tab's title) or, in private browsing, Close private tabs, Close tab and Show all tabs. The rows of icons never scroll; with large text what is between them is a list (`roomFor`), and on a phone on its side switches and settings share a row (`isFlat`). The menu stands on the bar, so what comes and goes (the page's icons and switches, left out on a new tab page)
is above what stays, and a menu too tall for the window starts at its end; the
Downloads tile appears once `BrowserScreen` is given `downloads`, and Settings once its
`onOpenSettings` hook is passed, as `MainActivity` does both), the Bookmarks, History and Downloads sheets
(`LibrarySheetHost`, over `LibraryRepositories` and `FetchDownloadManager`; each also swiped away up or
down (`SwipeAway`, in `ui/`), following the finger from its header, or from its list when the gesture starts at
the end it pulls against, and leaving the way it was swiped in place of the host's exit; the three lists share `LibraryListSheet`
(`LibraryTiles.kt`: a header, rows on `libraryTile`s that round off at their group's ends (`TileCorners`), and at the foot a `LibraryDock`
with search, Back and Add, behind which the list dissolves (`dissolvingEdges`)) and the motion in `LibraryMotion.kt` (`LibraryPlaces`, which slides
between a folder and the one around it and fades between a list, results and `LibraryEmptyState`, what leaves being out of reach at once;
`rowMotion`; `StartsAtTop` for a new search; `RowFocus`, which hands keyboard and TalkBack focus on from a deleted row), all of it fading only with
reduced motion; in the Expanded tier the host has them at a `side` instead, the URL pill's or, with two rows, the menu button's
(`sideWindowSide`), as a phone-wide window (`sideWindowSize`, both in `ui/window/SideWindow.kt`) between the
status bar and the bar, that a push out over that side, from anywhere but a row (`keepsSidewaysDrags`, in `libraryTile`), parks (`EdgePark`, in `ui/window` too):
only its `ParkHandle` is left at the edge to pull it back by, and `BrowserScreen` counts it as closed (`sheetOpen`); a fold only changes the layout; Bookmarks shows one folder at a
time over its path (`FolderPathRow`), its folders two abreast where the sheet is wide enough, with a More menu (`LibraryMenuButton`) and `BookmarkFolders.kt`'s dialogs: a folder's
name and place, the folder picker, which leaves out a folder being moved, and what deleting one takes along; the menu also imports and exports
them through Android's document picker (`BookmarkTransfer`: off the main thread, with a dialog from its progress to
its result)) and, in the same host, the
open site's settings (`ui/sites`: `SiteSheet` over `SiteControls`, its permissions one card of `SettingsDropdownRow`s, then `SiteDataSection`: the site's cookie count and, except in private tabs, clearing its cookies and site data after `ClearSiteDataDialog`), the ad blocker banner above the pill while the chrome is at rest,
the tab switcher from the tab count
(`ui/tabs`: `TabSwitcher`, a bottom-anchored grid of tab cards in two to four columns by width (`switcherColumns`) with pictures
from `TabThumbnailStore` or a stand-in, the site's icon in their header, close by button or sideways swipe, over a
dock of detached controls: the Tabs / Private toggle and a caret-down Done on thick glass with
a New tab action button between them; `SwitcherTopBar` has Select at the top left and Close all, an icon alone, at the
top right; both flat until cards
come under them (`SwitcherCover`), and every icon button names itself while held (`ui/HoldTooltip.kt`, shared with split view's
handle); the grid (`TabGrid`) is laid out by the pure `switcherPlan` rather than a Compose grid: a group (`switcherEntries`: a collapsed one keeps its tabs on
screen) is one tinted `TabGroupCard` with its tabs' cards on it, always the grid's whole width;
holding a card or header, or Select, starts a `TabSelection`, hoisted in `BrowserScreen`, which a drag on from the hold
extends to the tab under the finger; the dock's glass widens into its bar (`DockMorph`, holding `BulkBar`:
Select all, Group, Bookmark, Close), and Back ends it first; `TabGroupDialogs.kt` has the
group's name and color, the group picker and the confirmation before several private tabs close; `TabSwitcherHost` adds the hero transition
(`TabSwitcherTransition`: the tab's picture carried with its card between the page and the
grid on opening, Done, Back or picking a tab while the grid zooms out of or back into it, on
`FetchMotion.zoom`'s eased curve, which never overshoots and keeps moving to its last frame, and
the bar's pill, lent through `BarAnchor`, morphing into the dock's toggle and back (its face
blurring away as the toggle's segments come into focus inside it, and the dock's other
controls growing in at their own pace once the glass has passed them, and going as it sets
off back), and the
Expanded tab strip, lent with it, sliding off the bottom edge and back (`StripStandIn`), and Back and Forward past the screen edge they always fly to and back
(`NavigationStandIn`, however the switcher comes or goes; `NavigationPill` stays up to date behind it, so what comes back is the
pill of the page it lands on, and with reduced motion it only fades), over the page's surface, which stays mounted; the switcher grows
from the pill instead when that card is out of view; a new tab's page grows out of the dock's New
tab button, over the grid as it was left, whose cards fall back and fade) and a few seconds' undo
for closed regular tabs, one or many at once (they stay open, hidden, until it is over): a card goes as the button is tapped or the swipe let go, and the undo
bar and the room the cards make for it move on one progress (`UndoRoom`), which stops while the
switcher leaves; a long list makes room only at its end, and with reduced motion the bar fades in
place), the new tab page (`NewTabPage`: the stacked wordmark (the app icon in use, `AppIcon.brand`, over the tinted
`fetch_lettering` outline) and the pinned shortcuts from
`ShortcutRepository` (`ShortcutGlyph`: the site's icon, found under any of `shortcutIconOrigins`, or the label's letter), opened by tap, added with `+` and held to be lifted (`ShortcutDrag`: let go in
place, the editor opens; dragged, the others make room, the page scrolls at its ends and the order is
written once on letting go, shown until the repository has it, while Back, a second finger, a fold or the
shortcut being unpinned meanwhile calls it off; "Move earlier" and "Move later" are the same moves as
accessibility actions); a
private tab shows only its explanation; a new tab's page comes in by `NewTabEntrance` (`ui/tabs`):
the real page, cut to a rounded surface that grows on `FetchMotion.zoom` out of the bar's pill (from
the held tab count, the strip's New tab or the menu) or the switcher's New tab button to the whole
screen, with the wordmark and shortcuts riding in it, over the last tab's live page,
kept until it is covered when both are of the same mode and the page can be blurred (not in a
`SurfaceView`); opened from the bar over a new tab page of the same mode, the page stays put; the switcher, drawn above it, lets it through in the same shape (`underNewTab`), a tab
that was open before comes in the same way (without the engine's blank surface, `PageStage`'s `newTabArriving`), the
engine's warm-up waits for it, and with reduced motion it only fades in), the private-tab confirmation before a link leaves
for an app (`AppLinkDialog`), what a held link or image offers (`ui/peek`: `LinkMenu`, thick glass at the finger:
peek, after Open link while a tap would preview it, new tab, split view in Expanded, copy and share, with only the last two for a link that is no web
page; for an image new tab, copy, copy address, save and share, without the addresses for a `data:` or `blob:` one; an image
that is a link has both sets under a switch, one at a time, the menu's top staying where it is; `ImageHandoverHost` has the
toasts and opens the share sheet) and the link preview (`PeekWindow`: a live page in a window that floats over the dimmed page and under the
bar, which steps aside, its controls outside it; `ui/window` has what is not the preview's own: `floatingWindowPlan` lays window
and controls out, `FloatingWindow` moves it, out of the link's place (`LinkPeek.origin`), under a finger or a Back gesture, back into
the link or on to `fill` the page's, and `drawFloating` draws content laid out once at rest; dismissed, its session lasts until it has
left (`LinkPeeks.dismiss`); kept (`PeekPlace`: as a new tab, in the place of the page it is over, or as a split pane; expand does the one
`PreviewExpansion` says, and held the other), it hands over its session, so nothing reloads, and a picture of
the page grows to the page's size, or its pane's, over the last page (`PageStack.isCovered`) until the tab has drawn it, while `PeekBar` turns
the site into the bar: it draws `BarAnchor`'s `face` and `addressFace` on glass of its own, the bar being in place but `carried` until they
meet, and only then is a new tab counted or given its chip, `newcomer` in `BrowserScreen`).
Text fields that can show in private
browsing go in `KeyboardPrivacy` (`ui/KeyboardPrivacy.kt`), which adds
`IME_FLAG_NO_PERSONALIZED_LEARNING` to what the keyboard is told, in dialogs opened inside it too: the
bar's pill, the library sheets, Settings, a tab group's name (by the group's mode) and the page prompts (by the
asking session's). GeckoView does the same for private pages' fields.
Over `BrowserScreen`, `MainActivity`
mounts Settings (`ui/settings`: `SettingsHost`, opened from the menu on its first page, Toolbar, and kept
open on the same page across a fold, a tier change or a recreation, and closed by a link another
app sends; it fades in, closes by its Back button or a predictive Back that the screen follows,
in Compact a page pulled down from its top or up from its bottom takes it away (`SettingsSwipe`, over the sheets' `SwipeAway` with
`SwipeFeel.Screen`: `settingsCard` draws the pages as a card that goes into the dock, or over the top, while `settingsCardDock` stays and
fades over the bar; a page with a `parent` goes back to that one instead),
and covers the browser (`BrowserScreen`'s `covered`: hidden from accessibility, no keyboard or
focus, status bar icons by theme, no ad blocker banner) without touching its tab or page.
`SettingsScreen` is stateless and shows one `SettingsPage` at a time (Toolbar, Links,
Appearance, Search, Tracking, Ad blocker, Sites, Browsing data, Updates, About, under `SettingsSection` headings), with
no top bar: the page's large title settles into a glass title pill as it scrolls, under
`fetchGlassEdge` at the top and bottom, its content at most 640 dp wide. In the Compact tier
`SettingsDock` stands where the bar's pill does (Back and the page's name, which opens
`SettingsPicker`, a thick glass card of the pages that moves as the overflow menu does, by tap or
by holding and sliding; Back closes the picker first); in the Expanded tier `SettingsNavColumn` lists the pages beside the open one
under a glass Back pill (`SettingsPageList`, whose selection slides). The pages hold the search
engine, which tapped links open in a preview and what expanding one does, the gestures (`GestureSettings`, a `SettingsDropdownRow` each, pulling down the page among them, with a foldable's Unfolded gestures below), scroll collapse with Expand only on tap (muted under Hide) and the Expanded URL pill side, theme, Pure black and dark web pages (both muted under the Light theme, as they only count while the app is dark), live blur (which Settings' own
glass follows) and Site tint, the app icon (`AppIconPicker`, only where the channel has a choice), Tracking Protection, the `AdBlockerStatusCard` with retry and a forced update
check (followed through `ExtensionManager.isRunning`), Clear browsing data and history with History's dialog
(`ClearBrowsingDataDialog`, over `BrowsingDataCleaner`) and below it a `siteDataContent` slot filled with
`SiteDataListHost` (`ui/sites`: the sites with cookies, then those only known to Fetch, each
cleared behind the same dialog, and searched in `SettingsSearchPill`, which floats on glass above the dock, or at the
Expanded page's bottom, while the list is long; `SiteDataListState`, held by `SettingsScreen`, keeps list, search and dialog across a fold), the Sites page, a `sitesContent` slot filled
with `SitesPageHost` (`ui/sites`: every site with choices, its controls opening in place, reset one
or all), the Updates page, an `updatesContent` slot
`MainActivity` fills with the self-updater (`ui/updates`: `UpdatesHost` over the stateless
`UpdatesPage`: a status card with the next step as a full-width `UpdateButton`, the release's
`ReleaseNotes` and the installed version), and About (`AboutInfo`: version, channel, engine,
license and the source link, which opens in a tab); `SettingsHost`'s `openPage` opens it on a page
other than the first; `BarPosition` is not offered. The Toolbar page opens `SettingsPage.ToolbarEditor`, a page with a `parent`, which Back goes to
and the lists of pages leave out (`BarEditorPage`: `BarPreview`, the real `BrowserBar` over a sketch of a page at the
tier's width, scaled by its density; `BarBoard`, the bar's buttons over a tray, laid out by the pure `barEditorPlan` and
dragged by `BarEditorState`, which `dropAt` tells where a held button lands, in the row it is held over and within its `BarCapacity`, with a `HoldCard` between them for the button tapped, the tab count's and the menu's being the rows of `GestureSettings`; both tiers' bars only where `rememberFoldsBetweenTiers`). Every change goes to `SettingsRepository` at
once), then `EnginePromptHost` (`ui/prompts`) for the session that asks, the preview's first, then the active
tab's, then the other pane's (`rememberAskingSession`): glass dialogs for page
prompts (alert, confirm, text, HTTP sign-in, `<select>` lists, leaving a page, resending a
form) and site permissions, the system document picker for file inputs and Android's
permission dialog for the runtime permissions the engine needs. `MainActivity` is also the
engine's `EngineActivityLauncher` (`ActivityResultEngineLauncher`), which starts WebAuthn's
Google Play services sheets and returns their results. `MainActivity` also mounts
`DownloadPromptHost` (`ui/downloads`: a glass "Download file?" dialog before a page's
download starts, then a notice as it starts and ends, on the bar (`DownloadNotices`, a queue that `BrowserScreen` runs while the bar can show it) or else in a toast, and the notification permission asked for at the
first one), starts the media bridge and the download notifications, and keeps picture-in-picture
parameters in step with the active tab (`media/PictureInPicture`: auto-enter during
fullscreen playback, in the video's aspect ratio clamped to Android's limits; only the page
shows in the small window, and closing it pauses the media). `AppContainer` also holds the
self-updater (`updates/`, ADR 0005): `AppUpdater` checks the channel's GitHub Releases at launch
(at most daily, through `SharedPreferencesUpdateStore`) and from Settings, reads
`fetch-release.json` (`ReleaseManifests`, `GitHubReleases`), picks the `arm64-v8a` or universal
APK (`selectApk`), downloads it through `HttpUpdateClient` (only from `UpdateUrls`' release
assets, redirects only to GitHub's asset storage over HTTPS), checks it with
`UpdateVerification` (size and SHA-256 against both the description and the `.sha256` file, then
the package, version and signing certificates `AndroidPackageInspector` reads, against the
installed app) and hands it to Android's installer (`AndroidUpdateInstaller`: the
`REQUEST_INSTALL_PACKAGES` permission, the "install unknown apps" screen when Fetch may not
install yet, and a `FileProvider` scoped to the `updates` cache directory). It reports
`UpdateState`, deletes failed or cancelled downloads, announces each release the launch check
finds once (`UpdatePromptHost`, mounted by `MainActivity`: a glass "Update available" dialog over
the browser, held back while Settings is open, whose View update opens Settings on Updates), and
stays `Unsupported`, never going online, on dev builds. `AppContainer` holds
`FetchDownloadManager` (`downloads/`), which streams the body of each confirmed request into the
public Downloads folder behind `DownloadStorage` (`MediaStoreDownloads`: a pending `MediaStore` row
under a sanitized file name, published once whole and deleted on failure or cancellation, one that ends short of its announced `contentLength` having failed), closes
every request it is given, saved or not, pushes progress into its `items`, keeps regular downloads in
`DownloadRepository` and private ones in memory until private browsing ends (which stops those still
arriving), settles on launch what the last run left unfinished, and still follows the downloads
earlier versions handed to Android's `DownloadManager` (`SystemDownloadManager`, on launch and while
`DownloadsSheet` is shown and one is unfinished)
(`DownloadsSheet`, opened from the menu, lists downloads with size, status and progress, read by the row they are for so that the
list is not composed again as bytes arrive, checks off one that finishes in sight,
opens finished files and cancels or removes entries), `DownloadNotifications` (one notification with
the progress of all downloads being saved and a Cancel, one for each that finished, opening its
file, or failed; a tap on the others opens the Downloads sheet through `requestList`, and private
downloads are never named), whose `DownloadService`, a `dataSync` foreground service, keeps the
process running and awake while `FetchDownloadManager.isSaving`, and `MediaSessionBridge`, which follows the tab
`MediaPlaybackTracker` (one in `AppContainer`, shared with the bar's controls; `pauseAll` when the audio is lost) picks into a platform `MediaSession`, a media notification
(`MediaActionReceiver` for its buttons; a private tab's media shows a generic title) and
audio focus. `ImageActions` (`images/`, one in `AppContainer`) saves a held image through
`FetchDownloadManager.request` and copies or shares it through `ImageHandover`, at most 32 MB: a regular tab's as a file under
`cacheDir/shared_images` behind `ImageFileProvider`, deleted at the first launch a day or more later (`tidy`) or with the browsing data, and a private
tab's in memory alone (`PrivateImages`, given out by `PrivateImageProvider` through a proxy file descriptor) until private browsing ends. The manifest declares `CREDENTIAL_MANAGER_SET_ORIGIN` for passkeys, camera,
microphone and location for sites the user allows, picture-in-picture for the
activity, and notifications and the foreground service for downloads. The app icon switcher (`appicon/`: `AppIcon`, `AppIcons`) switches the launcher entry:
the manifest's `MAIN`/`LAUNCHER` filter is on three `activity-alias`es of `MainActivity`
(`.StableIcon`, `.PreviewIcon`, `.DevIcon`), each channel enabling its own by default
(`res/values/app_icons.xml` in its source set), and `AppIcons.select` enables the chosen one before
disabling the others, restoring them if that fails. Stable offers only its own icon, preview also
Stable's, dev all three. Android keeps the choice; `AppIcons.current` carries it to the wordmark, the
splash and Settings. `MainActivity` itself is never disabled, so links, the browser role and
`am start` do not depend on the icon. The application icon, which Android shows outside the
launcher, is Stable's on stable and preview and Dev's on dev (`src/dev/AndroidManifest.xml`).
`BrowserController` (held by
`AppContainer`) owns the tabs (`BrowserTabsState`: ordered regular and private sets, each
with its active tab, its `TabGroup`s (ADR 0007: `TabModel.groupId`, a group's tabs always side by side and none
empty, kept so by the pure transitions in `TabGroups.kt`; regular ones saved with the tabs, private ones in memory only) and at most one `SplitPair`, never saved, and the mode showing): it opens, selects (including the adjacent
tab), closes and switches between them, shows the new tab page that is open already when a new tab is asked for
(`openNewTabPage`, over the pure `newTabToReuse` in `NewTabReuse.kt`: an unused one, on screen or outside groups and split
view; `openTab` always adds a tab), opens each tab's `EngineSession` lazily (restored
tabs only when shown), routes back from a tab's first page to its opener or the app that
sent it, tells the screen of a link another app sent (`appArrivals`: `BrowserScreen` closes whatever is over the page,
the switcher at once by composing another (`switcherVisit`)), loads a page's link as one from that page (`TabModel.link`, a `LinkSource`,
which says whether the tab it was in still shows its page; null for an address of the user's own; never pass a page's address to `loadUrl`),
saves regular tabs (order, active tab, engine state) to `SavedTabRepository` and
restores them at launch, records regular visits in `HistoryRepository`, keeps tab pictures
in `TabThumbnailStore` (cache files for regular tabs, those used last also decoded in at most 32 MB, so that a card
composed anew has its picture at once (`cached`), memory only for private ones; taken once a
page has loaded, on leaving its tab and, in `onLeaving`, as the app is paused, while the page
still has a surface),
keeps a regular tab closed with `closeTab` at hand, out of the tabs and never saved, for `reopenTab` to put back (`reopenable`,
over the pure `reopening` in `ClosedTabs.kt`: place, group, openers and split view), at most 25 and in memory alone, until
`forgetClosedTabs`, which clearing browsing data calls. While it is the `reopenOffer` its session stays open but `setShelved`; from
`endReopenOffer`, as the pill's time is up or the app leaves the screen, or once it has media, records or memory is short, only its
state is kept, as it is at once for the switcher's (`closeTabs`); tabs closed by Back, private and unused ones are gone at once,
holds the split view (`openInSplit`, `swapSplit`, `setSplitRatio`, `exitSplit`; the focused pane is the
active tab, `pairedSession` the other's) and held links and images (`LinkPeeks`: `linkMenu` and `peek`, a session
that is no tab's, in the mode of the tab it is over, closed with it or adopted by `promotePeek`; a tapped link
comes as `EngineEvent.LinkTapped`, and `followLink` opens one past the preview; in the place of a tab's page, the tab changes sessions and
keeps the last one, shelved, as `LiveTab.before`, for `backFromFirstPage` to return to (`TabModel.hasPageBefore`), or its state alone when
memory is short; `EngineSession.setHistoryBefore` has the tab's saved state hold both histories as one, `joinHistories`),
submits typed input through `AddressResolver` with the search engine setting, and requests
desktop pages in Expanded and mobile ones in Compact unless the site has an override: the
menu's Desktop site toggle stores one per origin in `SiteOverrideRepository` (private tabs
keep theirs in memory), choosing the tier's own mode removes it, a fold changes only each
tab's next navigation, each session's `DesktopModePolicy` picks the destination's mode before its
request is sent (`SiteModeNavigation` keeps a site's `m.` and `www.` hosts from looping), and `desktopSite` (`DesktopSiteState`) tells the menu or Settings
whether the active site follows the tier. `DarkSites` does the same for darkened pages:
`toggleDarkPage` stores a site's choice where it differs from the Dark web pages setting, and
`darkSite` (`DarkSiteState`) tells the menu; while the app is light (`AppContainer.isAppDark`, the
Theme setting with the device's mode `MainActivity` reports) the setting and every choice are paused,
kept but not applied (`BrowserEngine.setDarkPagesPaused`); the engine applies each change live, and the page's
edge colors are read again. Each kind of per-site choice is a `SiteChoices` (regular ones in Room,
private ones in memory), and `BrowserController.siteSettings` (`SiteSettings`) joins them with the
engine's `SitePermissions` for the site sheet and Settings, and answers the engine's `CapturePolicy`
(camera and microphone, which GeckoView never stores). `BrowserController.siteData` (`SiteDataManager`)
lists and clears what sites keep, joining the engine's `SiteDataStore` with the hosts in history and site
settings, and reloads the page a clear was asked from. Nothing of a private tab is written to disk. Site icons
(`FaviconStore`, one per origin, from each session's `favicon`) are PNG files under
`cacheDir/favicons` for regular tabs (at most 500, the least recently used going first) with a
bounded memory cache over them (`isAwaited`: one that only has to be read back, for which the switcher's cards leave the plate empty
rather than show the initial), and memory only for private tabs until the last one closes;
clearing browsing data clears them but for open regular tabs' sites, and pinned shortcuts' outlast both. `ui/Favicons.kt` draws them
on an `iconPlate` (`rememberFavicon`, `FaviconPlate`, over `LocalFavicons`), read off the main
thread, in the strip, the switcher, Bookmarks and History, each falling back to the monogram.
`FetchApplication.onTrimMemory` goes through `AppContainer` (which never starts anything for it)
to `BrowserController.onTrimMemory`, whose thresholds are `MemoryPressure.of`: hidden, it
suspends all background tabs but the three shown last; in the background or low on memory, all
of them. Suspending takes an `EngineSession.snapshot`, closes the session and reopens it from
that state when the tab is next shown; regular tabs' state is also saved to Room, private tabs'
stays in memory. The active tab, tabs loading, with media (paused too), capturing or waiting on
a prompt or permission are skipped, checked again after the snapshot, and one private session
always stays open, since Gecko drops private cookies with the last. `LayoutTierPolicy` picks
Compact or Expanded from `WindowGeometry` (window size and `FoldingFeature`s, read by
`rememberWindowGeometry`) by ADR 0003's thresholds, which keep split-screen columns and
short windows Compact and tablet-sized windows Expanded however elongated.
System Back is one `BackStepHandler` (`ui/BackPreview.kt`) in `BrowserScreen` that picks the top
layer's `BackStep` (menu, library sheet, the switcher's selection, switcher, editing, find, the selected text's menu, the selected text, fullscreen, then the tab's own Back),
with handlers of their own above it for split view's handle, an open bookmark folder, the link menu and the peek; none of them
takes Back while Settings covers the browser, and without a step it is Android's. Each step has a
`BackPreview`, the predictive gesture's progress, which its surface draws: `drawSheetBack` for the
library sheets, `FloatingWindow` for the peek, `DockMorph` for the switcher's selection bar, `rememberFetchPopover`'s `back` for the overflow and link menus, split
view's pill and Settings' picker, `TabSwitcherHost`'s scrub of its zoom, and `Modifier.pageBack` for
the page (`PageBack.kt`: all but the companion pane, and the status bar's edge with it); `SettingsHost`
draws its own. Editing, find, selected text, fullscreen and going up a bookmark folder have no preview to draw. A gesture called off springs
back, and one that goes through hands over to the surface's exit where it is.
`:core:design` has the design system: color tokens
(`FetchPalette`, `FetchColors`, including glass, destructive and private-mode roles and the tab groups' colors, in light, dark and
pure black schemes picked by `fetchColors`) with `contrastRatio`, the bundled Figtree and Bricolage Grotesque (`FetchFonts`,
`FetchTypography`), concentric shapes and spacing (`FetchRadii`, `FetchShapes`,
`FetchSpacing`), Haze glass (`fetchGlass`, `fetchGlassThick`, `fetchGlassSource`, the open site's wash over it
(`fetchSiteWash`, `LocalFetchGlassWash`, read only while drawing so no Haze style is rebuilt), and `fetchGlassEdge`, the
glass casting `softShadow`, blurred onto the canvas so it fades out rather than stopping in a line; the
feathered glass Fetch's own screens scroll under, and `fetchPageBottomEdge`, the bottom of a web page blurred in its own colors, with tint and solid fallbacks, each ending in a layout step of its own so a container's changing layers
never strand its drawing), the top safe area (`FetchTopSafeArea`: the page below the status bar and clear of side bars and cutouts,
recorded into a `FetchPageEdge`) and the status bar's fill (`FetchStatusBarEdge`: the page's color,
with glass fading in as the page's content covers it: that recording mirrored up from the page's
top edge, blurred under a veil of the page's background and feathered into the page, or that
background alone without a live blur, never the theme's tint), springs and eased curves (`FetchMotion`, with `FRACTION_THRESHOLD` and `animateFractionAsState` for springs on a fraction
that crosses the screen), the motion menus and popovers share (`rememberFetchPopover` and
`fetchPopover`: out of the control that opened them on `FetchMotion.menu`, and back toward it with a
Back gesture, a fade alone with reduced motion; `fetchGlassFade` fades other glass without cutting its shadow off) and haptics (`FetchHaptics`), all provided by
`FetchTheme`. `:core:engine` has the engine adapter: `BrowserEngine`, `EngineSession`
(state, scroll and events as flows; navigation, desktop mode and dynamic toolbar calls),
`EngineSurface` (the composable that shows a session, with a `RenderBackend` of
`TextureView` or `SurfaceView`), their GeckoView implementations (`GeckoBrowserEngine`,
`GeckoEngineSession`, `FetchGeckoView`, which reports a finger pulling the page down (`PagePull`) and keeps the rest of the gesture from the page for whoever claims it), `AddressResolver` (typed
input to URL or search, a bare dotted name loading only with a suffix `PublicSuffixes` knows: the
Public Suffix List's top-level domains, generated into `PublicSuffixData.kt`, and local names) and `ExternalApps` (`LinkKind`, and `AndroidExternalApps`, which
hands followed links to the app Android's domain verification says owns them, or to the
app for a non-web scheme, with intents that never reach a browser). A link that asks for a new tab
gets a window of the engine's (`EngineEvent.OpenInNewTab.session`, through `onNewSession`), loaded just as its page asked, from a session that
`setOpensWindows`, as tabs' do and a preview's does not, while it is on screen; whoever hears of it makes it a tab's or closes it.
One opened empty is held back (`holdEmpty`) until its page sends it to the web (`emptyWindowDecision`), and closes if that takes too long.
`EngineSessionState.isCloseRequested` is a page's `window.close()`, which `BrowserController` heeds only from such a window (`LiveTab.isPagesWindow`,
until the user types an address in it), going back to its opener; an opener is not suspended while its window is kept open. Sessions save and
restore their engine state (`flushState` brings it up to date first; `FirstPageGate` keeps the
blank document Gecko opens with from passing for the page asked for), say whether they have
painted (`hasPainted`) and whether the surface showing them has their page yet (`surfacePainted`:
`SurfacePaintGate`, by the `TextureView`'s frames, passing over the engine's flat blank ones; `TextureSurface`
takes the engine's surface away while the window is hidden and gives it back when shown, as a `SurfaceView`'s, and
keeps GeckoView from taking it up again on every frame, which left pages black after coming back), tell a page put at a position from one scrolled there
(`EngineScroll.placements`, which leave the bar expanded), capture thumbnails and the frame on screen (`captureFrame`, without having the engine draw), read the colors behind the top and bottom of the page
(`samplePageEdgeColors`: strips read back from the render view, `pageBackgroundColor` taking each
one's most common shade, and `pageSideColor` the page's background from its sides, which buttons
and pictures keep clear of), find in page (`findState`,
`findInPage`, `findNext`, `findPrevious`, `clearFind`; `PageFinder` over GeckoView's
`SessionFinder`, keeping only the latest answer), open `target=_blank` links as new-tab
requests, report a link or image the user holds (`EngineEvent.LongPressed` with a `PageHold`: a `PageLink`, a `PageImage` or both),
fetch a held image's picture (`loadImage`, by `PageImageLoader` over `GeckoWebExecutor` in the session's browsing mode: cookies only
to the page's own host or one above or below it, the page's origin as referrer, every redirect checked by `isLoadableImage`, and a
`DownloadRequest` named and typed by its first bytes, `ImageFormat`), hand over the text selected in the page (`selection`, a
`PageSelection`, while `setOffersSelectionActions`; `GeckoSelectionDelegate` leaves fields, and everything otherwise, to GeckoView's
own floating toolbar, `FetchGeckoView.selectionToolbar`) and report
visits (never for private sessions). A response the engine will not
display becomes `EngineEvent.DownloadRequested` (`DownloadRequest`, built by
`downloadRequestOf`: file name from `Content-Disposition` or the URL, type, length, the page it came
from and Gecko's own response `body`, which whoever holds the request must save or `close()`), and GeckoView's media
session maps onto `EngineSessionState.media` (`MediaPlaybackState`) with `playMedia`,
`pauseMedia` and `stopMedia`. Each session queues what its page
waits on as one-shot requests (`EngineRequest`, `EngineRequestQueue`): `prompt`
(`EnginePromptRequest`) and `permissionRequest` (`EnginePermissionRequest`), filled by
`GeckoPromptDelegate` and `GeckoPermissionDelegate` and dismissed when the session closes or
its content process dies, so no `GeckoResult` is left pending. Android runtime permission
requests go to one queue the engine shares, which every session's `permissionRequest` shows
first. `EngineSession.favicon` is the page's icon (`EngineFavicon`): GeckoView
has no API for it, so a built-in extension (`assets/extensions/favicons`, installed by
`PageIconHelper`; raise its manifest version with any change, or installed copies stay) reports
each page's `<link rel=icon>`s, `iconChoices` picks from them with `/favicon.ico` last, and
`PageIconLoader` fetches through `GeckoWebExecutor` without cookies, in the private context for
private tabs, checking every address and redirect (`isLoadableIcon`). A second built-in extension
(`assets/extensions/darkpages`, ADR 0006) darkens light pages with Dark Reader's bundled engine:
`BrowserEngine.setDarkPages` and `setDarkPageSites` feed `LiveDarkPages`, with
`setDarkPagesPaused` over both, and `DarkPagesHelper` installs it the first time a page is to be darkened, sends it `DarkPages` over a native port and
sets the preferred color scheme while every page is. Its `background.js` registers the content
scripts only while needed, apart for regular and private tabs, `content.js` darkens a page from its
start and lets go of one that is dark by itself (`detector.js`, `sites.js`); raise its manifest
version with any change too. Autofill is GeckoView's own
delegate, installed by the view (`FetchGeckoView` marks itself important for autofill).
`BrowserEngine.setActivityLauncher` (and `releaseActivityLauncher`) takes the visible activity for the runtime's
`ActivityDelegate` (`ActivityForwarder`), which fails at once without one. `BrowserEngine.clearBrowsingData` clears the engine's
cookies, site data, caches and site permissions for History's "Clear browsing data".
`BrowserEngine.sitePermissions` (`GeckoSitePermissions`, over GeckoView's `StorageController`) lists
and changes the site permissions Gecko stores; `GeckoPermissionDelegate` looks a stored answer up
before asking, as Gecko asks about location whatever it has stored.
`BrowserEngine.siteData` (`GeckoSiteDataStore`) counts each site's regular cookies through a third built-in
extension (`assets/extensions/sitedata`, installed by `SiteDataHelper` when first asked, which passes on
only sites and counts; raise its manifest version with any change too) and clears a whole site with
`clearDataFromBaseDomain`, never by host or with `SITE_DATA` or `AUTH_SESSIONS` (ADR 0001).
`BrowserEngine.setLinkPreviews` has tapped links handed over rather than followed (`LinkPreviews`, off by default), through a
fourth built-in extension (`assets/extensions/linkpreviews`, tested by `scripts/tests/link_previews.test.mjs`; raise its manifest version
with any change too), as GeckoView cannot tell a link from a form or a script before a load (ADR 0001).
`LinkPreviewHelper` installs it only while previews are on and tells each page over a port which links to report, none
unless its session `setOffersLinkPreviews`, as tabs' do and a preview's does not; a tap becomes `EngineEvent.LinkTapped`
(`LinkTap`, with the link's place in the window), and `EngineSession.loadLink` follows it as if from its page, referrer and all, or from no website when there is no page to name: never as the user's own, which only `loadUrl` is.
`BrowserEngine.setTrackingProtection`
changes the running engine's content blocking live (and is remembered until the runtime
starts); `AppContainer` follows the Tracking Protection, Dark web pages and link preview settings into the engine.
`BrowserEngine.extensions` is the `ExtensionManager`: when the runtime starts,
`UBlockOriginInstaller` lists GeckoView's add-ons and, if uBlock Origin is missing or older
than the release pinned in `UBlockOrigin`, downloads it from addons.mozilla.org
(`HttpAmoClient`), checks the pinned SHA-256, installs it through `GeckoExtensionHost`
(which denies every other add-on prompt), allows it in private tabs and reports
`AdBlockerStatus` (and `isRunning` while a run is under way); once a day it asks AMO's v5 API
for newer releases without installing them. Its `testFixtures` hold `FakeBrowserEngine`, `FakeEngineSession` (with `emptySurface`, `showPrompt`,
`requestPermission`, `requestDownload`, `updateMedia`, `select` and find in page over `pageText`), `FakeSiteDataStore` and `FakeExtensionManager` for other modules' tests. `:core:data` has Room (`FetchDatabase` v6,
holding every v1 table: pinned shortcuts, bookmarks and their nested folders (read together as a `BookmarkTree`, whose
walks never recurse; a folder is moved and deleted with its contents in one transaction, never into itself; `BookmarkFiles` reads and writes them as Netscape HTML or
versioned JSON, treating a file as untrusted: bounded in size, count and depth, flat rather than recursive, web addresses only,
and `import` merges it in one transaction, `docs/bookmark-files.md`), history, site overrides (layout, dark pages,
camera and microphone), downloads,
saved tabs and their groups, each behind a repository interface) and DataStore settings
(`SettingsRepository`: `CollapseStrategy`, `expandOnlyOnTap`, `UrlPillSide`, `CompactBarStyle`, `ExpandedBarStyle`, each `BarForm`'s `BarButtons`, `BarGestures`, the fixed `BarPosition`, the
`SearchEngines` catalog, `ThemeMode`, `TrackingProtectionLevel`, pure black, dark web pages, live blur and site tint), built by
`DataModule`. `ui/library` holds the Bookmarks and History sheets, and
`ui/extensions` the ad blocker banner (`AdBlockerBanner`, mounted by `BrowserScreen`) and
Settings status card (`AdBlockerStatusCard`, mounted by Settings).
Launcher icons and Fetch's own drawings of them (`ic_brand`) are generated from `branding/`, all three
channels' into `app/src/main/res` (`_preview` and `_dev` suffixes; stable's have none). CI runs
`./scripts/dev.sh check` and the `validation` gate. The release workflows (`tag-release.yml`,
`promote-release.yml`, `release.yml`, over `scripts/release.py`; `docs/releases.md`) tag,
build, verify and publish signed stable and preview APKs, all gated on `RELEASES_ENABLED` and
the four `ANDROID_KEY*` secrets: `fetch-<version>-arm64-v8a.apk` and
`fetch-<version>-universal.apk`, each with a `.sha256`, and `fetch-release.json`, which the
self-updater reads. `app/build.gradle.kts` signs preview and stable release builds only when
`ANDROID_KEYSTORE_PATH` and its passwords and alias are set and such a task is requested.
`geckoview-bump.yml` (`scripts/geckoview-bump.py`) checks maven.mozilla.org weekly and opens a
tested `chore(engine): bump GeckoView to <version>` PR that changes only the version and names
any Kotlin or compileSdk raise it needs. `e2e.yml` runs the end-to-end tests on a KVM emulator on
pushes to `main`, on pull requests with the `run e2e` label and by hand for any branch
(`gh workflow run e2e.yml --ref <branch>`); it is not a required check. `darkreader-bump.yml` (`scripts/darkreader-bump.py`) does
the same for Dark Reader's engine (npm) and site lists (GitHub), each at its own version, and flags
upstream changes to the files `detector.js` and `sites.js` are ported from.
`app/src/androidTest` has the end-to-end tests (`org.iloni.fetch.e2e`), the only ones with the real
engine, its surface and Android under them: `./scripts/dev.sh e2e` (`scripts/e2e.py`) runs each in a
new process of a cleared Fetch Dev, on an offline emulator of its own. `FetchDriver` acts as a user
does (UI Automator's touches, controls found by what assistive technology is told) and reads the
display's own pixels; `FixtureSite` is the website they browse, a server inside the test process.
Update this section as features land, rather than describing what is planned.

## Layout

| Path | What lives there |
| --- | --- |
| `app` | The application module: `org.iloni.fetch`, flavors per channel, `src/<channel>/res` for each channel's default launcher entry, `src/androidTest` for the end-to-end tests. |
| `core/design` | Tokens, theme, type (bundled fonts in `res/font`), shapes, motion, haptics, Haze glass. No engine or data dependencies. |
| `core/engine` | The engine adapter. The only module that may depend on GeckoView. |
| `core/data` | Room and DataStore behind repository interfaces. Room schemas are exported to `core/data/schemas` and committed. |
| `branding` | The brand source package. Never edited by hand; `validation/validate.py` checks it. |
| `scripts` | `dev.sh` (every build command), `build-memory.py` (whether there is memory for another build), `e2e.py` (the end-to-end runs), `worktree.sh`, the live-reload watcher, the launcher icon generator, the CI gate, the release helper (`release.py`, `release.sh`), the GeckoView and Dark Reader bump helpers, `update-public-suffixes.py` (refreshes `PublicSuffixData.kt`) and the scripts' tests (`scripts/tests`). |
| `docs` | The spec, decisions (ADRs), releases (`releases.md`), the overnight review log, the bookmark file formats (`bookmark-files.md`) and user setup notes (passwords and passkeys). |
| `THIRD_PARTY_LICENSES` | Licenses of bundled third-party assets (the OFL fonts, Dark Reader). |

## Names

| What | Value |
| --- | --- |
| Application ID | `org.iloni.fetch`, plus `.preview` and `.dev` on those channels |
| Namespaces | `org.iloni.fetch`, `org.iloni.fetch.core.{design,engine,data}` |
| Release channels | `stable`, `preview`, `dev` (product flavors; `dev` is the default) |
| Environment variables | `FETCH_*` (`FETCH_VERSION_CODE`, `FETCH_VERSION_NAME`, `FETCH_TEST_SLOTS`) |
| Gradle properties | `fetch.*` (`fetch.abi`, `fetch.abiSplits`) |
| Version codes | 1,200,000,000 plus the release run number |

## Commands

Always build through `./scripts/dev.sh` from the checkout you are working in. It sets
`ANDROID_HOME` (default `~/Android/Sdk`), checks for JDK 21 and queues heavy runs in a
host-wide slot pool shared with the companion repos, at most two Fetch runs at once (see
`WORKTREES.md`). A run also waits, for up to an hour, until there is memory for it, and counts what
an idle Gradle daemon would hand over: do not wait for memory yourself first, do not stop daemons,
and never run `./gradlew --stop`, which ends other checkouts' builds. Give queued commands a long
timeout or run them in the background.

- `./scripts/dev.sh check`: brand validation, launcher icon drift check, the scripts' tests
  (`scripts/tests`), shellcheck, ktlint (Spotless), Android lint, every module's unit tests
  and `assembleDevDebug`, and downloads what only release builds need, so that main's CI caches it
  for them. **It must pass on GitHub for your PR's latest commit before you finish**, which runs it on
  every push. Do not run it here as a routine: use it only for a failure there that targeted tests do
  not reproduce. (On trial since December 2026.)
- **Before you push:** run the unit tests for what you changed (next), then
  `./scripts/dev.sh format`. For a change to `scripts/`, run its tests directly:
  `python3 -I -m unittest discover -s scripts/tests -p <file>`.
- `./scripts/dev.sh test <class or module>...`: some unit tests, as in `test TabGroups
  AddressResolverTest` or `test core/data`. A class goes by any part of its name, without the package
  and in whatever module it is, and `.method` picks one test. Without names it runs every module's.
  Further options go to Gradle.
- `./scripts/dev.sh lint`: the linters alone.
- `./scripts/dev.sh gradle <args>` neither queues nor waits for memory. Never run tests or builds with
  it, nor with `./gradlew`: that is how the host runs out of memory.
- `./scripts/dev.sh build [dev|preview|stable] [debug|release]`: assemble APKs.
- `./scripts/dev.sh android`: build Fetch Dev (`devDebug`) for the connected device's ABI only
  (`-Pfetch.abi`), install it with `adb install -r --fastdeploy` (falling back to a full
  install), open it and exit. It never queues for a host slot; it waits only for a build in
  progress in the same checkout.
- `./scripts/dev.sh android --static`: the same with an R8-minified, resource-shrunk
  `devRelease`. The dev flavor signs with the debug key, so it
  replaces `devDebug` and keeps its tabs and settings. `--target <serial>` (or
  `ANDROID_SERIAL`) picks among several devices; other arguments go to Gradle.
- `./scripts/dev.sh android --watch`: live reload. After the first install it rebuilds
  `devDebug`, reinstalls and reopens on every saved change to `app/src`, `core/*/src` or the
  Gradle files (`inotifywait`, else `scripts/watch-sources.py` polls) until Ctrl+C. A failed
  build waits for the next save. It does not combine with `--static`.
- `./scripts/dev.sh e2e <filter>`: targeted end-to-end tests, on a headless emulator that the run creates,
  starts and removes, whatever way it ends. It needs KVM and the `android-36` `google_apis` `x86_64`
  system image. `filter` picks tests by part of their `Class#name`, `--repeat <n>` runs them n times.
  - **Run the tests for what changed** before a PR that touches the engine adapter, a page's surface
    or cover, tabs and sessions, downloads, folding or `MainActivity`, or that moves GeckoView.
    `check` compiles these tests but does not run them. Do not run the full set locally as a routine
    finishing check: it runs on GitHub (`run e2e`, below).
  - **Add to it** when something only the real engine or Android can show was wrong or is at stake:
    a unit test with the fake engine comes first wherever it can fail for the same reason. Wait with
    `await`, never a fixed sleep, check what is on the glass or what the site received, and show
    that the test fails without the change.
  - **While writing tests**, `--keep` leaves the emulator up for the next run (4 to 6 GB of memory);
    end with `./scripts/dev.sh e2e --stop`. Other worktrees' runs wait for it, and end it once it has
    been unused for 5 minutes, or after a run once they have waited 15 (`WORKTREES.md`).
  - **It builds first and then queues for the emulator**, and tests what it built: you can go on
    changing and building the checkout meanwhile.
  - A failure leaves its screenshot, accessibility tree, browser state and logcat in
    `app/build/reports/e2e`.
- Several headless emulators alongside Gradle daemons can OOM the 30 GiB host: check
  `adb devices` first and keep at most one worker emulator running at a time. Always name an
  emulator with `--target` or `ANDROID_SERIAL`; `dev.sh android` prefers a physical device.
- Keep large files (AVDs, unpacked APKs and AARs, recordings) out of `/tmp`, which some hosts
  hold in RAM: use a directory under `~/.cache` and delete them when finished.
- `./scripts/dev.sh format`: apply ktlint formatting.
- `./scripts/dev.sh icons`: regenerate launcher icons after `branding/` changes.

### Pull requests and CI

- For new features and code fixes, use a draft PR targeting `main` by default unless the
  user explicitly requests a different workflow. Work in the assigned checkout; if it is on
  `main`, create a feature branch there. If the assigned checkout is on a worktree
  placeholder branch (e.g. `t3/<id>`), rename it to a semantic name,
  `<type>/<short-description>` with the Conventional Commit type as prefix, before opening
  the PR, so CI runs once against the final name. Commit and push reviewable changes, open
  the draft PR and include its link in progress updates. Reuse an existing PR for the branch
  rather than creating a duplicate. Read-only questions do not require a PR.
- Put the issue key in the PR title as a suffix, for example
  `feat(bar): floating pill states (FET-12)`. The title is otherwise a Conventional Commit.
- Assign the PR to its creator (`gh pr create --assignee @me`). Add a small set of existing
  descriptive labels: `enhancement`, `bug`, `documentation`, `accessibility` or
  `maintenance` (CI, build tooling, dependencies, refactoring, test infrastructure). Do not
  create labels. Label edits neither restart CI nor authorize merging; only `run e2e`,
  `merge on pass` and `ai review` start anything.
- Write the body with `.github/pull_request_template.md` (`## Change`, `## Validation`,
  `## Review notes`), for a reviewer who has not seen the conversation: lead with what the
  change enables, then the validation you actually ran and its results, then material risks.
  Remove the template's comments and omit empty review notes.
- Iterate on the draft without `merge on pass`. CI runs `check` on every update, and
  `checks before approval` has its result: before approval, red means that something failed.
  `validation`, which merging needs, is reported once `merge on pass` is applied. Removing the
  label fails it until the next push or approval.
- Run the full end-to-end set before merging only when targeted tests cannot give enough coverage
  (a GeckoView bump, or changes to the engine adapter, page surfaces or the test infrastructure that
  reach every page), or when the user asks for it. Offload it to GitHub by adding `run e2e` to the
  draft with `gh pr edit <number> --add-label 'run e2e'`; agents may do this without merge approval.
  It runs at once and on every later push while the label stays. When it has finished, inspect the
  results and remove the label (`--remove-label 'run e2e'`), unless upcoming commits need another
  full run. `run e2e` requests tests only: they are not required for merging, `merge on pass` does
  not start them, and the PR stays a draft until it is approved.
- `merge on pass` means functionality and design are approved and authorizes merging once
  `validation` passes. After approval, mark the PR ready, add the label and watch CI. Fix
  failures with the label left in place. If a fix changes the approved functionality or
  design, return the PR to draft, remove the label and obtain renewed approval.
- **Overnight pre-approval.** When the owner pre-approves epics for unattended work, run a
  thorough `/code-review` of your PR and address valid findings (with `check` passing on
  GitHub after the last edit) before adding `merge on pass` yourself. Append the
  notable judgment calls you made to `docs/decisions/overnight-review.md` and summarize them
  in the PR body.
- A PR does not have to be up to date with `main` to merge. Before merging, look at what
  reached `main` since the branch last included it (`git fetch origin main`, then
  `git diff --stat HEAD...origin/main`). If none of it touches your files or behavior,
  squash-merge as it is (`gh pr merge <number> --squash`; only squash merges are allowed).
  Otherwise merge `main` into the branch, reconcile, run the tests of what both changed and push.
- Continue through the squash-merge and verify the PR is merged, then fast-forward the
  primary checkout's `main` and remove the worktree. Opening a PR alone does not complete
  the task. Do not watch `main` CI afterwards, and do not fix a failure that comes from
  `main` inside an unrelated PR; report it instead.

### AI code review

- AI review (cubic) is advisory and never required for merging unless the developer
  requires it. Recommend one for changes to the engine adapter's security-relevant paths
  (navigation, downloads, permissions, add-on installation), data migrations, release and
  signing workflows, and the self-updater. Skip it for docs-only, test-only, formatting and
  small UI changes.
- Applying `ai review`, or posting `@cubic-dev-ai review this PR`, needs the developer's
  explicit approval for that full review. Evaluate each finding against the code and the
  decisions; explain its disposition (fixed, already addressed, false positive, deferred) in
  the review discussion. After meaningful fixes, request one incremental review
  (`@cubic-dev-ai incremental review`). AI feedback never grants merge approval.

### Working in parallel

- Work in the checkout or worktree you are started in. Do not create or switch to other
  worktrees unless the user asks.
- Only one agent should change the Room schema at a time: versions are sequential and each
  needs a migration (see `WORKTREES.md`).
- When your work is committed and merged, finish with `./scripts/worktree.sh self-remove -y`
  from inside the worktree. It refuses to delete uncommitted work.

## Conventions

- This repository is public. Keep secrets, private hostnames, personal details, private
  links and production URLs out of it, including commits and PR text.
- Use Conventional Commits: `<type>(<optional scope>): <description>`, for example
  `feat(engine): open private sessions` or `fix(bar): keep the pill above the keyboard`.
- Kotlin follows ktlint's official style (`.editorconfig`), with the Compose rules: public
  composables take a `modifier: Modifier = Modifier` parameter, and state is hoisted.
- Only `:core:engine` imports `org.mozilla.geckoview`. Other modules use its interfaces.
- Repositories are interfaces in `:core:data`; their Room or DataStore implementations stay
  `internal`. Callers never see entities or DAOs.
- Colors, motion and haptics come from `:core:design` tokens (`FetchTheme.colors`,
  `FetchTheme.motion`). A new color is a semantic role in `FetchColors` with contrast
  coverage in `FetchColorsTest`; never use a raw color in a screen.
- Strings live in resources. Design for touch first: targets at least 48 dp, primary
  controls at the bottom, edge-to-edge with window insets handled.
- Every module has unit tests next to its code (`src/test/kotlin`); use Robolectric for
  Android-dependent code.
- Keep comments for the *why*; do not narrate the code.
- Versions live only in `gradle/libs.versions.toml`.

## Gotchas

- `compileSdk` is 37.2 because GeckoView declares it; the build fails with a clear message
  when an AAR needs more. Install the platform with `sdkmanager "platforms;android-37.2"`.
- Kotlin must stay at or above the version GeckoView is compiled against (its POM's
  `kotlin-stdlib`). Check it when moving GeckoView.
- GeckoView allows one `GeckoRuntime` per process. Only `AppContainer` creates the engine,
  and the runtime starts lazily with the first session; never start it from a test.
- Never run Gradle's `connected*` or `install*` tasks: they act on every attached device, and
  connected tests uninstall Fetch Dev afterwards, with its tabs and settings. `dev.sh e2e` only
  assembles with Gradle and names its emulator in every adb command.
- App tests run under `TestFetchApplication`, whose container uses `FakeBrowserEngine` from
  `:core:engine`'s test fixtures, so Robolectric never loads GeckoView. `EngineSurface`
  shows an empty tagged box for a fake session.
- Debug APKs contain only 64-bit native libraries. `-Pfetch.abi=<abi>` packages a single ABI
  in any variant and turns release ABI splits off; `dev.sh android` passes the device's, so a
  32-bit device works there, while a hand-run build for one needs `-Pfetch.abi=armeabi-v7a`.
- Debug APKs store native libraries and dex compressed, for faster installs; release APKs
  keep them uncompressed, so the installed app holds one copy (ADR 0005). Keep `omni.ja`
  stored in both: GeckoView reads it in place.
- `devRelease` is signed with the debug key for `dev.sh android --static`; `previewRelease`
  and `stableRelease` stay unsigned outside the release workflow (ADR 0005). Never put a
  signing config on the release build type: it would override the flavors'.
- Read a `WebResponse.body` in blocks: its single-byte `read()` does not return a byte. Neither
  closing it nor an interrupt ends a read already waiting (`READ_TIMEOUT_MS`, five minutes at most), so never wait for one to
  cancel (`FetchDownloadManager.copy`).
- The Android SDK packages are installed in `ci.yml`, `e2e.yml`, `release.yml`, `geckoview-bump.yml`
  and `darkreader-bump.yml`; move all five with `compileSdk` or the build tools.
- Launcher icons in `app/src/main/res` are generated; `check` refuses hand edits, and copies in a
  channel's source set, which would override them. Change `branding/` (the owner's package) and
  run `./scripts/dev.sh icons`.
- Files in `assets/extensions/darkpages/darkreader` are Dark Reader's, unmodified and pinned by
  hash in `scripts/tests/test_dark_pages.py`. That engine replaces `runtime.sendMessage` for
  content scripts; use `bridge.js`'s copies beside it.
- Never rename or remove the manifest's `*Icon` aliases: Android remembers which is enabled by
  name, so an installed app could lose its launcher entry.
- Room schema changes need a version bump, a migration and the regenerated JSON in
  `core/data/schemas`.
- Never install a debug build under the stable or preview application ID: the installer
  would remove that app and its data. `dev.sh android` always installs Fetch Dev.

## Shipping and operating

Releases are on: `RELEASES_ENABLED` is `true` and the signing secrets are configured, so the tag,
promote and release workflows really publish, and installed preview and stable apps offer what
they publish as an update ([ADR 0005](docs/decisions/0005-release-pipeline-and-self-updater.md)).
[GitHub Releases](https://github.com/iiloni/fetch/releases) (`gh release list`) shows what is out
on each channel; [docs/releases.md](docs/releases.md) describes the pipeline and fixes the asset
names and `fetch-release.json` the self-updater reads. Publishing anything, pushing tags, running
the tag or promote workflows, creating repository secrets or variables and changing repository
settings each require specific owner approval. Collect credentials only through private secret
entry, never chat; never commit signing keys. `./scripts/release.sh` only tags locally and prints
changelogs; pushing a tag publishes.
