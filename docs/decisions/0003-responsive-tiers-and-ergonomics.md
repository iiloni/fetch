# 0003: Responsive tiers and ergonomics

Status: accepted (2026-12-20)

## Context

The same session moves between a phone-shaped cover screen and a near-square inner screen
every time a Galaxy Z Fold 7 opens, and a Galaxy Tab S8+ is wide in both orientations.
Material's three window size classes produce layouts that differ in more places than a
browser needs, and width alone misclassifies a landscape phone or a half-open foldable.

## Decisions

**Two tiers, Compact and Expanded.** Compact is the floating bottom pill, or a card with a row of buttons under the address; Expanded is a
single bottom row with a detached URL pill and an inline tab strip, or both on one card
([spec](../spec.md)).
There is no medium layout.

**The tier is computed from width, height, aspect ratio and the fold.** A pure function in
the app takes the window size in dp and the `FoldingFeature` list from Jetpack
WindowManager. The thresholds **(default)**: Expanded when the window is at least 600 dp
wide **and** 480 dp tall **and** either its aspect ratio (long side over short side) is at
most 1.7 or its short side is at least 600 dp (Android's `sw600dp`: never a phone, so a 16:9
desktop or freeform window stays Expanded). A vertical `FoldingFeature` (the device flat or
half-open in book posture) also expands a window at least 480 dp tall and 520 dp wide,
which keeps the inner screen Expanded at a large display size but leaves the larger side of
an uneven split-screen, which the fold also crosses, Compact. Everything else is Compact,
which keeps a landscape phone, a split-screen column and any window under 480 dp tall on
the bottom pill. The function has unit tests for each target device's screens, their
split-screen windows and each boundary.

**Fold and unfold never recreate the activity.** `MainActivity` handles size, layout,
density, orientation and color mode changes itself (`android:configChanges` in the
manifest; the Fold's two screens can differ in each), so the GeckoSession, its surface and
the page keep running; the Compose layout morphs between tiers on the bar spring, keeping
what the chrome shows (an address being typed, a search in the page, an open sheet or the
tab switcher). Browser state lives above the activity (in `AppContainer`-scoped holders),
so a real recreation (process death) restores it too.

**Bottom-anchored, thumb-first.** All primary controls sit at the bottom in both tiers. The
Expanded URL pill's side is a setting (`UrlPillSide`, Right by default) so either hand
reaches it on a tablet. The address field it opens into is wider and centers in the row,
since the strip steps aside while it is open. `BarPosition` exists from the start, but v1 only lays out `Bottom`.

**Scroll collapse is a strategy, not a flag.** `CollapseStrategy` (`Center`, `Side`,
`Hide`) is read by the bar; `Side` uses the same handedness as the URL pill side. How the bar
comes back is a separate boolean, `expandOnlyOnTap`: it applies to `Center` and `Side` alike,
and keeping it apart from the strategy leaves every stored strategy valid. With it on, an upward
scroll never expands the bar; a tap, the top of the page or the page's own request does. `Hide`
ignores it, since a hidden bar leaves nothing to tap.

**The Expanded bar can be a card of two rows instead.** Some prefer the full address, and more buttons
beside it, to the page's bottom 52 dp, so `ExpandedBarStyle` offers the tab strip over a full-width address row; one row stays the default.
It is one more content of the same morphing pill (`PillContent.Card`), not a second bar: editing, find
and collapse, the switcher's dock (`BarAnchor` holds the whole card) and the menu work as they did, and the
strip is laid bare on the card's glass. The swipe up is claimed on the card ahead of the strip's list, and yields to a
tab lifted out of it. The address is in a field like the one on the phone's card (below), and the card is as tall and as round. But its buttons
stand outside that field, on the glass, as the owner chose for this card (FET-223); on the phone's they are in it. What depends on the bar's height (the engine's toolbar height, the
Back / Forward pill, the ad blocker banner, the new tab page) takes it from `barHeight(form)`.

**The Compact bar can be a card of two rows too, and that is another choice.** On a phone the second row is for buttons, not tabs,
so "two rows" means something else there and suits other people: `CompactBarStyle` is stored apart from
`ExpandedBarStyle`, and a foldable keeps one of each. `BrowserSettings.barForm` gives the form of the bar (`BarForm`) for a tier and a
window, and everything downstream takes that form rather than a tier and a style. Five rules follow from the phone's size:

- The card (`PillContent.PhoneCard`) is as wide as the pill and 112 dp tall. With Back and Forward in its lower
  row it covers 136 dp of the page, less than the pill with its floating pill (140 dp).
- The address and the few buttons beside it are one field, told from the glass by its fill (`FetchColors.glassField`) and not by a line:
  an outline ran along the card's own edge. It keeps the pill's corners, 8 dp inside a card that is as much rounder (30 dp), and
  `BarCardShape` rounds the glass by its height, so it keeps pace with every morph. The fill is darker than the glass in the dark theme too, where
  a lighter one would leave an accent less than 3:1 over a white page.
- Only the full bar has two rows. Editing, find, the mini-pill and what a collapsed bar comes back for are the one pill, so nothing
  that uses the address's place has a second version.
- A window under 480 dp tall gets the pill (`isRoomForTwoRows`), without changing the setting. That is the height
  the Expanded tier asks for as well, for the same reason: the page comes first in a short window.
- The address's row is tied to the glass's top edge while it morphs, so the address does not jump between the rows.

**The user's buttons belong to a form of the bar, not to the browser.** What suits a wide row would
leave a phone's pill no room for the host, so the pill, the row and the two cards (`BarForm`) each keep an
ordered list on either side of the address, and folding changes from one to the other. Only a list that
differs from the form's default is stored, by stable ids, and ids this version does not know are dropped as it is
read, so an action can be added or removed later. How many show is decided from the width at hand
(`buttonsThatFit`), keeping room for the lock and a host; the menu has every action whatever the bar shows, but Back and Forward, which float when off it
(ADR 0002), so none is ever in neither, and only the floating pill asks the bar what it
has (`BarAnchor.buttons`). The tab count and the menu button are entries of the
same list (`BarAction.isControl`), kept when room runs out; the menu cannot be removed, so a stored list
without it is an older or damaged one and gets its form's controls back, while one with it but without the
count is the user's choice. Bar and menu draw from one catalog
(`BrowserAction`). The phone's card has a third list, for the row under the address (`BarButtons.below`, null in every other form,
where it would mean nothing); it is stored in the same line after the id `row`, and is never empty, as a card without buttons
would be an empty row. **Revisit trigger:** gestures the user can choose, which would pick from the same catalog.

**Only a foldable is offered both bars to customize.** Android has no "is this a foldable" question, so
`LayoutTierPolicy.foldsBetweenTiers` infers it: open, from a reported fold on a screen that is Expanded; closed, when neither
is known, from the hinge sensor. That leaves out flip phones, but for one on its cover screen, which looks as a closed
book-style foldable does and is offered a bar it never shows.

**Back and Forward float by the thumb.** While the pill is browsing a page, in either tier, a
small glass pill with Back and Forward floats above the bar, part of it. In Compact it sits over
the pill's start, and a swipe up that lifts the pill lifts it too, so the pill never slides under
it. In Expanded it sits at the screen edge away from the URL pill, over the strip's far end. It
flies in from that
edge and back out past it, rather than shrinking with the pill as it collapses. A banner over the pill moves up above it, so the two never overlap. Back
takes system Back's steps in the tab (the page's history, then the opener tab or the app that
sent it). The engine is told the pill covers the bottom of the page, so fixed content there
stays above it. It steps aside with the pill (collapsed, editing, finding, fullscreen,
picture-in-picture, the page's keyboard) and while a menu, sheet or the switcher is open.

**Edge to edge, with every surface clear of what the system draws over it.** The window
draws behind the system bars from its first frame (transparent bars in the theme, then
`enableEdgeToEdge`), and each surface keeps clear of them through window insets: the bar,
the switcher's dock, menus, sheets and Settings through `safeDrawing`, which also lifts them
over the keyboard, and the page through `FetchTopSafeArea`. The page clears the status bar,
and in landscape whatever stands at its sides, a navigation bar's buttons or a camera
cutout (the Fold 7's cover screen, turned), with Fetch's background showing beside it, so
nothing hides the page's edge or takes its taps; at the bottom it runs under the bar,
which the engine is told covers it. In fullscreen and picture-in-picture the page takes the
whole screen. The tab switcher's hero flies from where the page sits, inside those insets.

**Expanded has the sheets at the side, in the same host.** Across a wide screen a sheet at the bottom hid the page and had
its rows far longer than their text. So `LibrarySheetHost` lays the menu's sheets out as a window at the URL pill's side
(`ui/window/SideWindow.kt`), as wide as a phone, which the lists are made for. It is one sheet with two
layouts, not two surfaces: a fold changes its modifiers alone, so its scroll position, folder and search are never saved
and restored. It does not use the link preview's `FloatingWindow`, which draws a page laid out once and scales it out of a
link; a list has to lay itself out for the keyboard, and has no link to come from. The page beside it takes no
input, since a tap there closes the window as it closes a sheet; to go on using the page with a list at hand, the window is
parked at the edge (`EdgePark`). It stays composed there, out of reach of focus and assistive technology, so that nothing it
shows needs saving, and `BrowserScreen` counts it as closed. Settings keeps the whole screen, with its list of pages
beside the open one. **Revisit trigger:** a wish to use the page and an open list at the same time.

**A window to use beside the page stands at the edge that leaves the page whole.** The dev console is read while the page is used, so
unlike a sheet it has no scrim and closes for no tap outside. On an upright phone that is the top: the bar, the thumb and most fields
are at the foot. Where the window is wider than tall, a phone on its side included, half of its height would leave no list at all, so there it is a side. `EdgeWindow` (`ui/window`) is
the frame, and knows nothing of what is in it: it stands at a `ScreenEdge`, is resized from its inner side, and parks over its edge through the same `EdgePark`
as the library's windows, which works along either axis. Resizing and parking are one drag, so pushing the foot past the smallest size
goes on to park it, and it comes back at the size from before. A fold only changes the edge. Its size is kept as a share of the room, one for the top and one for the sides. What needs its place
(fullscreen, the switcher, typing an address) sets it **aside**: it goes with its handle, is open all the while, and
comes back by itself. Parked at the top, the status bar has the window's glass all across, and its handle
hangs below that, one piece with it (`ParkShelf`). The handle first had the bar's own place, which cost the clock and icons, and put it where Android takes the first pull for its shade.
Then its glass alone went on up under the bar, which left the icons half on the page's color and half on the glass. The strip came down as the window's top went up over the bar, the
first few pixels of its way, which looked like a background that is suddenly there, and faded in over the whole of that way it still came from nowhere. Now it is the window's own foot, which
widens and stays behind over the bar as the rest goes on, and the icons suit the theme once it covers half of the bar. Floating tabs brought the second such
window, and [0008](0008-floating-tabs-and-edge-windows.md) decides who has the edge.

**Desktop and mobile sites follow the tier.** Expanded requests desktop sites and Compact
mobile ones, unless a per-site override (stored in Room) says otherwise. A tier change
applies to each tab's next navigation rather than reloading it, so a fold never costs the
user their page **(default)**.

**An open page keeps the engine's settings it was loaded with.** GeckoView has one user agent and one viewport mode for
a session, and uses both on the page showing: its scripts and requests have a new user agent at once, and the next
resize, which a fold brings, lays it out in the new viewport. So both change together, and only as the tab requests
another page (`LayoutMode`); moving within a page (`#part`, `pushState`, Back between those) changes neither, and a load
that comes to nothing, such as a download, gives them back. Two limits follow from there being one of each:

- They have to change as the request is sent, while the page before is still up. If the window is resized before the answer, that page is
  laid out in the new mode. It is nearly always about to go; if it stays, the next resize puts it right.
- GeckoView does not ask about a page that moves through its history by itself (`history.back()`) until the request is on its way.
  If that is the first load after a fold, it still has the layout from before, with the user agent to match, and the next one the new layout.

**The layout is chosen before a page is requested.** GeckoView asks about each navigation and
redirect (`onLoadRequest`) and holds the request until it is answered, so `BrowserController`
picks the destination's layout there and nothing loads twice. It does not ask about its history, so
Back and Forward look up the page they lead to first, passing over pages the user never touched as
Gecko does. Two details:

- Sites that send mobile and desktop visitors to different hosts (`m.` and `www.`) could bounce a
  tab for ever when only one has an override. Being sent on keeps the layout on another host of the
  same site, unless that host has its own choice, and changes it at most once. Sent on to another
  site and back, as by a checkout, each gets its own layout, for at most four changes. A link the
  user follows starts over (`SiteModeNavigation`).
- GeckoView's mobile mode is the absence of a user agent, and Gecko copies the last request's onto a
  redirected one. A redirect from a desktop site to a mobile one therefore names the mobile user
  agent outright, until the next navigation.

**Split view is the same pair on every screen, and its focused pane is the active tab.** Two tabs of the
same set can share the page area ([spec](../spec.md)). `BrowserTabsState` holds at most one pair per
set (`SplitPair`: the first tab, the second one and the first one's share), in memory only. The focused
pane simply *is* the active tab, so everything that acts on the active tab acts on the right pane
without knowing about split view, and "the other pane" is the only new idea.

Which way the panes lie, how small they may be and whether two fit is the window's (`SplitRoom`), not the tabs': side by side in the
Expanded tier and on a phone on its side, one above the other on a phone held upright. So a fold or a turn changes no tab, and
neither page reloads or leaves its view. The pair keeps the share the user gave it, and a window that cannot show it shows the nearest it can.
Without room for two, `hasRoomForTwo` is false: the pair waits, the focused tab is on screen alone, and the other counts as a
background tab. Split view first belonged to the Expanded tier and ended with a fold, which lost the pair to a
glance at the cover screen.

The tab under the bar is `stageTabId`, which what arranges the pages reads. What acts on a page reads
`activeTabId`. They part while a floating tab has the focus ([0008](0008-floating-tabs-and-edge-windows.md)).

**A page is laid out for where it rests, and only its picture moves.** A web page takes several
frames to lay itself out at a new width, so resizing its view on every frame of a drag would stutter
and flicker. A pane's view is measured once for the committed ratio, and everything in between (a tab
held over the page, the divider under the finger, the springs at the end) draws that view at another
place, scaled as a whole to cover it, never stretched, and cut to round corners. A blur hides the
difference, stronger the further the drawn width is from the one laid out for, and covers the frames
the page takes to settle into a new layout. Panes one above the other are never scaled or blurred: they keep their width, and with
it every line of the page, so a page hangs from its top and is cut off, or goes on in its own color until it is laid out
once more, as the divider is let go. The same holds for a lower pane that rises for the keyboard, over an upper one
that is not laid out again for it. Two more rules follow:

- The two pages keep the views they had. Moving a view to another parent leaves its surface empty
  until the engine draws again, so opening, swapping, resizing and closing a split view only change
  modifiers.
- Where nothing should be seen moving (a fold, a turn, reduced motion, picture-in-picture), the panes are in their new places in
  one frame. Without room for both, the page that leaves is never laid out for the new window.

A pane asks for the tier's layout, a desktop site, as the whole screen does. Choosing by the pane's
own width would mean reloading a page whenever a split view opens or its divider moves; the menu's
Desktop site is there for a site that is too small beside another **(default)**.

## Consequences

- A new screen is designed once per tier, never per size class.
- Thresholds are constants with tests; adjusting them for a new device is a small, safe
  change.
- A narrow pane shows a desktop site scaled down. **Revisit trigger:** if that is too small to read in
  daily use on the Fold 7, choose the layout of a pane's *next* navigation by its width, which still
  reloads nothing.
- **Revisit trigger:** if users regularly see the wrong tier on a real device, add
  hysteresis or the posture to the rule before adding a third tier.
