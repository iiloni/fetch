# 0002: Design system and glass

Status: accepted (2026-12-20)

## Context

Fetch should feel like a sibling of Catch, Throw and Bounce (warm neutrals, calm glass,
springy motion) while standing alone as a native Compose app with its own identity. A
browser's chrome sits over arbitrary page content, so its glass must stay legible over
anything, and the engine's rendering surface limits what can be blurred.

## Decisions

**Tokens live in `:core:design`.** `FetchPalette` holds raw colors; `FetchColors` holds the
semantic roles UI reads (`background`, `surface`, `content`, `contentMuted`, `accent`,
`onAccent`, `glassTint`, ...), with a light and a dark set. `FetchTheme` provides them and
maps them onto Material 3's color scheme, so Material components can be used where they fit
without bringing Material's look.

**Warm graphite neutrals, Royal Iris accent.** The neutrals are the companion apps' OKLCH
tokens converted to sRGB. The accent is the stable channel's Royal Iris: its mid stop
`#3E37BD` on light, with cream lettering, and `#9EA4FF` (OKLCH 0.75 0.13 280, the same hue
lifted) on dark, with graphite lettering. Every text pair clears 4.5:1 and primary text 7:1
on every surface it is used on. On glass over a web page, thick and fallback glass hold
that for every text role, and thin glass (the pill) carries primary text only, at 4.5:1 or
more over any page (see the glass decision below). `FetchColorsTest` enforces all of it,
compositing glass over black, white and the app background, and checks the Royal Iris stops
against `branding/`. Accent fills that carry meaning without text (the filled tab count, the active tab's
monogram, the load progress line) stand out 3:1 from the glass under them over any page
(WCAG 1.4.11), and the test checks that too. Channel colors (preview, dev) identify builds in
their icons only; the interface accent is the same on every channel. The v1 audit (FET-21)
found every pair clear with margin, so no shade moved: the dark scheme stays warm graphite
rather than black by default, which keeps glass and shadows readable and avoids OLED smear.

**Tab groups have six colors of their own** (`FetchColors.groups`: blue, teal, green, amber, rose and slate),
apart from the accents, which keep meaning "active" and "private". Each is a fill with one lettering color,
`onGroup`, at 4.5:1 or more, and stands out 3:1 from surfaces and from glass over any page, as it also marks
a group without text. A group is held together by a 14% wash of its color (`FetchGroupColors.tint`), thin enough
for `content` on it, though not for muted text; `FetchColorsTest` checks all of this in every scheme.

**Pure black is an option of the dark theme, not a third theme.** With it on, `fetchColors` picks
`BlackFetchColors` wherever Fetch is dark: a `#000000` background, with surfaces, borders and
private mode's background one step darker than the graphite's and as warm (or as iris). Text and
accents are the dark theme's own. A shadow does not show on black, so its glass is the elevated
shade with a stronger hairline and highlight. The same contrast tests cover it. The window's
background follows it, and so does the splash (`Theme.Fetch.Splash.Black`, and `.SystemBlack`,
black only at night), so a cold start does not flash graphite.

**The window before the first frame is the app's background.** `Theme.Fetch` paints the
window and the Android 12+ splash in the palette's paper (`fetch_paper`, light or dark with
the device), around the launched entry's adaptive icon, with transparent bars and icons to
suit, so the splash hands over to the first frame with no change of color. When the Theme
setting differs from the device's mode, `MainActivity` hands the system
`Theme.Fetch.Splash.Light` or `.Dark` (`SplashScreen.setSplashScreenTheme`, kept by the
system for the next cold start), holds the splash until the setting and the saved tabs are read
(at most 400 ms), and `FetchAppTheme` sets the window's background to the theme's. The app's own configuration
is not overridden: pages keep following the device's mode (spec: Settings).

**The app icon can be switched, and Fetch wears it inside too.** Every build carries the three
channels' icons and one launcher entry (`activity-alias`) for each. A build offers its own
channel's icon and those of the channels released after it (stable: Stable; preview: also Stable;
dev: all three), as Catch, Throw and Bounce do, and the enabled alias is the only record of the
choice. The new tab page's wordmark follows it. So does the splash: Android draws the launched
alias's icon by itself, but the application's when a launch names the activity (a notification,
recents), so when the two differ the splash theme handed to the system names the chosen icon
(`Theme.Fetch.Splash.*Icon`), and the icon that flies to the wordmark is always the wordmark's.
The application icon, which Android shows outside the launcher and no switch changes, is Stable's
on stable and preview, and Dev's on dev only.

**The splash becomes the first screen.** On the new tab page the splash's icon flies to the
wordmark's and turns into it (`SplashHandoff`, on `FetchMotion.emphasized`). The launcher
masks the splash's icon and the wordmark's is the brand's own tile, so the two are never the
same drawing: both make one flight, the wordmark's growing solid under the splash's before that
one fades, and its corners opening from a circle, the roundest mask, to the tile's own. The
lettering waits until the icon has passed. Over a page or Settings, and with reduced motion, the
splash fades. A page opening in a new session is covered until the engine's first contentful
paint, by the tab's last picture when it was taken in the same layout and by the app's
background otherwise, with a loader once that takes longer than a moment. The picture is at most 480 px wide, and stretched
over the screen it looked like the page gone bad, so it is blurred beyond recognition (FET-245): once, as a small bitmap,
rather than by the live layer, which some devices and a setting do without. GeckoView's own `coverUntilFirstPaint` is not used: it can only paint a
color, and a `TextureView` ignores part of it.

**A page given more room shows its own background there, not a cover.** After a fold, a turn or in a
split screen the engine first draws the page as it was laid out before, and clears the rest of its
surface, to white by default (FET-128). A cover would hide a page that is there and make every fold
blink, so the engine is told to clear to the page's background, read back just before the surface
grows.

**A tab switch hands one live page over to the next.** Each session is shown by a view of its
own, whose surface is empty until the engine's first frame in it, for a loaded tab too, which
flashed the background on every switch. So the last tab's view stays up, untouchable, until the
new surface has the page, and the new page then fades in over it on `quick` (`PageStack`). The
live view needs no capture and stays sharp, where the tab's 480 px picture would not. A frame
alone does not prove the page is there, since the engine also sends blank ones, so a surface
counts once it is not one flat color, or half a second later for a page that is. After 300 ms,
or at once for a page still to load that has a picture, the tab's cover stands in rather than
holding the old page any longer. The fade has no slide: page-sized text moving under a fade
shimmers, and direction is left to gestures. With reduced motion the page is replaced at once,
still only when the new one is there.

**A swipe between tabs slides the pages; it does not blur them.** Swiping the pill sideways moves
the open page and its neighbor with the finger (`PageSlide`). Every page has a slot
on one strip and only the strip's position moves, so letting go, springing back and catching the
strip again on its way change where it is heading and never make it jump. It lands on `pane`,
started at the finger's speed but never fast enough to swing past the page. The page leaving is
live. The one coming in wears a face (`PageFace`): the tab's last picture, a stand-in with its
site's icon, or the new tab page itself. Opening its own surface during the drag would build a
`GeckoView` on the drag's first frames and wake a tab the user may not go to, so the page is
attached when the finger lets go, and the face fades once the page is in place and drawn. Until
then the status bar's fill slides with its own page, the face carries its page's color or its
picture's, and from halfway the system bars' icons and the bottom edge's color go over to the
page coming in. Between their places the pages draw back to 97% and round their corners
(`Modifier.slidingPage`), all the way once a fifth of a page from the nearest place and in step with
the strip, so they read as two cards passing. Edge to edge and square, the gap was a hard line of a
third color down the whole screen. The scale is slight on purpose: any smaller and the pages' top
edge would run through the status bar's icons, which keep the color that suits the page.

A blur was built twice and dropped, first of both pages as a whole and then as a band crossing them
with the finger. The first put the whole screen out of focus on every swipe and drew under half as
many frames on a software-rendered emulator, and neither showed where the swipe was going as plainly
as the slide. One motion needs no setting.

The pill stays put and the addresses slide through it (`AddressSlide`), read off
the same strip. It used to go with the finger, and then had to come back as the next tab's, which
showed as a jump at the very moment the swipe was let go.
Reduced motion and a `SurfaceView`, which cannot move with the layers around it, replace
the page as any other switch does.

**A swipe through the history brings in an arrow, not a page.** When the user has the same swipe go back
and forward (`SideSwipe.History`), there is no picture of the page to come, and a neighboring tab's would be a
lie. The open page answers as it does system Back (`Modifier.pageBack`), but linearly with the finger, and an
arrow on glass comes in from the edge it leaves (`HistorySwipeCue`). The accent marks the point where letting go commits.

**Glass is Haze over a `TextureView`, tint over a `SurfaceView`.** The bar, sheets and tab
switcher blur the page behind them with Haze (`hazeBlur` from `haze-blur`) when GeckoView
renders through `BACKEND_TEXTURE_VIEW`, whose frames are part of the view hierarchy. With
`BACKEND_SURFACE_VIEW`, whose frames Compose cannot sample, the same surfaces fall back to
`glassFallbackTint`, a crisp, nearly opaque fill, never a fake blur. The engine adapter
reports which backend is in use and the screen sets `LocalFetchGlassBlurEnabled`; the glass
modifier picks the treatment (`FetchGlassMode`: Blur, Tint, or Solid under reduced
transparency). Every mode keeps the same hairline border, 1 dp top specular highlight and
soft drop shadow, which `softShadow` blurs straight onto the canvas: Compose's `dropShadow`
renders into a bitmap too small for a shadow drawn in by a negative spread, which cut it off
in a straight line. Thin glass (`fetchGlass`: the pill, the tab strip, the card of both) keeps primary text
legible over any page; thick glass (`fetchGlassThick`: menus, popovers, sheets) and the
fallback keep every text role legible over any page. Legibility never depends on the blur.
Glass ends in a layout step of its own, so its fill, highlight and border always draw in a
layer the glass owns. Without it, a container that adds and removes layout modifiers around
it (`AnimatedContent`'s size clip, under the morphing pill) moved the glass into another
layer without redrawing it, and the pill lost its glass after every morph (FET-23).

**A `TextureView` gets a `SurfaceView`'s lifecycle.** Android keeps a `TextureView`'s
`SurfaceTexture` while the window is hidden and drops only the layer drawing it, so the engine never
paused, and GeckoView handed it the surface again on every frame shown instead. That repainted even a
still page without end, and after a trip to the home screen it could leave a black frame up until
the page was scrolled. `TextureSurface` takes the surface from the engine as the window is hidden and
gives it back as a new one when it is shown, does not pass frames on to GeckoView, and renews the
surface when the engine asks (its GPU process died) or the page's process died and its session was
opened again. The page's cover stands in from then until the page is drawn. Unlike with a
`SurfaceView`, the page is not told it is hidden, so its media plays on behind other apps. Check this
again when moving GeckoView: it wraps the listener GeckoView sets on its view.

**A site may tint the glass, as a wash over it.** With Site tint on (off by default), glass over a
regular tab's page takes a hint of the color at the very top of the page, which the status bar
already reads. Only the hue comes through: `fetchSiteWash` gives every hue the same faint chroma, a
lightness close to the glass's own and at most 40% cover, less for a paler page and none for a
white, black or grey one. A wash as light as the glass cannot take contrast from its text, and
`FetchSiteWashTest` holds every text role to the usual ratios over all hues, black and white pages
and the three schemes, partway through a fade too. The wash is not part of the Haze styles: Haze
compares them by identity, so a style per color would reset every glass surface on every step of a
fade. Glass draws it over its own fill from a state read only while drawing
(`LocalFetchGlassWash`), so a change redraws the glass and recomposes nothing, and a color that would
look the same is ignored. The color comes from the top of the page rather than from where it is
scrolled, so scrolling does not shift it, and a tab keeps its last one until the next page has been
read. The browser screen provides one wash for all its glass, so the pill, the menu growing out of it and
the switcher's dock it turns into always match; it fades out for private tabs, the new tab page and
the switcher.

**The page stays clear of the status bar, which takes the page's own colors.** The page starts below the status bar (`FetchTopSafeArea`), so its top is
always in full view, and `FetchStatusBarEdge` fills the status bar as if the page ran on up
under it. At the very top of the page nothing of it is under the status bar, so the status
bar is the page's own background color, flat: `EngineSession.samplePageEdgeColors` reads thin
strips along the top and bottom of the page straight from the view GeckoView renders into
(`TextureView.getBitmap` scaled down, or `PixelCopy` of a `SurfaceView`), and
`pageBackgroundColor` takes each one's most common shade, so text and icons drop out. They are
read once the page settles, wherever it is scrolled to, and again a second later for what paints
late, and every 150 ms while it moves, so few frames wait for a readback; each tab keeps its page's colors,
so coming back to the top or to the tab shows them at once. The system bars' icons turn
dark over a light color and light over a dark one, by the luminance (0.179) at which black
and white contrast equally, at any scroll position; over Fetch's own screens they follow the
theme. As the page's content scrolls up under the status bar, glass
fades in over the color, following the scroll over the status bar's height:
`FetchTopSafeArea` records the page into a `FetchPageEdge` as it draws, and the edge draws
that recording again, mirrored up from the page's top edge so whatever color is there
continues without a seam, blurred by 32 dp so text and pictures become color alone, and
feathered out over the first 12 dp of the page so there is no hard line. Under the parked dev console's glass, which
has an edge of its own there, the feather draws back as that comes down. The theme does not tint
it: under `glassTint`, a dark theme laid brown bands over a white page. Instead the page's own
background veils it at 80%: bare, a bold button nearing the top poured its color down the status
bar, mirrored, against the scroll. That background is read from the sides of the top 32 dp of
the page (`pageSideColor`), which buttons and pictures keep clear of while headers and banners
reach them, and the veil fades from one to the next. A
recording holds drawing commands, not pixels, so the glass follows every frame of the page
with nothing read back; the veil and the icons follow within a moment. Two
earlier tries failed on a device: stretching the page's top pixel row up drew its text as
streaks, and a color sampled from the page as it scrolled lagged behind it. Until a page's
color is known the status bar is glass. Redrawing the page needs a page Compose can draw, as
a live blur does: over a `SurfaceView`, or with live blur off, the glass is that
background alone, as opaque as `glassFallbackTint` and feathered alike, and under reduced
transparency it is that color, opaque, with a crisp edge (the theme's own until it is known). The safe area reads the system bars' insets ignoring their visibility, so
the page keeps its size while the bars animate. In fullscreen and picture-in-picture the
page takes the whole screen, and Fetch's new tab page paints its own background under the
status bar.

**The page scrolls under feathered glass at the foot of the full bar.** While the bar is browsing
a loaded page, in either tier, `BarEdge` blurs a band of the page (`fetchPageBottomEdge`) across
the bottom of the window, in the page's own colors with no tint, as the status bar does (Settings'
edges, over Fetch's own background, keep the theme's glass): solid along the edge, covering the space below
the bar, then easing out until it is clear halfway up the bar, so there is no hard line and the
page above the bar stays as it is. (A first version reached 32 dp above the bar's margin and took
too much of the page.) It belongs to the full bar, so it fades out on `quick` as the bar collapses
to the mini-pill or hides, and shows for no other state: not while editing or finding, with the
page's keyboard up, in fullscreen or picture-in-picture, under the tab switcher or Settings, nor
over the new tab page, which has nothing scrolling under the bar. The menu and sheets leave it, as
they leave the bar. It is drawn between the page and the bar, outside what glass blurs, so the
pill, the strip and the band each blur the page itself and never one another's glass. It takes no
touches. Without a live blur it is the color last read at the bottom of the page, nearly opaque and
feathered alike; under reduced transparency it is that color, solid, ending crisp at the same
height. Until that color is known it draws nothing.

**Type: Figtree and Bricolage Grotesque.** Figtree for interface text, Bricolage Grotesque
for display text (the new tab page, empty states, sheet titles). Both are OFL-licensed and
bundled as static font resources in `:core:design`, with their licenses in
`THIRD_PARTY_LICENSES/`, never fetched at runtime. `FetchTypography` names styles for where
they are used (address, tab title, caption, ...) and maps them onto Material 3's roles.

**The new tab page shows the stacked wordmark.** It follows the companion apps' lockup: the
app icon in use with "Fetch" under it, 1.5 icon widths wide and 0.1875 below. The icon
(`ic_brand`) is generated from `branding/`'s small tier with the launcher icons. The lettering
(`fetch_lettering`) is a frozen Manrope ExtraBold outline, the typeface the brand spec names,
tinted `content`; `branding/` has no lettering yet, and this should come from it once it does.
Manrope is not bundled and sets no interface text.

**Motion is springs from one place.** `FetchMotion` defines the springs for bar morphs,
sheets, menus, quick state changes and critically damped panes.
Components take them from `FetchTheme.motion`, never their own `tween`s, so interruptions
retarget smoothly and the app moves as one system. The eased curves are for transitions no
gesture drives and a spring must not overshoot: `emphasized`, and `zoom` for the tab switcher's
zoom out of a tab and back and for a new tab's page growing out of the pill or the switcher's New
tab button, which must keep moving to their last frame rather than crawl through
a spring's tail. With reduced motion a new tab's page only fades in. Menus and popovers share one motion (`rememberFetchPopover`, `fetchPopover`):
they grow from nine tenths of their size out of the control that opened them, rising 8 dp into
place as they fade in, on the `menu` spring, whose one light bounce is over in about a third of
a second, and leave faster, without a bounce, on `quick`. They fade in a layer larger than the
glass by the reach of its shadow, since a fading layer is composited in a buffer of its own size
and would cut the shadow off at the edge. With reduced motion they only fade. A menu on its way
out takes no taps for its rows and lets none through to the page. A spring on a fraction that
carries something across the screen (the pill's side, the Back and Forward pill's flight, the load progress line) settles within
`FetchMotion.FRACTION_THRESHOLD` (`animateFractionAsState`):
Compose's default ends it with a jump of 1% of the distance, several pixels on a tablet, which
a 120 Hz screen shows as a hitch on the last frame. Reduced motion keeps each
spring's speed but removes its overshoot. Haptics follow the same rule: `FetchHaptics` plays
a small set of intents (`pillSnap`, `holdArm`, `tabSwitch`, `sheetOpen`, `confirm`, `reject`) by name.
They mark gestures and outcomes, not the chrome rearranging itself: the bar expanding, from a
scroll or a tap, is silent.

**The overflow menu is one level, read from the bar up.** It had grown to thirteen rows of equal weight. Three ways
to shorten it were weighed. Moving the per-site switches behind an entry of their own saves two rows, but makes each a tap
longer. Taking out what has a button on the bar made every setup, and either side of a fold, a menu of its own to learn. So
nothing is hidden and nothing leaves for being on the bar: `MenuGroup`s hold what acts on the same thing, and the menu
hangs from its bottom edge, on the bar, so a group's place depends only on those under it. What varies (the page's
actions) goes above what does not, and a menu too tall for the window starts at its end.

Its look comes from Throw's navigation drawer, by way of versions that did not hold up: all of it straight on the glass between
lines, where everything weighed the same, and every action on a tile of its own, where it did again, only heavier. What makes
the drawer clear is that each kind of thing has one form of its own. So here the page's icons have words (`menuActions`), switches share a
ground (`MenuBlock.Switches`, a `glassGroup` as the dev console's rows are, after the drawer's account and workspace), split view, a floating window and the two settings stand on the glass (`Icons`),
only the places are washed in color (`Tiles`), and the tab actions are icons alone (`menuTabActions`), which people know from the
bar and the switcher; holding one names it (`HoldTooltip`). The two lines part the rows of icons, which never scroll, from the rest. The switches' ground was
first a 14% wash of the group colors' slate, on which muted text and the accent fell under 4.5:1 over some pages. On the thinner one they
hold it (`FetchColorsTest`), so a switch's state is muted, as a second line is elsewhere, and its icon on the accent says that it is on.
A tap anywhere in the menu fades one wash (`glassPress`) in over the item's own shape, as in the drawer, with no ripple: 6% of ink, under
which text on the glass or in the group stays above 7:1 and muted text, for as long as the finger is down, at 3.9:1 or more. The menu provides it
as `LocalIndication`, so what is added to it has it too. The menu of the selected text stays a plain list (`MenuLayout.List`). **Revisit trigger:** a sixth icon in either row, or a
fourth place; then let the user hide or reorder entries rather than add a level.

**A sheet leaves the way it is swiped.** The sheets float clear of every edge, so up is as good a way
out as down (`SwipeAway`). A sheet follows the finger one to one, fading with the distance, and is
dismissed past a quarter of its height, at most 140 dp, or by a flick; `pillSnap` marks the point. A
gesture that has scrolled a list never goes on to move the sheet, so reaching the end of a list does
not close it, and only pulling again from there does. Letting go tells the host at once, which frees
the page, while the sheet finishes its way out on `sheet` from the finger's speed. The host's own
exit is left out then, as a second slide and fade would show as a hitch. Short of the threshold it
springs back on the same spring. A window at the side (ADR 0003) can also be pushed out over its side, which parks it (`EdgePark`)
rather than dismissing it. It goes and comes on `pane`, as an overshoot would pull its handle off the screen's edge, and
how far out it is is a share of the way, which holds across a fold. The handle comes out from under the window as a push begins,
and is joined to its edge from there on, so one motion takes both and no gap opens between them. The window is parked right
at the screen's edge, where it fades with its shadow over the last 8 dp. It keeps the system's Back gesture off its own height of the edge, where a pull starts;
Android allows 200 dp of that, one reason it is short. The lists' rows keep sideways drags from it
(`keepsSidewaysDrags`, in `libraryTile`), whether or not one has a use for them: a swipe that deletes in one list must not move another. It
comes in over 160 dp from its side as it fades in, and only fades with reduced motion.

**Settings goes back into the bar.** Its dock stands where the bar does, so a swipe that closes it (`SettingsSwipe`, on the
sheets' `SwipeAway`) leaves the dock there and takes only the page: off the browser as a rounded card with a new tab page's
hairline, held back to three quarters of the finger's way and at most 180 dp, as in Catch and Throw. Let go downward, the card
folds into the dock while the dock fades over the bar, a new tab's page in reverse. Upward it leaves over the top, since a card that
turned back toward the dock would go against the finger. Past the page's edges the dock has the live browser behind it, which its
glass does not blur, so it stands on a ground of its own while the card is off.

**A list on a sheet stands on tiles, over a dock.** Loose on the sheet's glass, rows took on whatever color
the page had behind them, and nothing held a group together. So each row of Bookmarks, History and Downloads is a
tile (`libraryTile`) of the app's `background`, 2 dp from the next, round (16 dp) at its group's own corners and nearly
square between tiles. It is opaque: text is held to its contrast on `background`, and the page's colors stay in the glass
around the list. A tile per row, rather than one card behind them, leaves an honest gap as a row goes,
and lets a swiped one pull away from the red tile that follows it.
Search, Back and Add stand in a dock at the foot (`LibraryDock`), as in the tab switcher and Settings, under the thumb and
just over the keyboard; seldom-used actions stay at the top, out of the way. The dock is glass without a live blur, which would
show the page through the sheet instead of the rows under it, and the rows are gone just inside its top (`dissolvingEdges`,
a mask, as a feather of tint would double the glass's own). The sheet's corners are 30 dp, concentric with the 22 dp pill
inset 8 dp.

**The dev console's rows are one group.** Its lists lie on the glass as the account and workspace do at the top of Throw's drawer: all rows on
one thin wash (`glassGroup`), parted by hairlines that stop short of its sides, and none with a ground of its own but the rounded
shape a press shows in. It first had one opaque slab of `background`, which read as paper stuck on the glass. The library's
tiles would have been the next step, but a log is one run of short lines, not groups of things to open, move and swipe away: a tile for each line
is a wall of boxes, and in a window this low they leave hardly any glass. What made tiles necessary there does not apply. The wash holds the rows together,
and the page's colors behind the text are bounded by the thick glass: `FetchColorsTest` holds every text role, and a warning's amber, to 4.5:1 on the wash
over any page and with any site's tint on the glass. On light the wash is therefore a warm grey rather than ink: it shades the white glass over a light page, more
than Throw's 4% of ink does, and hardly the glass over a black one, where muted text has no contrast to spare. On dark it is darker than the glass. It is also why an error is told by
its red text and its sign alone: red on a wash of red falls below that. A form lies in such groups too: a field is a row, name over text, with a `glassField` of its own only while it is typed in,
and its name is not muted then, as muted text is only sure to be read on the group itself. A tap shows as in the menu (`glassPress`), on a
selected tab or filter too; red, amber and green text stays at 3.9:1 or more under it. On a button filled with the accent that wash cannot be seen, so there it is 10% of the lettering's color (`accentPress`). The rest is the library's: its motion, its dissolving ends, the glass of its dock.

Going into a folder slides 56 dp and fades (`LibraryPlaces`), on `pane` and `quick`: enough to tell in from out without a
screenful of text crossing another. What leaves takes no more taps and is gone for TalkBack at once. Tiles make room on `pane`,
since tiles that overshot would run into each other.

**Back is previewed by the surface it is for.** Every step of Back goes through one handler per
layer (`BackStepHandler`, over `PredictiveBackHandler`), whose `BackPreview` is how far the gesture
has got, on Material's decelerating curve: surfaces answer the first move and then hold back. A
gesture called off springs back on `quick`. One that goes through leaves the preview where it is, so
the surface's own exit goes on from there rather than starting over; and one whose surface has gone
meanwhile (a sheet swiped away under it) does nothing, as nothing else was shown. Sheets shrink to
92% toward the bottom edge, or their side's, and menus go back to where they grew from (`rememberFetchPopover`'s
`back`). Neither fades meanwhile: held halfway, the page's sharp text showed through theirs. The
switcher takes 40% of its zoom, which shows where it leads with the grid still in sight, and settles
on `pane` when called off; its selection's bar goes 40% of the way back into the dock. A page shifts by up to 24 dp and draws back into the card a swipe between
tabs makes of it, or by 8 dp in a split view's pane, within the gap. With reduced motion nothing
moves: menus and sheets fade a little instead. Without a step the handler is off, so Android previews what is behind Fetch; `enableOnBackInvokedCallback` asks for that on
Android 13 to 15, where it is not the default for apps.

**A dragged page is held, not scrubbed.** Where a swipe up drags the page to all tabs (`SwitcherPull`), the finger could have run the switcher's
zoom like a slider, but the page would then slide out from under it, as its card is rarely where the finger is.
So the way up only says how far in the switcher is, `1 - e^(-up / 330 dp)`, which never runs out, and the page
is drawn as far off the zoom's own path as it takes for the grabbed point to stay under the finger. The other
cards share neither that offset nor the zoom: a grid that grows and swings with the finger is a lot of movement around something to aim
at. They have a short way of their own (`OtherCards`), by how far in the switcher is alone, and stand still well before the page is in. Without a
finger there is nothing to compete with, and the whole grid zooms with the page.
Let go, both the page's way and its offset go on from there on `pane`, at the finger's speed. The page is the
live one, recorded once more for the hero, since the 480 px picture shows its size when it is nearly full screen; the
picture takes over as it lands. A `SurfaceView` cannot be recorded, and shows the picture throughout. The first
frame of a drag has only the card the page goes to; the others follow two a frame, while the page still hides them. The page
starts to move when that is laid out, and catches up with the finger on `quick` rather than jumping to it.
The two pages of a split view are held as one: only the page under the finger is held by its point, and the other keeps its side and its
gap at the same scale. Each held by the finger on its own, they would drift apart or run into each other, as their shapes change by different
amounts on the way to their cards. There the grid never zooms, as it has no one page to zoom out of.
Of two tabs far apart only one has its card in sight. The other's page heads for its own card all the same, whose place the grid's plan has,
but only as far as the screen's edge: with a long list to cross at the same time it would be gone in a frame.

**A target is reached by the finger, and a flick never takes one.** On a phone held upright the upper half of the screen puts the dragged
page in split view (`DropTarget`). It is the finger that has to be there: the page shrinks around the finger and trails below it, so where the page is
says less about what is meant. A long flick crosses the middle as well, and was the way to all tabs first, so only a finger
slower than a flick is taken. The haptic, the glass and the smaller page come together, and the cards give way (35% and
24 dp down) to say that they are not what letting go leads to. The page then lands with its live picture, each edge with
what was left of its own way, and the cards that were behind it are the ones to choose from: nothing is replaced on the way.
Choosing is therefore a state of the switcher (`TabPicker`), not a screen of its own, drawn around the page, which stays
live and laid out as it was. The dock keeps its separate pieces for the same reason: New tab stands where it always does, and only what the
toggle's and Done's glass show changes. The one wide bar is for the several actions of a selection. **Revisit trigger:** a second target.

**Shapes are concentric.** `FetchRadii` gives the pill 22 dp and the controls inset inside it
18 dp and 16 dp, so nested curves share a center, and the tab count's 24 dp badge in its 48 dp
button 6 dp, a rounded square rather than a circle; menus, cards and the link preview are 16 dp, the menu's sheets 30 dp, controls 12 dp,
dialogs 24 dp, and nothing tappable is under 48 dp.

## Consequences

- A new color must be added as a semantic role with contrast coverage in the test, not used
  raw in a screen.
- The `SurfaceView` fallback must be designed as a first-class look, not a degraded one.
- **Revisit trigger:** if GeckoView's `TextureView` backend costs measurable battery or
  frame time on the target devices, default to `SurfaceView` and keep blur for sheets only.
