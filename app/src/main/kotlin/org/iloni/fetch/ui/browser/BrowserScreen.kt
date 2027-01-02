package org.iloni.fetch.ui.browser

import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.iloni.fetch.R
import org.iloni.fetch.appContainer
import org.iloni.fetch.appicon.AppIcons
import org.iloni.fetch.browser.AppLinkRequest
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.browser.GoogleTranslate
import org.iloni.fetch.browser.LinkPeek
import org.iloni.fetch.browser.PeekPlace
import org.iloni.fetch.browser.ReopenPlace
import org.iloni.fetch.browser.ScreenSide
import org.iloni.fetch.browser.SplitPair
import org.iloni.fetch.browser.SplitSlot
import org.iloni.fetch.browser.TabBack
import org.iloni.fetch.browser.TabModel
import org.iloni.fetch.browser.adjacentTab
import org.iloni.fetch.browser.canFloat
import org.iloni.fetch.browser.leavesStage
import org.iloni.fetch.browser.splitOf
import org.iloni.fetch.core.data.settings.BarAction
import org.iloni.fetch.core.data.settings.BarForm
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.CollapseStrategy
import org.iloni.fetch.core.data.settings.CompactBarStyle
import org.iloni.fetch.core.data.settings.ExpandedBarStyle
import org.iloni.fetch.core.data.settings.FloatedPageChoice
import org.iloni.fetch.core.data.settings.LinkPreviewMode
import org.iloni.fetch.core.data.settings.PullDown
import org.iloni.fetch.core.data.settings.SettingsRepository
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.data.shortcuts.ShortcutRepository
import org.iloni.fetch.core.design.FetchGlassMode
import org.iloni.fetch.core.design.FetchHaptics
import org.iloni.fetch.core.design.FetchStatusBarEdge
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.LocalFetchGlassBlurEnabled
import org.iloni.fetch.core.design.LocalFetchGlassState
import org.iloni.fetch.core.design.LocalFetchGlassWash
import org.iloni.fetch.core.design.fetchGlassSource
import org.iloni.fetch.core.design.rememberFetchPageEdge
import org.iloni.fetch.core.design.rememberFetchPopover
import org.iloni.fetch.core.engine.EngineEvent
import org.iloni.fetch.core.engine.EngineFindState
import org.iloni.fetch.core.engine.EnginePermissionRequest
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.EngineSessionState
import org.iloni.fetch.core.engine.HistoryDirection
import org.iloni.fetch.core.engine.PageEdgeColors
import org.iloni.fetch.core.engine.PageSelection
import org.iloni.fetch.core.engine.RenderBackend
import org.iloni.fetch.downloads.FetchDownloadManager
import org.iloni.fetch.images.ImageActions
import org.iloni.fetch.media.MediaPlaybackTracker
import org.iloni.fetch.tier.LayoutTier
import org.iloni.fetch.tier.LayoutTierPolicy
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.BackPreviewSurface
import org.iloni.fetch.ui.BackStep
import org.iloni.fetch.ui.BackStepHandler
import org.iloni.fetch.ui.DismissScrim
import org.iloni.fetch.ui.HoldTooltip
import org.iloni.fetch.ui.HoldTooltipState
import org.iloni.fetch.ui.LocalFavicons
import org.iloni.fetch.ui.RecentsCover
import org.iloni.fetch.ui.bar.AddressLabel
import org.iloni.fetch.ui.bar.AddressSlide
import org.iloni.fetch.ui.bar.AddressStandIn
import org.iloni.fetch.ui.bar.AddressSuggestions
import org.iloni.fetch.ui.bar.BarActions
import org.iloni.fetch.ui.bar.BarActivities
import org.iloni.fetch.ui.bar.BarAnchor
import org.iloni.fetch.ui.bar.BarCollapse
import org.iloni.fetch.ui.bar.BarEdge
import org.iloni.fetch.ui.bar.BarMode
import org.iloni.fetch.ui.bar.BrowserBar
import org.iloni.fetch.ui.bar.FindChrome
import org.iloni.fetch.ui.bar.GestureAction
import org.iloni.fetch.ui.bar.NavigationChrome
import org.iloni.fetch.ui.bar.PageChrome
import org.iloni.fetch.ui.bar.PageSecurity
import org.iloni.fetch.ui.bar.ParkedChrome
import org.iloni.fetch.ui.bar.ReopenChrome
import org.iloni.fetch.ui.bar.ScrollCollapsePolicy
import org.iloni.fetch.ui.bar.SelectionActions
import org.iloni.fetch.ui.bar.StripTabMenu
import org.iloni.fetch.ui.bar.StripTabMenuState
import org.iloni.fetch.ui.bar.TabStripGroup
import org.iloni.fetch.ui.bar.TabStripItem
import org.iloni.fetch.ui.bar.ToTopChrome
import org.iloni.fetch.ui.bar.TranslationOfferChrome
import org.iloni.fetch.ui.bar.WindowChrome
import org.iloni.fetch.ui.bar.addressLabel
import org.iloni.fetch.ui.bar.addressStandIn
import org.iloni.fetch.ui.bar.barEdgeVisible
import org.iloni.fetch.ui.bar.barForm
import org.iloni.fetch.ui.bar.barHeight
import org.iloni.fetch.ui.bar.barMode
import org.iloni.fetch.ui.bar.isRoomForTwoRows
import org.iloni.fetch.ui.bar.navigationPillVisible
import org.iloni.fetch.ui.devconsole.DevConsoleHost
import org.iloni.fetch.ui.devconsole.DevConsolePage
import org.iloni.fetch.ui.devconsole.devConsoleMenuItem
import org.iloni.fetch.ui.devconsole.rememberDevConsole
import org.iloni.fetch.ui.downloads.DownloadNotices
import org.iloni.fetch.ui.downloads.RunDownloadNotices
import org.iloni.fetch.ui.extensions.AdBlockerBanner
import org.iloni.fetch.ui.floating.FloatingTabActions
import org.iloni.fetch.ui.floating.FloatingTabFace
import org.iloni.fetch.ui.floating.FloatingTabHost
import org.iloni.fetch.ui.floating.FloatingTabWindow
import org.iloni.fetch.ui.floating.floatingEdge
import org.iloni.fetch.ui.floating.floatingSizing
import org.iloni.fetch.ui.floating.hasRoomToFloat
import org.iloni.fetch.ui.floating.isClearOf
import org.iloni.fetch.ui.floating.parkedHandles
import org.iloni.fetch.ui.floating.rememberDucksForKeyboard
import org.iloni.fetch.ui.floating.rememberFloatingTabWindow
import org.iloni.fetch.ui.floating.sideToOpenAt
import org.iloni.fetch.ui.floating.sideToRemember
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.library.LibraryRepositories
import org.iloni.fetch.ui.library.addMissing
import org.iloni.fetch.ui.library.displayUrl
import org.iloni.fetch.ui.library.rememberLibraryWriter
import org.iloni.fetch.ui.peek.ImageHandoverHost
import org.iloni.fetch.ui.peek.ImageMenuActions
import org.iloni.fetch.ui.peek.KeptPlace
import org.iloni.fetch.ui.peek.LinkMenu
import org.iloni.fetch.ui.peek.LinkMenuActions
import org.iloni.fetch.ui.peek.ParkedPeekActions
import org.iloni.fetch.ui.peek.ParkedPeekMenu
import org.iloni.fetch.ui.peek.PeekActions
import org.iloni.fetch.ui.peek.PeekDock
import org.iloni.fetch.ui.peek.PeekHandover
import org.iloni.fetch.ui.peek.PeekInSight
import org.iloni.fetch.ui.peek.PeekWindow
import org.iloni.fetch.ui.peek.copyLink
import org.iloni.fetch.ui.peek.parkedPeekItems
import org.iloni.fetch.ui.rememberBackPreview
import org.iloni.fetch.ui.rememberSettingsWriter
import org.iloni.fetch.ui.settings.SettingsPage
import org.iloni.fetch.ui.shareSheet
import org.iloni.fetch.ui.sites.ActiveSite
import org.iloni.fetch.ui.splash.SplashHandoff
import org.iloni.fetch.ui.split.PanePose
import org.iloni.fetch.ui.split.SplitActions
import org.iloni.fetch.ui.split.SplitAxis
import org.iloni.fetch.ui.split.SplitDivider
import org.iloni.fetch.ui.split.SplitDropZone
import org.iloni.fetch.ui.split.SplitView
import org.iloni.fetch.ui.split.TabDragLayer
import org.iloni.fetch.ui.split.TabDragTarget
import org.iloni.fetch.ui.split.rememberSplitRoom
import org.iloni.fetch.ui.split.rememberTabDrag
import org.iloni.fetch.ui.tabs.RunNewTabEntrance
import org.iloni.fetch.ui.tabs.SideTargets
import org.iloni.fetch.ui.tabs.TabCard
import org.iloni.fetch.ui.tabs.TabGroupDialog
import org.iloni.fetch.ui.tabs.TabPickPlace
import org.iloni.fetch.ui.tabs.TabSwitcherCallbacks
import org.iloni.fetch.ui.tabs.TabSwitcherHost
import org.iloni.fetch.ui.tabs.asTabPictures
import org.iloni.fetch.ui.tabs.newTabStage
import org.iloni.fetch.ui.tabs.rememberNewTabEntrance
import org.iloni.fetch.ui.tabs.rememberSwitcherPull
import org.iloni.fetch.ui.tabs.rememberTabPicker
import org.iloni.fetch.ui.tabs.rememberTabSelection
import org.iloni.fetch.ui.translate.GoogleFailureNotice
import org.iloni.fetch.ui.translate.TranslatablePage
import org.iloni.fetch.ui.translate.TranslationFailureNotice
import org.iloni.fetch.ui.translate.TranslationOfferMenu
import org.iloni.fetch.ui.translate.rememberIsTranslated
import org.iloni.fetch.ui.translate.rememberTranslatedPage
import org.iloni.fetch.ui.translate.rememberTranslationOffer
import org.iloni.fetch.ui.translate.translationOfferItems
import org.iloni.fetch.ui.window.EdgePark
import org.iloni.fetch.ui.window.PARK_HANDLE_DEPTH
import org.iloni.fetch.ui.window.edge
import org.iloni.fetch.ui.window.isUpright
import org.iloni.fetch.ui.window.sideWindowSide
import kotlin.math.roundToInt

/**
 * The browser: the page edge to edge, the bar floating over it in the window's tier, and the
 * menu, pull-to-refresh and back handling around them. State that must outlive the activity
 * lives in [controller]; what is here is the chrome's own state.
 *
 * [window] decides the tier (ADR 0003). A new [window] (a fold, a rotation, a resize in
 * multi-window) only changes the layout: the page, its scroll position, the address being
 * typed, a search in the page and any open sheet stay as they are, and no page reloads.
 * [renderBackend] is what pages draw through (ADR 0001). [appLauncher] starts links that
 * belong to other apps, and [onReturnToApp] leaves Fetch for the app that sent a tab's link
 * (both default to the activity's). The new tab page's icon ([appIcons]) and pinned
 * [shortcuts], and the menu's Bookmarks and History sheets ([library]), default to the app's.
 * [downloads] adds the menu's
 * Downloads sheet, and [onOpenSettings], which opens Settings on a page of it, the Settings row; without
 * them the rows are left out.
 * In [pictureInPicture] only the page shows. While [covered] by another full screen
 * (Settings), the browser keeps everything as it is but hides from accessibility services,
 * gives up the keyboard, focus and Back, lets the status bar's icons follow the theme and holds
 * back its ad blocker banner. The bar has controls for the media [media] follows and shows
 * the [downloads]' progress, and [downloadNotices] as they start and end.
 * [images] saves, copies and shares images held in a page. A cold start's [splash] is told when the first screen is settled,
 * and hands its icon to the new tab page's wordmark. [recentsCover] is told when private browsing shows.
 */
@Composable
fun BrowserScreen(
    controller: BrowserController,
    settings: SettingsRepository,
    window: WindowGeometry,
    modifier: Modifier = Modifier,
    renderBackend: RenderBackend = RenderBackend.Default,
    appLauncher: ExternalAppLauncher? = null,
    onReturnToApp: (() -> Unit)? = null,
    pictureInPicture: Boolean = false,
    appIcons: AppIcons = LocalContext.current.appContainer.appIcons,
    shortcuts: ShortcutRepository = LocalContext.current.appContainer.shortcuts,
    library: LibraryRepositories = LocalContext.current.appContainer.library,
    downloads: FetchDownloadManager? = null,
    downloadNotices: DownloadNotices? = null,
    media: MediaPlaybackTracker? = null,
    images: ImageActions = LocalContext.current.appContainer.images,
    onOpenSettings: ((SettingsPage) -> Unit)? = null,
    covered: Boolean = false,
    splash: SplashHandoff? = null,
    recentsCover: RecentsCover? = null,
) {
    val tabs by controller.tabs.collectAsStateWithLifecycle()
    val session by controller.session.collectAsStateWithLifecycle()
    val storedSettings by settings.settings.collectAsStateWithLifecycle(initialValue = null)
    val browserSettings = storedSettings ?: DEFAULT_SETTINGS
    val settingsWriter = rememberSettingsWriter(settings)
    val page by session.collectState()
    val findState by key(session) { (session?.findState ?: NoFind).collectAsStateWithLifecycle() }
    val selection by key(session) { (session?.selection ?: NoSelection).collectAsStateWithLifecycle() }
    val desktopSite by controller.desktopSite.collectAsStateWithLifecycle()
    val darkSite by controller.darkSite.collectAsStateWithLifecycle()
    val pairedSession by controller.pairedSession.collectAsStateWithLifecycle()
    val pairedPage by pairedSession.collectState()
    // The page under the bar, which has the focus but for a floating tab's window that was touched last.
    val stageSession by controller.stageSession.collectAsStateWithLifecycle()
    val stagePage by stageSession.collectState()
    val floatingSession by controller.floatingSession.collectAsStateWithLifecycle()
    val floatingPage by floatingSession.collectState()
    val windowHasFocus = tabs.activeTabId != tabs.stageTabId
    val linkMenu by controller.linkMenu.collectAsStateWithLifecycle()
    val openPeek by controller.peek.collectAsStateWithLifecycle()
    val peekInSight = remember { PeekInSight() }
    val peek = peekInSight.of(openPeek, mayStay = !pictureInPicture)
    val parkedPeek by controller.parkedPeek.collectAsStateWithLifecycle()
    val peekDock = remember { PeekDock() }
    // The parked preview whose pill was held, for its menu.
    var parkedMenu by remember { mutableStateOf<LinkPeek?>(null) }
    // The closed tab whose pill was held, for the choice of where it comes back.
    var reopenMenu by remember { mutableStateOf<String?>(null) }
    // The menu of the offer to translate the page.
    var offerMenuOpen by remember { mutableStateOf(false) }
    // The tab's pages that Back or Forward leads to, for the one that was held.
    val historyMenu = rememberHistoryMenuState()
    // The tab in the floating window that was a preview just now, for as long as that has yet to turn into the window.
    var floatedPeek by remember { mutableStateOf<String?>(null) }
    val appIcon by appIcons.current.collectAsStateWithLifecycle()
    val adBlocker by controller.extensions.adBlocker.collectAsStateWithLifecycle()

    val devConsole =
        rememberDevConsole(controller.devConsole, storedSettings?.isDevConsoleOn, session, isPrivate = tabs.isPrivate)

    val tier = LayoutTierPolicy.tier(window)
    // The small window of picture-in-picture is not a fold: the tabs come back to the tier they left.
    LaunchedEffect(controller, tier, pictureInPicture) { if (!pictureInPicture) controller.onTierChanged(tier) }

    val haptics = FetchTheme.haptics
    val screenWidth = LocalWindowInfo.current.containerSize.width
    val context = LocalContext.current
    val activity = LocalActivity.current
    val launcher = appLauncher ?: remember(context) { contextAppLauncher(context) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current

    val collapse = remember { BarCollapse() }
    val collapsePolicy by rememberUpdatedState(
        ScrollCollapsePolicy.of(browserSettings.collapseStrategy, browserSettings.expandOnlyOnTap),
    )
    var editing by rememberSaveable { mutableStateOf(false) }
    var editor by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
    // The tab the address is edited in and the text that editing began with, which is not typing yet.
    var editedTab by rememberSaveable { mutableStateOf<String?>(null) }
    var editedFrom by rememberSaveable { mutableStateOf("") }
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    var switcherOpen by rememberSaveable { mutableStateOf(false) }
    // Another one stands for another switcher: the last is gone at once, with all it was about to do.
    var switcherVisit by remember { mutableIntStateOf(0) }
    val tabSelection = rememberTabSelection()
    // The tab to go beside the page on screen is still to be chosen.
    val tabPicker = rememberTabPicker()
    val switcherShows = switcherOpen || tabPicker.isPicking
    // The group whose name and color are being changed, from its header in the switcher or its label.
    var editedGroup by remember { mutableStateOf<String?>(null) }
    var switcherShowsPrivate by rememberSaveable { mutableStateOf(false) }
    var librarySheet by rememberSaveable { mutableStateOf<LibrarySheet?>(null) }
    // Pushed to the screen's edge, where only its handle is left: the page and the bar are in use again.
    var sheetParked by rememberSaveable { mutableStateOf(false) }
    val sheetOpen = librarySheet != null && !sheetParked
    // Whether it opened for a search, and by a hold, whose haptic is enough. Not saved: it is open by then.
    var sheetSearches by remember { mutableStateOf(false) }
    var sheetHeld by remember { mutableStateOf(false) }
    // The menu opens from the pill, wherever the tier and side put it.
    val barAnchor = remember { BarAnchor() }
    val tooltips = remember { HoldTooltipState() }
    val newTab = rememberNewTabEntrance()
    // Find in page lives with the session's highlights, which do not outlive this screen, so
    // it is not saved: leaving the screen clears the search (below).
    var finding by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf(TextFieldValue()) }
    val mode = barMode(editing = editing, finding = finding, collapsed = collapse.collapsed)

    // The bar's controls of the media playing close for whatever else the user turns to.
    val mediaControls = rememberMediaControls(media, controller, showsPrivate = tabs.isPrivate)
    val hasSelection = selection != null
    LaunchedEffect(session, mode, hasSelection) { mediaControls.close() }
    var selectionMenuOpen by remember { mutableStateOf(false) }
    if (!hasSelection) selectionMenuOpen = false

    // The keyboard the page asked for takes the bar away; the bar's own keyboard does not.
    val density = LocalDensity.current
    val ime = WindowInsets.ime
    val imeVisible by remember(ime, density) { derivedStateOf { ime.getBottom(density) > 0 } }
    var imeFromBar by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        snapshotFlow { imeVisible }.collect { visible -> if (!visible) imeFromBar = false }
    }
    val barHidden = pictureInPicture || page.isFullScreen || (imeVisible && !editing && !finding && !imeFromBar)

    // The bar has the actions for text selected in the page, for as long as it is there to show them:
    // otherwise Android's own toolbar has. The user turning to something else ends the selection.
    val turnedAway =
        mode == BarMode.Editing || mode == BarMode.FindInPage || switcherShows || sheetOpen || covered ||
            peek != null
    val offersSelection = !barHidden && !turnedAway
    DisposableEffect(session, turnedAway, offersSelection) {
        // First, or Android's toolbar would take over what is about to go.
        if (turnedAway) session?.clearSelection()
        session?.setOffersSelectionActions(offersSelection)
        onDispose { }
    }
    // Another tab, or the other pane, has the bar: nothing is left selected behind it.
    DisposableEffect(session) {
        val left = session
        onDispose { left?.clearSelection() }
    }

    // The page takes the focus back from there, if it is what is in front.
    var focusReleases by remember { mutableIntStateOf(0) }

    fun releaseKeyboard() {
        focusManager.clearFocusQuietly(keyboard)
        focusReleases++
        // No soft keyboard came up for the bar (a hardware keyboard): the next one is the page's.
        if (!imeVisible) imeFromBar = false
    }

    fun startFinding() {
        findQuery = TextFieldValue()
        finding = true
        imeFromBar = true
        menuOpen = false
        collapse.expand()
    }

    // The search itself is cleared by the effect that follows [finding] and the session.
    fun stopFinding() {
        if (!finding) return
        finding = false
        releaseKeyboard()
    }

    // Highlights never outlive Find in page: closing it, switching tabs or leaving the screen
    // clears the search of the session it ran in.
    DisposableEffect(session, finding) {
        val searched = session.takeIf { finding }
        onDispose { searched?.clearFind() }
    }

    // The pages on screen as of the last change of page: one, or split view's two. A new tab page, which has no
    // session, goes by its tab.
    val inSight = remember { mutableSetOf<Any>() }
    // The page's scroll drives the collapse; collected here, not in composition, because it
    // changes every frame.
    LaunchedEffect(stageSession) {
        val current = stageSession
        val scrollY = current?.scroll?.value?.scrollY ?: 0
        // Moving between two panes is no new page: the bar stays as the user left it.
        val wasInSight = (current ?: tabs.stageTabId) in inSight
        if (wasInSight) collapse.movedTo(scrollY, collapsePolicy) else collapse.reset(scrollY)
        if (current == null) return@LaunchedEffect
        // The bar comes back quietly: no haptic, however it expands.
        launch {
            var placements = current.scroll.value.placements
            current.scroll.collect { scroll ->
                if (scroll.placements == placements) {
                    collapse.scrolledTo(scroll.scrollY, collapsePolicy)
                } else {
                    // A page put where it was left (reopened, gone back to) was not scrolled there.
                    placements = scroll.placements
                    collapse.placedAt(scroll.scrollY)
                }
            }
        }
        launch {
            current.events.collect { event ->
                if (event == EngineEvent.ShowToolbarRequested) collapse.requested()
            }
        }
    }
    val isFarDown = rememberIsFarDown(stageSession, screen = window.heightDp.roundToInt())
    // The window leaves it to the bar to say whose page it has.
    LaunchedEffect(windowHasFocus) {
        if (windowHasFocus && browserSettings.collapseStrategy == CollapseStrategy.Hide) collapse.expand()
    }

    LaunchedEffect(session) {
        val current = session
        // Find in page belongs to the tab it was opened in.
        stopFinding()
        if (current == null) return@LaunchedEffect
        // A new page ends Find in page: its highlights went with the old document. A load
        // starting catches reloads; an address change catches loads that overlap (one starting
        // while another runs) and script navigations. A fragment change stays on the document.
        launch {
            current.state
                .map { it.isLoading }
                .distinctUntilChanged()
                .drop(1)
                .collect { loading -> if (loading) stopFinding() }
        }
        launch {
            current.state
                .map { it.url.substringBefore('#') }
                .distinctUntilChanged()
                .drop(1)
                .collect { stopFinding() }
        }
    }

    // A swipe on the small bar keeps it small until its page has loaded, if there is anything to load.
    LaunchedEffect(stageSession, collapse.kept) {
        if (collapse.kept == 0) return@LaunchedEffect
        // A new tab page has no session, and is there already.
        stageSession?.let { loading ->
            withTimeoutOrNull(LOAD_START_MS) { loading.state.first { it.isLoading } }
            loading.state.first { !it.isLoading }
        }
        collapse.settled()
    }

    // After the effect above, which asks what was in sight before the change.
    LaunchedEffect(stageSession, pairedSession, floatingSession, tabs.stageTabId, tabs.split) {
        inSight.clear()
        inSight.addAll(
            listOfNotNull(stageSession ?: tabs.stageTabId, pairedSession ?: tabs.pairedTab?.id, floatingSession),
        )
    }

    // While the bar edits, the engine starts, so the first page loads sooner. Waiting for the
    // morph and a new tab's page to settle keeps the engine's start off their frames.
    LaunchedEffect(editing) {
        if (editing) {
            delay(ENGINE_WARM_UP_DELAY_MS)
            snapshotFlow { newTab.isRunning }.first { !it }
            controller.openSession()
        }
    }

    fun stopEditing() {
        editing = false
        collapse.expand()
        releaseKeyboard()
    }

    fun startEditing(text: String) {
        finding = false
        editor = TextFieldValue(text, TextRange(0, text.length))
        editedFrom = text
        editedTab = controller.tabs.value.activeTabId
        editing = true
        imeFromBar = true
        menuOpen = false
        switcherOpen = false
        if (!sheetParked) librarySheet = null
    }

    // An address belongs to the tab it was typed in: another one showing (a link from another
    // app) ends editing. Before the first tab opens there is none yet, and it takes the first.
    LaunchedEffect(editing, tabs.activeTabId) {
        // Read afresh: [tabs] can be a frame behind a tab that opened with the field ready.
        val active = controller.tabs.value.activeTabId
        if (!editing || active == null) return@LaunchedEffect
        if (editedTab == null) {
            editedTab = active
        } else if (editedTab != active) {
            stopEditing()
        }
    }

    // The address of the page whose offered translation the user took. It ends with that page, and with the sheet it opens.
    var offerTakenFor by remember { mutableStateOf<String?>(null) }
    if (offerTakenFor != null && (offerTakenFor != page.url || librarySheet != LibrarySheet.Translate)) {
        offerTakenFor = null
    }

    // The user has met Google's copy of the page at this address, or is about to: the page itself needs no offer in words any more.
    fun notOfferedAgain(url: String) =
        controller.translationOffers.made(GoogleTranslate.originalOf(url) ?: url, tabs.isPrivate)

    fun openSheet(
        sheet: LibrarySheet,
        search: Boolean = false,
        byHold: Boolean = false,
    ) {
        sheetSearches = search
        sheetHeld = byHold
        offerTakenFor = null
        librarySheet = sheet
        sheetParked = false
    }

    fun openSwitcher() {
        menuOpen = false
        stopFinding()
        switcherShowsPrivate = tabs.isPrivate
        switcherOpen = true
        controller.refreshActiveThumbnail()
    }

    // A new tab opens on its new tab page, with the address bar ready (spec: New tab page).
    // One that is open already is shown again rather than joined by another.
    fun openNewTab(
        isPrivate: Boolean,
        closing: Set<String> = emptySet(),
    ) {
        val before = controller.tabs.value
        val opened = controller.openNewTabPage(isPrivate, closing)
        // The switcher brings its own new tabs in; the others grow out of the pill, over the page
        // they leave, which the page stack keeps up meanwhile. A new tab page already showing is
        // the very same page: it stays where it is, rather than a copy sliding over it.
        val samePage =
            isPrivate == tabs.isPrivate && stagePage.isBlank && tabs.stageTab?.isBlank != false && tabs.split == null
        if (!switcherOpen && !before.isOnScreen(opened) && (newTab.isRunning || !samePage)) {
            newTab.beginFromBar(pill = barAnchor.bounds, tabId = opened)
        }
        startEditing("")
    }

    // In the other pane, ready for its address.
    fun openNewTabBeside(slot: SplitSlot = SplitSlot.Second) {
        val opened = controller.openTab(isPrivate = tabs.isPrivate, select = false)
        controller.openInSplit(opened, slot)
        startEditing("")
    }

    var floatingWindow: FloatingTabWindow? = null

    // On a large screen beside the tab shown last, as when the tab on screen is dragged to a side. On a phone, where a
    // page is half of all there is to see, beside the one chosen next.
    fun toggleSplitView() {
        val state = controller.tabs.value
        val stage = state.stageTabId ?: return
        menuOpen = false
        stopFinding()
        when {
            // What the button in its window does.
            windowHasFocus -> {
                haptics.confirm()
                floatingWindow?.let { controller.openInSplit(state.activeTabId ?: return, it.slot) }
            }

            state.split != null -> {
                controller.exitSplit()
            }

            tier == LayoutTier.Expanded -> {
                haptics.confirm()
                controller.openInSplit(stage, SplitSlot.First)
            }

            state.tabs.size > 1 -> {
                switcherShowsPrivate = state.isPrivate
                tabPicker.begin(stage)
            }

            else -> {
                openNewTabBeside()
            }
        }
    }

    /** Where a window stands that is opened without naming a side ([sideToOpenAt]). */
    fun sideToFloatAt(): ScreenSide {
        val pill =
            with(browserSettings) { sideWindowSide(expandedBarStyle, urlPillSide, barAnchor.menuButton, screenWidth) }
        return sideToOpenAt(browserSettings.floatingSide, tier, pill)
    }

    /**
     * Has the user choose what the page of [id] is to float over, where they are asked: on a phone, for a page that is alone
     * on its screen. False where there is nothing to choose.
     */
    fun chooseBehind(id: String): Boolean {
        val state = controller.tabs.value
        val asks = tier == LayoutTier.Compact && browserSettings.floatedPage == FloatedPageChoice.ChooseTab
        if (!asks || state.tabs.size < 2 || !state.leavesStage(id) || !state.canFloat(id)) return false
        switcherShowsPrivate = state.isPrivate
        tabPicker.begin(id, TabPickPlace.Behind, side = sideToFloatAt())
        return true
    }

    // The page on the stage, or the focused pane there, which stays on the side it has.
    fun floatPage() {
        val state = controller.tabs.value
        val id = state.stageTabId ?: return
        if (chooseBehind(id)) return
        val side =
            when (state.split?.slotOf(id)) {
                SplitSlot.First -> ScreenSide.Left
                SplitSlot.Second -> ScreenSide.Right
                null -> sideToFloatAt()
            }
        controller.floatTab(id, side)
    }

    // The page on screen into a window, or a floating tab's window in and out.
    fun toggleFloatingWindow() {
        val state = controller.tabs.value
        val floating = state.floating
        menuOpen = false
        stopFinding()
        when {
            floating == null -> {
                floatPage()
            }

            floating.isParked -> {
                controller.showFloating()
            }

            else -> {
                haptics.pillSnap()
                controller.parkFloating()
            }
        }
    }

    // A link for another app: a regular tab hands it over at once, a private one asks first.
    fun openApp(request: AppLinkRequest) {
        val opened = launcher.launch(request.link)
        if (!opened && request.link.fallbackUrl == null) {
            Toast.makeText(context, R.string.app_link_none, Toast.LENGTH_SHORT).show()
        }
        controller.finishAppLink(request, opened)
    }
    val pendingAppLink by controller.pendingAppLink.collectAsStateWithLifecycle()
    LaunchedEffect(pendingAppLink) {
        val request = pendingAppLink ?: return@LaunchedEffect
        if (!request.isPrivate) openApp(request)
    }

    val pull =
        rememberPullToRefresh(
            page = stageSession,
            // Fetch's own new tab page sits over a blank page: nothing to refresh.
            enabled = browserSettings.gestures.pullDown == PullDown.Refresh && !editing && !stagePage.isBlank,
            isLoading = stagePage.isLoading,
            onRefresh = { bypassCache -> controller.reload(bypassCache) },
        )
    val stageOpeningUrl = rememberOpeningUrl(tabs.stageTab, stageSession, stagePage)
    val floatingTab = tabs.floating?.let { tabs.find(it.tabId) }
    val floatingOpeningUrl = rememberOpeningUrl(floatingTab, floatingSession, floatingPage)
    val openingUrl = if (windowHasFocus) floatingOpeningUrl else stageOpeningUrl
    // Until saved tabs are back, the screen does not know yet whether a page is coming.
    val showNewTabPage = stagePage.isBlank && stageOpeningUrl == null && (tabs.isRestored || tabs.stageTab != null)
    val isOnNewTabPage = if (windowHasFocus) page.isBlank && openingUrl == null else showNewTabPage
    val switcherPull = rememberSwitcherPull()
    switcherPull.canRecord = renderBackend.supportsBackdropBlur && !FetchTheme.motion.reducedMotion
    // It has no picture to stand in for it, and one still coming in has its own way to go.
    val newTabPageFollows =
        showNewTabPage && tabs.stageTab != null && switcherPull.canRecord && !newTab.isRunning
    val pullToTabs =
        rememberPullToTabs(
            state = switcherPull,
            session = stageSession,
            layout = window,
            isBlank = stagePage.isBlank,
            // Only from the page at rest. Whether a swipe up does it is up to the user, and to the bar, which has it.
            enabled =
                (!stagePage.isBlank || newTabPageFollows) &&
                    (mode == BarMode.Browsing || mode == BarMode.Collapsed) && !barHidden && !hasSelection &&
                    !menuOpen && !switcherShows && !sheetOpen && !covered && linkMenu == null && peek == null,
            onStart = {
                switcherShowsPrivate = tabs.isPrivate
                // The page itself is what the finger holds, but where only its picture can be drawn.
                if (!switcherPull.canRecord) controller.refreshActiveThumbnail()
            },
            onOpen = ::openSwitcher,
            beside = pairedSession,
            onLand = {
                tabs.stageTabId?.let {
                    val target = switcherPull.lastTarget
                    // It is laid out anew for its pane, and stays as it was in hand until it is there.
                    if (target.side != null) switcherPull.freeze()
                    tabPicker.begin(
                        it,
                        target.place,
                        takesLast = target.floats && switcherPull.floatsOverLast,
                        // At the top it names none, which counts once the phone is turned or unfolded.
                        side = target.side ?: if (target.floats) sideToFloatAt() else ScreenSide.Left,
                    )
                }
            },
        )
    // By then the page has left the status bar to the switcher.
    val pulledFromTop by remember(switcherPull) {
        derivedStateOf { switcherPull.pageAway > PULLED_FROM_TOP }
    }

    val barForm = browserSettings.barForm(tier, window.isRoomForTwoRows)
    val barHeight = FetchTheme.spacing.barHeight(barForm)
    val splitView = remember { SplitView() }
    val windowRoom = rememberSplitRoom(tier, window, barHeight)
    // Picture-in-picture is no window to lay two panes out for: they stay as they were behind it.
    val splitRoom = if (pictureInPicture) splitView.room else windowRoom
    splitView.room = splitRoom
    LaunchedEffect(controller, splitRoom.fits, pictureInPicture) {
        if (!pictureInPicture) controller.onRoomForTwo(splitRoom.fits)
    }
    // For the new tab page and the page's blurred foot, which go with the bar as it grows and shrinks. Read there
    // alone, as it changes each frame. Starting over once the settings are read, it is there at once at launch.
    val barRoom =
        key(storedSettings != null) { animateDpAsState(barHeight, FetchTheme.motion.bar(), label = "barRoom") }
    // Back and Forward leave their own pill for the bar.
    // Until the bar says which have room, all of them: the engine should not hear of a pill that never comes.
    val buttonsOnBar = barAnchor.buttons(barForm) ?: browserSettings.barButtons(barForm)
    val navigationFloats = NAVIGATION.any { it !in buttonsOnBar }
    val pageKeyboard = rememberKeyboardHeight()
    val overKeyboard by remember(pageKeyboard) { derivedStateOf { pageKeyboard.value > 0 } }
    val focusedPane = tabs.stageTabId?.let { tabs.split?.slotOf(it) }

    fun isUnderBar(isFocused: Boolean): Boolean =
        splitRoom.axis == SplitAxis.Across || (stagePage.isFullScreen && isFocused) ||
            (if (isFocused) focusedPane else focusedPane?.opposite) != SplitSlot.First
    // Until the settings are read, pages keep the room they were opened with.
    val barIsKnown = storedSettings != null
    FollowPagePlace(
        view = splitView,
        barHeight = barHeight,
        navigationFloats = navigationFloats,
        isKnown = barIsKnown && !pictureInPicture,
        onPlace = controller::onPagePlace,
    )
    for (visible in setOfNotNull(stageSession, pairedSession, floatingSession).filter { barIsKnown }) {
        // Its own, so moving the focus between two panes tells neither page anything anew.
        key(visible) {
            ToolbarGeometry(
                session = visible,
                // The upper of two panes ends above the bar, and so does a window.
                isUnderBar = visible !== floatingSession && isUnderBar(visible === stageSession),
                barHeight = barHeight,
                navigationFloats = navigationFloats,
                mode = mode,
                strategy = browserSettings.collapseStrategy,
                hidden = barHidden,
                overKeyboard = overKeyboard && !editing,
                // As the bar's state has it, menus and sheets aside, so fixed content does not jump under them.
                navigation =
                    navigationFloats &&
                        navigationPillVisible(mode, hasPage = !page.isBlank, chromeAtRest = !barHidden),
            )
        }
    }
    FullScreenSystemBars(page.isFullScreen)
    val pictures = remember(controller) { controller.tabThumbnails.asTabPictures() }
    RunNewTabEntrance(newTab, showing = tabs.stageTabId.takeIf { showNewTabPage })
    // The tab switcher carries the page over itself, and a SurfaceView can be neither faded nor
    // stacked: the new page then shows at once, under its cover until it has drawn.
    var switcherWasOpen by remember { mutableStateOf(false) }
    SideEffect { switcherWasOpen = switcherOpen }
    val cutsPages =
        switcherOpen || switcherWasOpen || pictureInPicture || !renderBackend.supportsBackdropBlur
    val split = tabs.split?.takeIf { splitRoom.fits || pictureInPicture }
    val roomForBar = barHeight + FetchTheme.spacing.pillMargin * 2
    val floatingHasRoom = pictureInPicture || hasRoomToFloat(window, roomForBar)
    // Nothing is among the tabs before one is chosen, so whatever becomes of the page meanwhile simply ends it.
    val hasRoomToPick = if (tabPicker.place == TabPickPlace.Behind) floatingHasRoom else splitRoom.fits
    val canPick =
        tabs.stageTabId == tabPicker.pageTabId && split == null && hasRoomToPick && !covered && !pictureInPicture &&
            !stagePage.isFullScreen
    if (tabPicker.isPicking && !canPick) tabPicker.drop()
    tabPicker.isAbove = splitRoom.axis == SplitAxis.Down
    // The page is in its window by now, over the tab that comes up.
    val floatsOverPick = tabPicker.isShown && tabs.floating?.tabId == tabPicker.pageTabId
    splitView.drawnBackTo = tabPicker.slot
    splitView.drawnBack = if (tabPicker.isShown && !floatsOverPick) tabPicker::madeRoom else null
    // The upper half of a phone held upright is where a swipe up on the bar can take the page.
    val offersSplit =
        tier == LayoutTier.Compact && splitRoom.axis == SplitAxis.Down && splitRoom.fits && split == null &&
            tabs.activeTab != null
    switcherPull.splitHeight = if (offersSplit) splitView.area.height else 0f
    // Further up, a window for it. A new tab page has nothing to float.
    val offersFloat = offersSplit && floatingHasRoom && tabs.stageTabId?.let(tabs::canFloat) == true
    switcherPull.floatWidth = if (offersFloat) splitView.area.width else 0f
    // A large screen has them at its sides, as for a tab dragged out of the strip, and so has a phone on its side.
    val offersSides =
        (tier == LayoutTier.Expanded || splitRoom.axis == SplitAxis.Across) && split == null && tabs.activeTab != null
    switcherPull.sides =
        if (offersSides) {
            SideTargets(
                area = splitView.area,
                splits = splitRoom.fits && splitRoom.axis == SplitAxis.Across,
                floats = floatingHasRoom && tabs.stageTabId?.let(tabs::canFloat) == true,
                needsWayAcross = tier == LayoutTier.Compact,
            ).takeIf { it.splits || it.floats }
        } else {
            null
        }
    // The setting is the phone's.
    switcherPull.floatsOverLast =
        tier == LayoutTier.Compact && browserSettings.floatedPage == FloatedPageChoice.LastTab
    val stripMenu = remember { StripTabMenuState() }
    val stripInReach =
        tier == LayoutTier.Expanded && !switcherOpen && !switcherWasOpen && !pictureInPicture && !tabPicker.isShown &&
            !barHidden && !covered && mode == BarMode.Browsing
    val tabDrag =
        rememberTabDrag(
            view = splitView,
            target = rememberTabDragTarget(controller),
            enabled = stripInReach && !cutsPages,
            menu = stripMenu,
            opensMenu = stripInReach,
        )
    splitView.isStill = cutsPages || !splitRoom.fits || FetchTheme.motion.reducedMotion
    splitView.isMaximized = split != null && !windowHasFocus && (page.isFullScreen || pictureInPicture)
    when {
        split != null -> splitView.follow(splitRoom.clamp(split.ratio))

        // Where the two are to be.
        tabPicker.isShown || offersSplit || offersSides -> splitView.follow(splitRoom.clamp(SplitPair.EVEN))

        else -> splitView.release()
    }
    // The window that a preview's page opened comes up once the preview has grown over the page under it, not before.
    val peekLingers = peek != null && openPeek == null
    val overFloating =
        if (finding && windowHasFocus) barHeight + FetchTheme.spacing.pillMargin * 2 else FetchTheme.spacing.pillMargin
    LaunchedEffect(controller, floatingHasRoom, pictureInPicture) {
        if (!pictureInPicture) controller.onRoomToFloat(floatingHasRoom)
    }
    // However it came to that side. Picture-in-picture's small window says nothing about where it stands.
    val sideStoodAt = sideToRemember(tabs.floating, window).takeIf { floatingHasRoom && !pictureInPicture }
    LaunchedEffect(sideStoodAt) {
        if (sideStoodAt != null) settingsWriter.write { setFloatingSide(sideStoodAt) }
    }
    // Each set has its own, so that neither ever shows over the other.
    val floatingTabWindow =
        key(tabs.isPrivate) {
            rememberFloatingTabWindow(
                floating = tabs.floating,
                split = split,
                window = window,
                barRoom = roomForBar,
                overKeyboard = overFloating,
                aside =
                    (pictureInPicture && !windowHasFocus) || stagePage.isFullScreen || covered || switcherShows ||
                        (tabPicker.isShown && !floatsOverPick) || switcherPull.isHeld || editing ||
                        (finding && !windowHasFocus) || tabDrag.clearsWindow ||
                        (peek != null && !(peekLingers && windowHasFocus)) ||
                        (sheetOpen && tier == LayoutTier.Expanded),
                ducks =
                    rememberDucksForKeyboard(
                        window.isUpright && !windowHasFocus && !imeFromBar && !editing && !finding,
                    ),
                hasRoom = floatingHasRoom,
                maximized = windowHasFocus && (page.isFullScreen || pictureInPicture),
                showsRow = tier == LayoutTier.Expanded || window.isUpright || !windowHasFocus || !imeVisible,
                inPlace = floatsOverPick || tabDrag.isLanding,
                onPark = { parked ->
                    // It was for the page that goes.
                    if (parked && windowHasFocus) releaseKeyboard()
                    if (parked) controller.parkFloating() else controller.showFloating()
                },
                carried = floatedPeek,
            )
        }
    floatingWindow = floatingTabWindow

    fun standAt(side: ScreenSide) = floatingTabWindow.standAt(floatingEdge(window, side), splitView.area)
    val pickedFrom = remember(floatingTabWindow, window) { { standAt(tabPicker.side) } }
    tabPicker.pageFor = { place, side, room ->
        val isRight = side == ScreenSide.Right && splitRoom.axis == SplitAxis.Across
        val slot = if (isRight) SplitSlot.Second else SplitSlot.First
        splitView.drawnBackBy(room, if (place == TabPickPlace.Behind) standAt(side) else null, slot)
    }
    splitView.stand = pickedFrom.takeIf { tabPicker.place == TabPickPlace.Behind && splitView.drawnBack != null }
    tabDrag.windowAt = { side -> standAt(side).bounds }
    // One window beside the page is open at a time. With both parked, the pill over the bar is for the last one of them.
    var consoleWasLast by remember { mutableStateOf(false) }
    LaunchedEffect(tabs.floatingOut?.tabId) {
        if (tabs.floatingOut != null) {
            consoleWasLast = false
            devConsole.park()
        }
    }
    LaunchedEffect(devConsole.isOpen, devConsole.isParked) {
        if (devConsole.isOpen && !devConsole.isParked) {
            consoleWasLast = true
            controller.parkFloating()
        }
    }
    // A page that takes the whole screen by itself is the one to look at.
    LaunchedEffect(stagePage.isFullScreen) {
        if (stagePage.isFullScreen) {
            controller.tabs.value.stageTabId
                ?.let(controller::selectTab)
        }
    }
    LaunchedEffect(floatingPage.isFullScreen) { if (floatingPage.isFullScreen) controller.showFloating() }
    val pairedTab = tabs.pairedTab.takeIf { split != null }
    val beside =
        pairedTab?.let { tab ->
            SplitBeside(
                content =
                    PageContent(
                        tabId = tab.id,
                        session = pairedSession,
                        isPrivate = tab.isPrivate,
                        showsNewTabPage = pairedPage.isBlank && tab.isBlank,
                        opening = pairedPage.isBlank && !tab.isBlank,
                    ),
                activeSide = split?.slotOf(tab.id)?.opposite ?: SplitSlot.First,
                ratio = splitView.ratio,
                inPlace = tabDrag.isLanding || tabPicker.choice != null,
                isCarried = tabPicker.choice != null,
            )
        }
    val pageStack =
        rememberPageStack(
            PageContent(
                tabId = tabs.stageTabId,
                session = stageSession,
                isPrivate = tabs.isPrivate,
                showsNewTabPage = showNewTabPage,
                opening = stageOpeningUrl != null,
            ),
            cut = cutsPages || floatsOverPick,
            arriving = newTab.bringsIn(tabs.stageTabId),
            beside = beside,
            still = splitView.isStill,
            // One above the other a page is only cut off to make room, and stays as it is until a tab is chosen. Side by
            // side it is laid out anew, and a SurfaceView cannot be cut.
            side =
                tabPicker.slot.takeIf {
                    (tabPicker.isPicking || tabPicker.choice != null) && !floatsOverPick &&
                        (splitRoom.axis == SplitAxis.Across || !renderBackend.supportsBackdropBlur)
                },
            floating =
                floatingTab?.let { tab ->
                    FloatingContent(
                        content =
                            PageContent(
                                tabId = tab.id,
                                session = floatingSession,
                                isPrivate = tab.isPrivate,
                                showsNewTabPage = tab.isBlank && floatingPage.isBlank,
                                opening = floatingOpeningUrl != null,
                            ),
                        isOut = tabs.floatingOut != null,
                    )
                },
            floatingInSight = floatingTabWindow.showsPage,
            landsFrom = { floatingTabWindow.poseIn(splitView.area) },
        )
    SideEffect { if (peekLingers) pageStack.isCovered = true }
    LaunchedEffect(split, pageStack) { if (split != null) tabDrag.onSplitShown() }
    // The panes are cards on Fetch's own background, below the status bar; so is a page making room.
    val framed by remember(pageStack) {
        derivedStateOf {
            !splitView.isMaximized &&
                (splitView.lean != null || splitView.drawnBack != null || pageStack.layers.any { it.side != null })
        }
    }
    // The page the user sees, which the status bar goes with: for a moment, the last tab's.
    val shown = pageStack.shown?.content
    val shownSession = shown?.session
    val shownPage by shownSession.collectState()
    var pageCovered by remember { mutableStateOf(false) }
    // Fetch's new tab page paints its own background under the status bar.
    val statusBarEdge = !shownPage.isBlank && !shownPage.isFullScreen && !pictureInPicture && !framed
    val pageEdge = rememberFetchPageEdge()
    val knownColors = remember { KnownPageColors() }
    val pageColors =
        rememberPageColors(
            shownSession,
            tab = shown?.tabId,
            url = shownPage.url,
            sampling =
                statusBarEdge && !pageCovered,
            known = knownColors,
            isDarkened = darkSite.isDarkened,
        )
    val siteTint =
        rememberSiteTint(
            // Private tabs keep their own palette, on the page still showing and the one to come.
            enabled = browserSettings.siteTint && !tabs.isPrivate && shown?.isPrivate == false && !switcherShows,
            tab = shown?.tabId,
            hasPage = !showNewTabPage && !shownPage.isBlank,
            pageColor = pageColors?.let { it.veryTop ?: it.background },
        )
    val newTabPageColor = with(FetchTheme.colors) { if (tabs.isPrivate) privateSurface else background }
    SideEffect {
        switcherPull.statusBarColor =
            when {
                // Above the split view's panes there is Fetch's own background already.
                framed -> null

                showNewTabPage -> newTabPageColor

                else -> pageColors?.let { it.veryTop ?: it.background }
            }
    }
    // What a preview growing into the whole page has behind the icons, and its page's colors until that is a tab's.
    var peekTopColor by remember { mutableStateOf<Color?>(null) }
    val peekColors = remember { KeptPageColors() }
    val statusBarCovered = rememberStatusBarCovered(shownSession)
    val atPageTop by remember { derivedStateOf { statusBarCovered.floatValue < HALF_COVERED } }
    // Over the page the system bars' icons suit its colors; over Fetch's own screens, the theme.
    // Halfway through a swipe to another tab, the bars go over to its page.
    val leaning = pageStack.leaning
    val pageBehindBars = (leaning != null || statusBarEdge) && !covered && !switcherShows && !pulledFromTop
    val bottomColor = if (leaning != null) knownColors[leaning.tab.tabId]?.bottom else pageColors?.bottom
    val topColor =
        when {
            leaning != null -> leaning.topColor
            atPageTop -> pageColors?.veryTop
            else -> pageColors?.background
        }
    // Parked, the dev console and a floating tab have their own glass there, which is the theme's.
    val isShelfBehindBar by remember(devConsole, floatingTabWindow) {
        derivedStateOf { devConsole.window?.isUnderStatusBar == true || floatingTabWindow.edge.isUnderStatusBar }
    }
    SystemBarIcons(
        overStatusBar =
            when {
                isShelfBehindBar || covered || switcherShows -> null
                else -> peekTopColor ?: topColor.takeIf { pageBehindBars }
            },
        // A sheet takes the page's place there, but for one at the side, which leaves most of it.
        overNavigationBar =
            bottomColor.takeIf {
                pageBehindBars && (!sheetOpen || tier == LayoutTier.Expanded) && peek == null
            },
    )

    // Back in the tab: the page's history, then the tab that opened this one or the app that
    // sent it. The floating Back takes the same steps as system Back.
    val tabBack: (() -> Unit)? =
        when {
            page.canGoBack -> ({ controller.goBack() })

            tabs.backFromFirstPage != null -> (
                {
                    if (controller.backFromFirstPage() == TabBack.ReturnToApp) {
                        if (onReturnToApp != null) onReturnToApp() else activity?.moveTaskToBack(true)
                    }
                }
            )

            else -> null
        }
    val parkWithBack = { floatingTabWindow.edge.parkFrom(floatingTabWindow.back) }
    val parksWithBack =
        tabBack == null && windowHasFocus && (floatingTabWindow.isInFront || floatingTabWindow.isCarried)

    // Back (spec: Gestures): the chrome's own layers, then back in the tab, then out of Fetch.
    // Each layer has its own preview, so a gesture only ever does what it showed. The link menu, the
    // peek and split view's handle are over these, with handlers of their own further down. Without a
    // step, Android has Back, and previews what is behind Fetch.
    val menuBack = rememberBackPreview()
    val sheetBack = rememberBackPreview()
    val switcherBack = rememberBackPreview()
    val selectionBack = rememberBackPreview()
    val editingBack = rememberBackPreview()
    val findingBack = rememberBackPreview()
    val selectedTextBack = rememberBackPreview()
    val selectionMenuBack = rememberBackPreview()
    val fullScreenBack = rememberBackPreview()
    val pageBack = rememberBackPreview()
    val peekBack = rememberBackPreview()
    BackStepHandler(
        when {
            covered -> {
                null
            }

            menuOpen -> {
                BackStep(menuBack) { menuOpen = false }
            }

            sheetOpen -> {
                BackStep(sheetBack) { librarySheet = null }
            }

            switcherOpen && tabSelection.isActive -> {
                BackStep(selectionBack) { tabSelection.end() }
            }

            // One switcher shows both.
            tabPicker.isPicking -> {
                BackStep(switcherBack, tabPicker::callOff)
            }

            switcherOpen -> {
                BackStep(switcherBack) { switcherOpen = false }
            }

            editing -> {
                BackStep(editingBack) { stopEditing() }
            }

            finding -> {
                BackStep(findingBack) { stopFinding() }
            }

            selectionMenuOpen -> {
                BackStep(selectionMenuBack) { selectionMenuOpen = false }
            }

            hasSelection -> {
                BackStep(selectedTextBack) { session?.clearSelection() }
            }

            page.isFullScreen -> {
                BackStep(fullScreenBack) { session?.exitFullScreen() }
            }

            devConsole.isInFront -> {
                devConsole.backStep()
            }

            parksWithBack -> {
                BackStep(floatingTabWindow.back, parkWithBack)
            }

            else -> {
                tabBack?.let { goBack ->
                    BackStep(pageBack) {
                        // The page area stays, whatever it shows next.
                        pageBack.settle()
                        goBack()
                    }
                }
            }
        },
    )
    PullBackHandler(switcherPull)
    // A SurfaceView's page cannot be moved with the finger, and with reduced motion none is.
    val pageCue = pageBack.takeUnless { cutsPages || FetchTheme.motion.reducedMotion }

    val historySwipes =
        rememberHistorySwipes(pageBack, canGoBack = tabBack != null, canGoForward = page.canGoForward)

    // Covered, nothing underneath keeps the keyboard or takes focus (below): keys and typing
    // go to the screen on top, not to the bar or a page field out of sight.
    LaunchedEffect(covered) { if (covered) releaseKeyboard() }
    // A link from another app: its page is what the user came for, whatever was open. The controller has
    // closed the link menu and the preview with the tab they were over. No hero for the switcher: the user
    // comes from the other app, not from a card. What waits for an answer is not this screen's, and stays.
    LaunchedEffect(controller) {
        controller.appArrivals.collect {
            if (editing) stopEditing() else releaseKeyboard()
            stopFinding()
            menuOpen = false
            if (!sheetParked) librarySheet = null
            devConsole.park()
            editedGroup = null
            switcherOpen = false
            tabSelection.end()
            switcherPull.drop()
            tabPicker.drop()
            parkedMenu = null
            reopenMenu = null
            offerMenuOpen = false
            historyMenu.close()
            switcherVisit++
        }
    }
    // Never over anything else the user has open by then.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val isCovered by rememberUpdatedState(covered)
    LaunchedEffect(controller, lifecycle) {
        controller.windowCalls.collect { call ->
            val pageInFront =
                !editing && !finding && !menuOpen && !switcherOpen && !tabPicker.isShown && !switcherPull.isHeld &&
                    !isCovered &&
                    (librarySheet == null || sheetParked) &&
                    editedGroup == null && !selectionMenuOpen && parkedMenu == null && reopenMenu == null &&
                    !offerMenuOpen && historyMenu.shown == null &&
                    controller.linkMenu.value == null && controller.peek.value == null &&
                    controller.pendingAppLink.value == null &&
                    controller.session.value.let {
                        it?.prompt?.value == null && it?.permissionRequest?.value == null
                    } &&
                    lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            if (pageInFront) controller.showCalledWindow(call)
        }
    }
    LaunchedEffect(downloads) {
        downloads?.listRequests?.collect {
            releaseKeyboard()
            menuOpen = false
            switcherOpen = false
            tabPicker.callOff()
            controller.dismissLinkMenu()
            // It would cover the sheet.
            controller.closePeek()
            openSheet(LibrarySheet.Downloads)
        }
    }

    fun openDownloads() = openSheet(LibrarySheet.Downloads)
    // The menu leaves the bar in view; everything else over it leaves the telling to a toast.
    val canTell =
        (mode == BarMode.Browsing || mode == BarMode.Collapsed) &&
            !barHidden && !switcherShows && !sheetOpen && !covered && linkMenu == null && peek == null &&
            !hasSelection
    downloadNotices?.let {
        RunDownloadNotices(it, canTell, showsPrivate = tabs.isPrivate, hasPrivateTabs = tabs.privateTabs.isNotEmpty())
        // The controls would only come back once it has gone.
        LaunchedEffect(it.shown) { if (it.shown != null) mediaControls.close() }
    }

    val searchTemplate = browserSettings.searchEngine.searchTemplate
    val label = addressLabel(openingUrl ?: page.address, searchTemplate)
    val pageLabel = addressLabel(openingUrl ?: page.url, searchTemplate)
    val chrome =
        PageChrome(
            label = label,
            url = openingUrl ?: page.address,
            security = page.security,
            isLoading = page.isLoading,
            progress = page.progress,
            tabTitle = page.title.ifBlank { (pageLabel as? AddressLabel.Host)?.host.orEmpty() },
        )
    val stripGroups =
        tabs.groups.associate { group ->
            val count = tabs.tabs.count { it.groupId == group.id }
            group.id to TabStripGroup(group.id, group.name, group.color, group.isCollapsed, count)
        }

    fun stripItem(tab: TabModel) =
        TabStripItem(
            id = tab.id,
            title = tab.displayTitle(searchTemplate),
            isActive = tab.id == tabs.activeTabId,
            host = (addressLabel(tab.url, searchTemplate) as? AddressLabel.Host)?.host.orEmpty(),
            url = tab.url,
            inSplit = split?.contains(tab.id) == true,
            isFloating = tab.id == tabs.floating?.tabId,
            isOnStage = tab.id == tabs.stageTabId,
            group = stripGroups[tab.groupId],
            isPinned = tab.isPinned,
            asIcon = tab.isPinned && browserSettings.pinnedTabsAsIcons,
        )
    val stripTabs = tabs.tabs.map(::stripItem)

    fun pinInStrip(
        id: String,
        pin: Boolean,
    ) {
        haptics.confirm()
        if (pin) controller.pinTabs(listOf(id)) else controller.unpinTabs(listOf(id))
    }
    // A preview's new tab is seen to join the others once the bar is there: until then it has them as they were.
    var newcomer by remember { mutableStateOf<String?>(null) }
    val barTabs =
        newcomer?.let(tabs::find)?.let { tab ->
            // With the window its page may have opened, which is why it is a tab.
            val joining = tabs.tabs.filter { it.id == tab.id || it.parentId == tab.id }.mapTo(mutableSetOf()) { it.id }
            stripTabs.filter { it.id !in joining }.map { if (it.id == tab.parentId) it.copy(isActive = true) else it }
        } ?: stripTabs

    fun neighbor(delta: Int): PageNeighbor? {
        val tab = tabs.adjacentTab(delta) ?: return null
        val item = stripItem(tab)
        return PageNeighbor(
            tabId = tab.id,
            isPrivate = tab.isPrivate,
            showsNewTabPage = tab.isBlank,
            card = TabCard(tab.id, item.title, item.host, isActive = false, url = tab.url),
            topColor = knownColors[tab.id]?.takeIf { it.url == tab.url }?.background,
            opensSplit = splitRoom.fits && tabs.splitOf(tab.isPrivate)?.contains(tab.id) == true,
        )
    }
    val pageSwipes =
        rememberPageSwipes(
            stack = pageStack,
            pictures = pictures,
            previous = neighbor(-1),
            next = neighbor(1),
            enabled = !cutsPages && !tabPicker.isShown,
            inSplit = split != null,
        )

    fun neighborChrome(delta: Int): PageChrome? {
        val tab = tabs.adjacentTab(delta) ?: return null
        return PageChrome(
            label = addressLabel(tab.url, searchTemplate),
            url = tab.url,
            // Only what the engine says of a page it has open: an address alone proves nothing.
            security = controller.pageOf(tab.id)?.security ?: PageSecurity.None,
        )
    }
    val nextIsRight = LocalLayoutDirection.current == LayoutDirection.Ltr
    val addressOffset =
        remember(pageStack, pageSwipes) {
            { (pageStack.current?.let { it.slot - pageStack.slide.position } ?: 0f) + pageSwipes.addresses.offset }
        }
    val addresses =
        AddressSlide(
            left = neighborChrome(if (nextIsRight) -1 else 1),
            right = neighborChrome(if (nextIsRight) 1 else -1),
            offset = addressOffset,
        )

    recentsCover?.let {
        RecentsPrivacy(
            cover = it,
            isPrivate = tabs.isPrivate,
            listsPrivateTabs = switcherOpen && switcherShowsPrivate,
            listsDownloads = sheetOpen && librarySheet == LibrarySheet.Downloads,
            downloads = downloads,
        )
    }

    CompositionLocalProvider(
        LocalFavicons provides controller.favicons,
        LocalFetchGlassState provides rememberHazeState(),
        LocalFetchGlassWash provides siteTint,
        // Fetch's own new tab page can always be blurred; a page only through a TextureView.
        // The live blur setting turns it off everywhere, for the plain tint.
        LocalFetchGlassBlurEnabled provides
            (browserSettings.preferLiveBlur && (renderBackend.supportsBackdropBlur || stagePage.isBlank)),
    ) {
        val glass = FetchTheme.glass
        val colors = FetchTheme.colors
        Box(
            modifier =
                modifier
                    .fillMaxSize()
                    .background(if (tabs.isPrivate) colors.privateSurface else colors.background)
                    .newTabStage(newTab)
                    .then(
                        if (covered) {
                            Modifier
                                .clearAndSetSemantics {}
                                .focusProperties { onEnter = { cancelFocusChange() } }
                                .focusGroup()
                        } else {
                            Modifier
                        },
                    ),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .onPlaced { tabDrag.origin = it.positionInRoot() }
                    .fetchGlassSource(glass),
            ) {
                PageStage(
                    stack = pageStack,
                    pictures = pictures,
                    backend = renderBackend,
                    edge = pageEdge,
                    pictureInPicture = pictureInPicture,
                    onPull = { pull.onPull(it.down) },
                    onPullEnd = pull::onPullEnd,
                    onCover = { cover ->
                        pageCovered = cover.visible
                        splash?.screenReady = tabs.isRestored && cover.isSettled
                    },
                    newTabPage = { content, isActive ->
                        NewTabPage(
                            appIcon = appIcon,
                            shortcuts = shortcuts,
                            searchTemplate = searchTemplate,
                            onOpen = { url -> if (controller.submit(url, searchTemplate)) stopEditing() },
                            modifier = Modifier.fillMaxSize(),
                            isPrivate = content.isPrivate,
                            // The page's own taps end editing, so its shortcuts stay tappable meanwhile.
                            onBackgroundTap = { if (editing) stopEditing() },
                            splash = splash.takeIf { isActive },
                            entrance = newTab.takeIf { isActive || it.bringsIn(content.tabId) },
                            barHeight = barRoom.value.coerceAtLeast(0.dp),
                            isUnderBar =
                                content.tabId != tabs.floating?.tabId &&
                                    (
                                        splitRoom.axis == SplitAxis.Across ||
                                            content.tabId?.let { split?.slotOf(it) } != SplitSlot.First
                                    ),
                        )
                    },
                    modifier =
                        Modifier.fillMaxSize().then(
                            if (mode == BarMode.Collapsed && !collapsePolicy.leavesHandle) {
                                Modifier.recallsBar(stageSession, collapsePolicy.topZone, collapse::expand)
                            } else {
                                Modifier
                            },
                        ),
                    split = splitView,
                    newTabArriving = newTab.isRunning,
                    onFocusPane = controller::selectTab,
                    back = pageCue,
                    pull = switcherPull,
                    isFinding = finding,
                    window = floatingTabWindow,
                    windowHasFocus = windowHasFocus,
                    // Dialogs have a window of their own, which has the keys whatever has the focus in this one.
                    takesKeys =
                        !editing && !finding && !menuOpen && !selectionMenuOpen && !switcherShows && !sheetOpen &&
                            !covered && !devConsole.hasFocus && linkMenu == null && peek == null,
                    focusReleases = focusReleases,
                )
            }
            // It slides with its page. The page a swipe brings in has its own, which fades in over
            // its face's rather than from the color of the page before it.
            val shownSlot = pageStack.shown?.slot ?: 0
            key(shownSlot, pageStack.broughtIn) {
                var entered by remember { mutableStateOf(pageStack.shown?.let(pageStack::isFaced) != true) }
                LaunchedEffect(Unit) { entered = true }
                Box(Modifier.fillMaxSize().pageBack(pageCue).slidingPage(pageStack.slide, shownSlot)) {
                    FetchStatusBarEdge(
                        visible = statusBarEdge && entered,
                        modifier = Modifier.align(Alignment.TopCenter).testTag(STATUS_BAR_EDGE_TAG),
                        page = pageEdge,
                        pageColor = pageColors?.veryTop,
                        backgroundColor = pageColors?.background,
                        covered = { statusBarCovered.floatValue },
                        // A parked window's glass has an edge there, and goes by fading where it does not go up.
                        feather = {
                            1f - maxOf(devConsole.window?.shelfInSight ?: 0f, floatingTabWindow.edge.shelfInSight)
                        },
                    )
                }
            }
            // Held, over everything; landing, under the bar and the page's blurred end, as its page will be.
            TabDragLayer(tabDrag, splitView, tabs.isPrivate, pictures)
            StripTabMenu(
                state = stripMenu,
                onPin = ::pinInStrip,
                onClose = { id -> controller.closeTab(id) },
                isThere = { id -> tabs.find(id) != null },
            )
            BarEdge(
                visible =
                    barEdgeVisible(
                        mode,
                        hasPage = shownSession != null && !shownPage.isBlank,
                        // The menu and sheets leave it be: the bar stays where it is under them.
                        pageInView =
                            !barHidden && !imeVisible && !switcherShows && !covered &&
                                // Without a live blur it is one page's color, and there are two.
                                (!framed || glass.mode == FetchGlassMode.Blur),
                    ),
                anchor = barAnchor,
                barHeight = { barRoom.value.coerceAtLeast(0.dp) },
                modifier = Modifier.align(Alignment.BottomCenter),
                pageColor = bottomColor.takeUnless { framed },
            )
            val safeArea = WindowInsets.safeDrawing
            PullRefreshIndicator(
                pull.state,
                Modifier.align(Alignment.TopCenter).absoluteOffset {
                    // Over the pane it refreshes, whose side is the same in every layout direction.
                    val side = pageStack.current?.side.takeUnless { splitView.isMaximized }
                    val area = splitView.area
                    val pane = side?.let { area.bounds(PanePose.pane(it, splitView.liveRatio)) }
                    val liesDown = splitRoom.axis == SplitAxis.Down
                    val x = if (pane == null || liesDown) 0f else pane.center.x - area.width / 2
                    val y = if (pane == null || !liesDown) 0f else pane.top - area.insetTop
                    // Out from under a window at the top or its handle, as from under the top of the screen, which it keeps clear of itself.
                    val open = maxOf(devConsole.coversFromTop, floatingTabWindow.coversFromTop)
                    val covered =
                        when {
                            open > 0f -> open - safeArea.getTop(this)
                            devConsole.window?.isParkedAtTop == true -> PARK_HANDLE_DEPTH.toPx()
                            floatingTabWindow.edge.isParkedAtTop -> PARK_HANDLE_DEPTH.toPx()
                            else -> 0f
                        }
                    IntOffset(x.roundToInt(), maxOf(y, covered, 0f).roundToInt())
                },
            )
            HistorySwipeCue(historySwipes, Modifier.fillMaxSize())
            SplitDropZone(tabDrag, splitView, tabs.isPrivate)
            // Over the page, above the pill, the banner and Back / Forward step aside for the
            // chrome's other layers.
            val chromeClear =
                (mode == BarMode.Browsing || mode == BarMode.Collapsed) &&
                    !barHidden && !menuOpen && !sheetOpen && !covered &&
                    linkMenu == null && peek == null
            val chromeAtRest = chromeClear && !switcherShows
            val dividerIsClear by remember(floatingTabWindow, splitView, density) {
                derivedStateOf { floatingTabWindow.isClearOf(splitView, density) }
            }
            SplitDivider(
                view = splitView,
                visible =
                    split != null && !splitView.isMaximized && !splitView.isRaised && !switcherOpen && !covered &&
                        !sheetOpen && !devConsole.isInFront && dividerIsClear && !tabPicker.isShown &&
                        !tabDrag.isLanding,
                focused = focusedPane ?: SplitSlot.First,
                actions =
                    SplitActions(
                        onRatio = controller::setSplitRatio,
                        onSwap = controller::swapSplit,
                        onKeep = { side ->
                            controller.exitSplit(
                                controller.tabs.value.split
                                    ?.at(side),
                            )
                        },
                        onFloat = ::floatPage,
                    ),
            )
            val sheetSide by remember(browserSettings.expandedBarStyle, browserSettings.urlPillSide, screenWidth) {
                derivedStateOf {
                    with(browserSettings) {
                        sideWindowSide(expandedBarStyle, urlPillSide, barAnchor.menuButton, screenWidth)
                    }
                }
            }
            val sheetParkedAt =
                sheetSide.edge.takeIf {
                    sheetParked && librarySheet != null &&
                        tier == LayoutTier.Expanded
                }
            val handles = parkedHandles(floatingTabWindow.edge, devConsole.window, sheetParkedAt)
            // Two at an edge are enough, and a library window is the cheapest to open again.
            LaunchedEffect(handles.isCrowded) { if (handles.isCrowded) librarySheet = null }
            key(tabs.isPrivate) {
                FloatingTabHost(
                    window = floatingTabWindow,
                    face =
                        floatingTab?.let {
                            FloatingTabFace(
                                tab = stripItem(it),
                                isPrivate = it.isPrivate,
                                hasFocus = windowHasFocus,
                            )
                        },
                    actions =
                        FloatingTabActions(
                            onFocus = controller::showFloating,
                            onClose = { floatingTab?.let { controller.closeTab(it.id) } },
                            onExpand = controller::fillWithFloating,
                            onSplit =
                                {
                                    floatingTab?.let { controller.openInSplit(it.id, floatingTabWindow.slot) }
                                    Unit
                                }.takeIf { splitRoom.fits },
                            onFlip = controller::flipFloating,
                            onPutBack = controller::unfloat,
                        ),
                    sizing = floatingSizing(tier),
                    barRoom = roomForBar,
                    overKeyboard = overFloating,
                    tooltips = tooltips,
                    // At the top it is out of the way of all that comes up at the bottom.
                    handleShown =
                        !devConsole.isInFrontAt(floatingTabWindow.edge.edge) &&
                            (chromeAtRest || !floatingTabWindow.edge.edge.isSide),
                    handleShift = handles.floating,
                    beside = devConsole.window,
                )
            }
            if (editing && !showNewTabPage) {
                // A tap outside the bar ends editing.
                DismissScrim(onDismiss = ::stopEditing, modifier = Modifier.testTag(EDITING_SCRIM_TAG))
            }

            fun focusedLayer() = if (windowHasFocus) pageStack.floating else pageStack.current

            val sideToFloatPeek = tabs.floating?.side ?: sideToFloatAt()
            val windowRound =
                with(density) {
                    FetchTheme.shapes.radii.dockedSheet
                        .toPx()
                }

            // Under the bar, which makes way for it and comes back over the page it leaves as a tab.
            PeekWindow(
                peek = peek.takeUnless { pictureInPicture },
                actions =
                    PeekActions(
                        onClose = controller::dismissPeek,
                        onPark = {
                            // The keyboard was for its page. Left up, it would hide the pill as well as the page to look at.
                            releaseKeyboard()
                            controller.parkPeek()
                        },
                        onKeep = { place ->
                            val opened = peek?.opened
                            if (opened != null) {
                                newcomer = opened.openerId
                                peekInSight.letGo()
                            } else {
                                val kept = controller.promotePeek(place, sideToFloatPeek)
                                floatedPeek = kept.takeIf { place == PeekPlace.Floating }
                                peekColors.tab = kept
                                if (place != PeekPlace.ThisTab) newcomer = kept
                            }
                        },
                        // Unless it is the bar's by now, as for a new tab that closed the preview.
                        onFocusLeft = { if (!editing && !finding) releaseKeyboard() },
                        expansion = browserSettings.previewExpansion,
                        canSplit = splitRoom.fits,
                        canFloat = tabs.hasRoomToFloat,
                        onShare = { title, url -> shareLink(context, title, url) },
                        onCopy = { url -> copyLink(context, url, isPrivate = tabs.isPrivate) },
                    ),
                back = peekBack,
                handover =
                    PeekHandover(
                        isDrawn = { kept ->
                            focusedLayer()?.let { it.content.session === kept.session && it.isReady } ==
                                true
                        },
                        isShown = { kept ->
                            focusedLayer()?.let {
                                kept.ledTo(it.content.session) &&
                                    it.isRevealed
                            } ==
                                true
                        },
                        awaitLeft = { kept -> controller.session.first { !kept.ledTo(it) } },
                        onGrowing = { isGrowing ->
                            // Not before the page comes in: replacing one, both are the same tab's.
                            if (!isGrowing) peekColors.handTo(knownColors)
                            pageStack.isCovered = isGrowing
                            if (!isGrowing) floatedPeek = null
                        },
                        onColors = { colors -> peekColors.page = peek?.session?.let(colors::of) },
                        onBehindStatusBar = { peekTopColor = it },
                        onLanded = { newcomer = null },
                        pane = {
                            val area = splitView.area
                            if (windowHasFocus) {
                                KeptPlace(floatingTabWindow.edge.rest, area.corner)
                            } else {
                                pageStack.current?.side?.takeUnless { splitView.isMaximized }?.let {
                                    KeptPlace(area.bounds(PanePose.pane(it, splitView.ratio)), area.corner)
                                }
                            }
                        },
                        window = { screen ->
                            val at = floatingTabWindow.pageAt(floatingEdge(window, sideToFloatPeek), screen)
                            // Its foot is straight, on the row, but where that gives way to the keyboard.
                            val foot = if (floatingTabWindow.rowHeight > 0f) 0f else windowRound
                            KeptPlace(at, windowRound, foot).takeIf { floatingHasRoom }
                        },
                    ),
                tooltips = tooltips,
                bar = barAnchor,
                dock = peekDock,
                backend = renderBackend,
            )
            // Under the bar, so its shadow never falls on the pill it grows out of.
            AddressSuggestions(
                // Nothing until something is typed: a page's own address is not a search for it.
                query =
                    editor.text.takeIf {
                        mode == BarMode.Editing && !barHidden && !covered && it.isNotBlank() && it != editedFrom
                    },
                isPrivate = tabs.isPrivate,
                shortcuts = shortcuts,
                bookmarks = library.bookmarks,
                history = library.history,
                anchor = barAnchor,
                onOpen = { url -> if (controller.submit(url, searchTemplate)) stopEditing() },
            )
            // What steps aside on the bar for now is on the floating pill or in the menu meanwhile.
            val buttonsForMenu = buttonsOnBar.filter { it !in barAnchor.yielding }
            // Composed until it has gone back into its button, a moment after it closes.
            val menu = rememberFetchPopover(menuOpen, back = { menuBack.progress })
            val pinned = browserSettings.barButtons(barForm)
            val bookmark =
                rememberBookmarkToggle(
                    library.bookmarks,
                    url = page.url,
                    title = page.title.ifBlank { chrome.tabTitle },
                    watched =
                        !page.isBlank &&
                            (menu.isPresent || BarAction.Bookmark in pinned || BarAction.Bookmarks in pinned),
                )
            val pin =
                rememberPinToggle(
                    shortcuts,
                    url = page.url,
                    title = page.title.ifBlank { chrome.tabTitle },
                    watched = !page.isBlank && (menu.isPresent || BarAction.PinPage in pinned),
                )
            val lastClosed by controller.reopenable.collectAsStateWithLifecycle()
            val isTranslated = rememberIsTranslated(session) || GoogleTranslate.originalOf(page.url) != null
            TranslationFailureNotice(session, sheetOpen = sheetOpen && librarySheet == LibrarySheet.Translate)
            GoogleFailureNotice(controller.googleFailures)
            val pageActions =
                pageActions(
                    page = page,
                    hasSession = session != null,
                    bookmarked = bookmark.isOn,
                    pinned = pin.isOn,
                    desktopSite = desktopSite,
                    darkSite = darkSite,
                    // Bringing it back would leave private browsing, and says what was open outside it.
                    reopenable = lastClosed?.takeIf { !tabs.isPrivate }?.displayTitle(searchTemplate),
                    controller = controller,
                    hooks =
                        ActionHooks(
                            onBack = tabBack ?: parkWithBack.takeIf { parksWithBack },
                            onTabs = ::openSwitcher,
                            onNewTab = { openNewTab(it) },
                            onReopenTab = {
                                haptics.confirm()
                                // Asked for by name, wherever it was: it is to be seen.
                                controller.reopenTab(show = true)
                            },
                            onShare = { shareLink(context, page.title, page.url) },
                            onToggleBookmark = bookmark.toggle,
                            onTogglePin = pin.toggle,
                            onOpenSheet = { openSheet(it) },
                            onFind = ::startFinding,
                            onOpenDownloads = ::openDownloads.takeIf { downloads != null },
                            onOpenSettings = onOpenSettings,
                            onSplitView = ::toggleSplitView.takeIf { splitRoom.fits && tabs.activeTab != null },
                            onFloatingWindow =
                                ::toggleFloatingWindow.takeIf {
                                    tabs.floating != null || tabs.stageTabId?.let(tabs::canFloat) == true
                                },
                            onAddToHomeScreen =
                                rememberAddToHomeScreen(
                                    title = page.title.ifBlank { chrome.tabTitle }.ifBlank { displayUrl(page.url) },
                                    url = page.url,
                                    favicons = controller.favicons,
                                ),
                        ),
                    inSplit = split != null && !windowHasFocus,
                    isFloatingOut = tabs.floatingOut != null,
                    isPrivate = tabs.isPrivate,
                    isTranslated = isTranslated,
                )
            val editAddress = { startEditing(if (page.isBlank) openingUrl.orEmpty() else page.address) }

            // On a phone, a tab that a swipe shows has its whole bar, and so has a page. The Expanded tier's small bar
            // stays, as its full one has the strip in place of these swipes.
            fun swiping(go: () -> Unit): () -> Unit =
                {
                    if (tier == LayoutTier.Expanded) collapse.keep()
                    go()
                    if (tier != LayoutTier.Expanded) collapse.expand()
                }
            val twoRows = barForm == BarForm.TwoRows || barForm == BarForm.PhoneCard
            val toggleRows =
                GestureAction(stringResource(if (twoRows) R.string.gesture_one_row else R.string.gesture_two_rows)) {
                    settingsWriter.write {
                        if (tier == LayoutTier.Expanded) {
                            setExpandedBarStyle(if (twoRows) ExpandedBarStyle.OneRow else ExpandedBarStyle.TwoRows)
                        } else {
                            setCompactBarStyle(if (twoRows) CompactBarStyle.OneRow else CompactBarStyle.TwoRows)
                        }
                    }
                    // Shrunk, both look the same.
                    collapse.expand()
                }

            val pageBefore = controller.pageBeforeFirst()
            val tabHistoryLabel = stringResource(R.string.hold_tab_history)

            fun tabHistory(direction: HistoryDirection): GestureAction? {
                val isBack = direction == HistoryDirection.Back
                val shownSession = session ?: return null
                if (if (isBack) !page.canGoBack && pageBefore == null else !page.canGoForward) return null
                return GestureAction(
                    label = tabHistoryLabel,
                    done = null,
                    onPlace = { barAnchor.navigationOnBar[direction.button] = it.boundsInRoot() },
                ) {
                    historyMenu.open(
                        shownSession,
                        direction,
                        pageBefore.takeIf { isBack },
                        // The page that this one took the place of is in this very tab.
                        closesTab = pageBefore?.id != tabs.activeTabId,
                    )
                }
            }

            // Whatever is done with it, the selection has served its purpose.
            fun withSelection(use: (String) -> Unit) {
                val text = selection?.text ?: return
                selectionMenuOpen = false
                session?.clearSelection()
                use(text)
            }
            val selectionActions =
                SelectionActions(
                    onCopy = {
                        haptics.confirm()
                        // By the page itself, so it keeps its formatting.
                        session?.copySelection()
                        withSelection {
                            // From Android 13 on, the system says so itself.
                            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                                Toast.makeText(context, R.string.selection_copied, Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    onSearch = { withSelection { controller.searchInNewTab(it, searchTemplate) } },
                    onShare = { withSelection { shareText(context, it) } },
                    onMore = { selectionMenuOpen = true },
                )
            val gestures =
                barGestureActions(
                    gestures = browserSettings.gestures,
                    buttons = pinned,
                    unfolded = tier == LayoutTier.Expanded,
                    tabs = tabs,
                    actions = pageActions,
                    controller = controller,
                    hooks =
                        GestureHooks(
                            onBack = tabBack?.let(::swiping),
                            onForward = swiping(controller::goForward).takeIf { page.canGoForward },
                            onPreviousTab =
                                swiping { controller.selectAdjacentTab(-1) }.takeIf { tabs.adjacentTab(-1) != null },
                            onNextTab =
                                swiping { controller.selectAdjacentTab(1) }.takeIf { tabs.adjacentTab(1) != null },
                            onTabs = ::openSwitcher,
                            onNewTab = { openNewTab(it) },
                            onEditAddress = editAddress,
                            rows = toggleRows.takeIf { tier == LayoutTier.Expanded || window.isRoomForTwoRows },
                            // As with scrolling, never on a new tab page, nor twice.
                            onCollapse =
                                collapse::collapse.takeIf {
                                    mode == BarMode.Browsing && session != null && !page.isBlank
                                },
                            onCopyAddress = { copyLink(context, page.url, isPrivate = tabs.isPrivate) },
                            onHardReload = { controller.reload(bypassCache = true) }.takeIf { !page.isBlank },
                            onOpenSheet = { sheet, search -> openSheet(sheet, search, byHold = true) },
                            onBookmark = bookmark.add?.takeIf { pageActions[BarAction.Bookmark]?.enabled == true },
                            onOpenDownloadsFolder = { openDownloadsFolder(context) },
                            tabHistory = ::tabHistory,
                            darkPages =
                                darkPagesAction(browserSettings.darkPages) { on ->
                                    settingsWriter.write { setDarkPages(on) }
                                }.takeUnless { darkSite.isPaused },
                            onOpenSettings = onOpenSettings,
                            tabFollower = pageSwipes,
                            historyFollower = historySwipes,
                            upFollower = pullToTabs,
                        ),
                )
            val navigationShown =
                // Those stepping aside float too, for so short a while that the page leaves no room for them.
                NAVIGATION.any { it !in buttonsForMenu } &&
                    navigationPillVisible(mode, hasPage = session != null && !page.isBlank, chromeClear)
            // Bringing it back would leave private browsing, and says what is open outside it.
            val reopenable =
                rememberReopenableTab(controller, isHeld = reopenMenu != null)
                    ?.takeIf { chromeAtRest && mode == BarMode.Browsing && !tabs.isPrivate && !switcherPull.isHeld }
            val reopenItems =
                if (reopenable == null) {
                    emptyList()
                } else {
                    reopenItems(
                        onFloat =
                            {
                                controller.reopenTabIn(ReopenPlace.Floating, sideToFloatAt())
                                Unit
                            }.takeIf { controller.canReopenIn(ReopenPlace.Floating) },
                        onSplit =
                            {
                                haptics.confirm()
                                controller.reopenTabIn(ReopenPlace.Beside)
                                Unit
                            }.takeIf { controller.canReopenIn(ReopenPlace.Beside) },
                    )
                }
            if (reopenMenu != null && (reopenMenu != reopenable?.id || reopenItems.isEmpty())) reopenMenu = null
            // The two flows change one after the other: never one of the other browsing mode, not even for a frame.
            val parked = parkedPeek?.takeIf { it.isPrivate == tabs.isPrivate }
            val parkedShown = parked != null && chromeAtRest && !switcherPull.isHeld
            if (parkedMenu != null && (!parkedShown || parkedMenu !== parked)) parkedMenu = null

            fun keepParked(place: PeekPlace) {
                haptics.confirm()
                controller.promoteParkedPeek(place, sideToFloatPeek)
            }
            val parkedItems =
                parkedPeekItems(
                    ParkedPeekActions(
                        onFloat =
                            {
                                controller.promoteParkedPeek(PeekPlace.Floating, sideToFloatPeek)
                                Unit
                            }.takeIf { tabs.hasRoomToFloat },
                        onSplit = { keepParked(PeekPlace.Beside) }.takeIf { splitRoom.fits },
                        onOpenTab = { keepParked(PeekPlace.NewTab) },
                        onClose = controller::dismissParkedPeek,
                    ),
                )

            val windowShown = chromeAtRest && !switcherPull.isHeld
            val windowAtTop =
                when {
                    !window.isUpright -> {
                        null
                    }

                    devConsole.isOpen && (consoleWasLast || floatingTab == null) -> {
                        WindowChrome(
                            isParked = devConsole.isParked,
                            shown = windowShown,
                            onToggle = { devConsole.window?.park?.let { toggleParked(it, haptics) } },
                        )
                    }

                    floatingTab != null -> {
                        WindowChrome(
                            tab = stripItem(floatingTab),
                            isPrivate = floatingTab.isPrivate,
                            isParked = tabs.floatingOut == null,
                            shown = windowShown,
                            onToggle = { toggleParked(floatingTabWindow.edge.park, haptics) },
                        )
                    }

                    else -> {
                        null
                    }
                }
            val offerSettings = rememberLibraryWriter()
            val shownUrl = page.url.takeIf { page.isOnWeb && page.hasPage }
            val offer =
                rememberTranslationOffer(
                    offers = controller.translationOffers,
                    session = session,
                    // A copy of Google's says it is in the original's language.
                    url = shownUrl?.takeIf { GoogleTranslate.originalOf(it) == null },
                    isPrivate = tabs.isPrivate,
                    settings = storedSettings?.translationOffers,
                    isInSight = barAnchor.showsOffer,
                    isHeld = offerMenuOpen,
                )
            val offerShown = offer != null && chromeAtRest && !switcherPull.isHeld
            val translated =
                rememberTranslatedPage(session, shownUrl)?.takeIf { chromeAtRest && !switcherPull.isHeld }
            if (offerMenuOpen && !offerShown) offerMenuOpen = false
            historyMenu.keepFor(
                session.takeIf { chromeAtRest && mode == BarMode.Browsing && !switcherPull.isHeld },
                page.url,
            )
            val offerItems =
                offer?.let {
                    translationOfferItems(it) { change ->
                        haptics.confirm()
                        if (tabs.isPrivate) {
                            controller.translationOffers.changePrivate(change)
                        } else {
                            offerSettings { settings.changeTranslationOffers(change) }
                        }
                    }
                }
            val reducedMotion = FetchTheme.motion.reducedMotion
            // Of two pages it is over the one it scrolls.
            val toTopPane = focusedPane?.takeIf { split != null && !splitView.isMaximized }
            // Drawn afresh once the saved tabs are back, so the bar opens on them rather than
            // sliding over from the empty strip before them. Not under the user's typing, though.
            val barInUse = remember(tabs.isRestored) { editing || finding }
            key(tabs.isRestored && !barInUse) {
                BrowserBar(
                    tier = tier,
                    mode = mode,
                    strategy = browserSettings.collapseStrategy,
                    side = browserSettings.urlPillSide,
                    page = chrome,
                    editor = editor,
                    actions =
                        BarActions(
                            onStartEditing = editAddress,
                            onEditorChange = { editor = it },
                            onSubmit = {
                                if (controller.submit(editor.text, searchTemplate)) {
                                    stopEditing()
                                } else {
                                    haptics.reject()
                                }
                            },
                            onExpand = collapse::expand,
                            onTabs = ::openSwitcher,
                            onNewTab = { openNewTab(tabs.isPrivate) },
                            onSelectTab = { id ->
                                if (id != tabs.activeTabId) haptics.tabSwitch()
                                controller.selectTab(id)
                            },
                            onCloseTab = { id -> controller.closeTab(id) },
                            onExitSplit = { controller.exitSplit() },
                            onFloatTab =
                                { id: String, side: ScreenSide ->
                                    controller.dropInWindow(id, side)
                                    Unit
                                }.takeIf { tabs.hasRoomToFloat },
                            onToggleGroup = { id ->
                                haptics.tabSwitch()
                                controller.toggleGroup(id)
                            },
                            onEditGroup = { id -> editedGroup = id },
                            onPinTab = ::pinInStrip,
                            onMenu = {
                                switcherOpen = false
                                menuOpen = true
                            },
                            onFindQueryChange = { value ->
                                val changed = value.text != findQuery.text
                                findQuery = value
                                if (changed) session?.findInPage(value.text)
                            },
                            onFindNext = { session?.findNext() },
                            onFindPrevious = { session?.findPrevious() },
                            onFindClose = ::stopFinding,
                            onBack = { if (parksWithBack) parkWithBack() else tabBack?.invoke() },
                            onForward = controller::goForward,
                        ),
                    modifier = Modifier.align(Alignment.BottomCenter),
                    tabCount = barTabs.size.coerceAtLeast(1),
                    isPrivate = tabs.isPrivate,
                    tabs = barTabs,
                    hidden = barHidden || peek != null,
                    find =
                        FindChrome(
                            query = findQuery,
                            currentMatch = findState.currentMatch,
                            totalMatches = findState.totalMatches,
                            // Counts that do not answer the query in the field yet are marked as such.
                            searching = findState.isSearching || findState.query != findQuery.text,
                        ),
                    anchor = barAnchor,
                    navigation =
                        NavigationChrome(
                            shown = navigationShown,
                            canGoBack = tabBack != null || parksWithBack,
                            canGoForward = page.canGoForward,
                            behindSwitcher = switcherShows,
                            holdBack = tabHistory(HistoryDirection.Back),
                            holdForward = tabHistory(HistoryDirection.Forward),
                            // Also while it is aside: it is back with what else is over the page.
                            clearOf =
                                tabs.floating?.side?.takeIf {
                                    floatingTabWindow.edge.edge.isSide && !floatingTabWindow.edge.park.parked
                                },
                        ),
                    form = barForm,
                    pinned = pinned,
                    pageActions = pageActions,
                    tooltips = tooltips,
                    gestures = gestures,
                    addresses = addresses,
                    lift = tabDrag,
                    activities =
                        BarActivities(
                            media = mediaControls.media,
                            mediaActions = mediaControls.actions,
                            downloads = rememberDownloadProgress(downloads),
                            onOpenDownloads = ::openDownloads,
                        ),
                    standIn =
                        addressStandIn(
                            mode,
                            selection = AddressStandIn.Selection(selectionActions).takeIf { hasSelection },
                            download = downloadStandIn(downloadNotices, downloads, tabs.isPrivate, ::openDownloads),
                            media =
                                mediaControls.media
                                    ?.takeIf { mediaControls.isOpen }
                                    ?.let { AddressStandIn.Media(it, mediaControls.actions) },
                        ),
                    reopen =
                        ReopenChrome(
                            tab = reopenable?.let { stripItem(it) },
                            onReopen = {
                                haptics.confirm()
                                controller.reopenTab()
                            },
                            hold =
                                GestureAction(stringResource(R.string.bar_reopen_menu)) {
                                    reopenMenu = controller.reopenOffer.value?.id
                                }.takeIf { reopenItems.isNotEmpty() },
                            moreActions = reopenItems.map { GestureAction(it.label, it.onClick) },
                        ),
                    parked =
                        ParkedChrome(
                            peek = parked,
                            shown = parkedShown,
                            dock = peekDock,
                            isAsking = parked?.isAsking(session) == true,
                            onOpen = controller::unparkPeek,
                            onClose = controller::dismissParkedPeek,
                            hold =
                                GestureAction(stringResource(R.string.peek_parked_menu)) {
                                    // One held on its way out is no longer there to be asked about.
                                    parkedMenu = controller.parkedPeek.value
                                },
                            // The pill has closing it already.
                            moreActions = parkedItems.dropLast(1).map { GestureAction(it.label, it.onClick) },
                        ),
                    window = windowAtTop,
                    toTop =
                        ToTopChrome(
                            shown =
                                isFarDown && collapse.isScrolledBack && chromeAtRest && !stagePage.isBlank &&
                                    !switcherPull.isHeld,
                            onClick = { stageSession?.scrollToTop(smooth = !reducedMotion) },
                            side =
                                toTopPane?.takeIf { splitRoom.axis == SplitAxis.Across }?.let {
                                    if (it == SplitSlot.First) ScreenSide.Left else ScreenSide.Right
                                },
                            paneFoot =
                                {
                                    val area = splitView.area
                                    area.height -
                                        area.bounds(PanePose.pane(SplitSlot.First, splitView.liveRatio)).bottom
                                }.takeIf { toTopPane == SplitSlot.First && splitRoom.axis == SplitAxis.Down },
                        ),
                    offer =
                        translated?.let {
                            TranslationOfferChrome(
                                language = it.language,
                                isTranslated = true,
                                onTranslate = { pageActions[BarAction.Translate]?.onClick?.invoke() },
                                onDismiss = it.onHide,
                            )
                        } ?: TranslationOfferChrome(
                            language = offer?.takeIf { offerShown }?.language,
                            isSmall = offer?.isSmall == true,
                            onTranslate = {
                                offer?.onTake?.invoke()
                                pageActions[BarAction.Translate]?.onClick?.invoke()
                                offerTakenFor = page.url
                            },
                            onDismiss = { offer?.onDismiss?.invoke() },
                            hold =
                                GestureAction(stringResource(R.string.translate_offer_more)) { offerMenuOpen = true },
                            moreActions = offerItems.orEmpty().map { GestureAction(it.label, it.onClick) },
                        ),
                )
            }
            // Above Back / Forward, a closed tab's pill, a parked preview, a window's pill, the offer of a translation and the button to the page's top while
            // they show, so they never overlap.
            val pillShown =
                navigationShown || reopenable != null ||
                    ((parkedShown || windowAtTop?.shown == true || barAnchor.showsOffer) && mode == BarMode.Browsing)
            val bannerLift by animateDpAsState(
                (FetchTheme.spacing.touchTarget + FetchTheme.spacing.pillMargin) *
                    maxOf(if (pillShown) 1 else 0, barAnchor.toTopRow),
                FetchTheme.motion.bar(),
                label = "bannerLift",
            )
            AdBlockerBanner(
                status = adBlocker,
                onRetry = controller.extensions::retryInstall,
                visible = chromeAtRest,
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .windowInsetsPadding(
                            WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
                        ).padding(
                            start = FetchTheme.spacing.gutter,
                            end = FetchTheme.spacing.gutter,
                            bottom = barHeight + FetchTheme.spacing.pillMargin * 2 + bannerLift,
                        ).widthIn(max = BANNER_MAX_WIDTH),
            )
            // Over the banner too, which has the same place.
            ParkedPeekMenu(
                peek = parkedMenu,
                items = parkedItems,
                anchor = { peekDock.bounds.translate(-tabDrag.origin) },
                onDismiss = { parkedMenu = null },
            )
            ReopenMenu(
                tab = reopenable?.takeIf { it.id == reopenMenu },
                items = reopenItems,
                anchor = { barAnchor.reopenBounds.translate(-tabDrag.origin) },
                onDismiss = { reopenMenu = null },
            )
            TranslationOfferMenu(
                open = offerMenuOpen,
                url = page.url,
                items = offerItems.orEmpty(),
                anchor = { barAnchor.offerBounds.translate(-tabDrag.origin) },
                onDismiss = { offerMenuOpen = false },
            )
            HistoryMenu(
                state = historyMenu,
                isPrivate = tabs.isPrivate,
                anchor = { button ->
                    val places = barAnchor.run { if (button in buttonsForMenu) navigationOnBar else floatingNavigation }
                    places[button]?.translate(-tabDrag.origin) ?: Rect.Zero
                },
                onPage = controller::goToHistoryPage,
                onPageBefore = { controller.backFromFirstPage() },
            )
            val write = rememberLibraryWriter()
            val resources = LocalResources.current

            fun pick(id: String): Boolean {
                if (tabPicker.place == TabPickPlace.Pane) return controller.openInSplit(id, tabPicker.slot.opposite)
                return tabPicker.pageTabId?.let { controller.floatOver(it, over = id, tabPicker.side) } == true
            }
            key(switcherVisit, tabPicker.drops) {
                TabSwitcherHost(
                    open = switcherOpen,
                    tabs = tabs,
                    showingPrivate = switcherShowsPrivate,
                    callbacks =
                        TabSwitcherCallbacks(
                            onSelect = controller::selectTab,
                            onClose = controller::closeTabs,
                            onNewTab = { isPrivate, closing -> openNewTab(isPrivate, closing) },
                            onShowPrivate = { switcherShowsPrivate = it },
                            onDismiss = { switcherOpen = false },
                            onGroup = { ids, name, color -> controller.groupTabs(ids, name, color) },
                            onAddToGroup = { ids, id -> controller.addToGroup(ids, id) },
                            onRemoveFromGroup = { ids -> controller.removeFromGroup(ids) },
                            onPin = { ids, pin ->
                                if (pin) controller.pinTabs(ids) else controller.unpinTabs(ids, asLast = true)
                            },
                            onToggleGroup = { id -> controller.toggleGroup(id) },
                            onEditGroup = { id -> editedGroup = id },
                            onSplit =
                                { first: String, second: String ->
                                    controller.openPair(first, second)
                                    Unit
                                }.takeIf { splitRoom.fits },
                            onPick = { id -> pick(id) },
                            onPickNewTab = {
                                if (tabPicker.place == TabPickPlace.Behind) {
                                    pick(controller.openTab(isPrivate = tabs.isPrivate, select = false))
                                } else {
                                    openNewTabBeside(tabPicker.slot.opposite)
                                }
                            },
                            onTakeLast = {
                                val before = controller.tabs.value
                                tabPicker.pageTabId?.let { id ->
                                    controller.dropInWindow(id, tabPicker.side)
                                    controller.tabs.value.stageTabId
                                        ?.takeIf { before.find(it) != null }
                                }
                            },
                            onFloat =
                                { id: String ->
                                    if (!chooseBehind(id)) controller.floatTab(id, sideToFloatAt())
                                    Unit
                                }.takeIf { tabs.hasRoomToFloat },
                            onBookmark = { ids ->
                                val pages = ids.mapNotNull(tabs::find).map { it.url to it.title }
                                write {
                                    val added = library.bookmarks.addMissing(pages)
                                    val said =
                                        if (added > 0) {
                                            resources.getQuantityString(R.plurals.tabs_bookmarked, added, added)
                                        } else {
                                            resources.getString(R.string.tabs_bookmarked_already)
                                        }
                                    Toast.makeText(context, said, Toast.LENGTH_SHORT).show()
                                }
                            },
                        ),
                    title = { it.displayTitle(searchTemplate) },
                    host = { (addressLabel(it.url, searchTemplate) as? AddressLabel.Host)?.host.orEmpty() },
                    pictures = pictures,
                    liveBlur = browserSettings.preferLiveBlur,
                    bar = barAnchor,
                    newTab = newTab,
                    back = switcherBack,
                    selection = tabSelection,
                    selectionBack = selectionBack,
                    pull = switcherPull,
                    panes = { slot -> splitView.restOf(slot, isActive = false)?.let(splitView.area::bounds) },
                    picker = tabPicker,
                )
            }
            // Gone with the group, should its last tab close meanwhile.
            editedGroup?.let(tabs::findGroup)?.takeUnless { covered || pictureInPicture }?.let { group ->
                TabGroupDialog(
                    group = group,
                    color = group.color,
                    isPrivate = group in tabs.privateGroups,
                    onSave = { name, color ->
                        editedGroup = null
                        controller.updateGroup(group.id, name, color)
                    },
                    onDismiss = { editedGroup = null },
                    onUngroup = {
                        editedGroup = null
                        haptics.confirm()
                        controller.ungroup(group.id)
                    },
                )
            }
            DevConsoleHost(
                state = devConsole,
                page =
                    DevConsolePage(
                        host = pageLabel.pageName().takeUnless { isOnNewTabPage },
                        isPrivate = tabs.isPrivate,
                        onReload = { controller.reload() },
                        isLoading = page.isLoading,
                    ),
                window = window,
                side = if (tier == LayoutTier.Expanded) sheetSide else UrlPillSide.Right,
                barRoom = barHeight + FetchTheme.spacing.pillMargin * 2,
                aside =
                    pictureInPicture || page.isFullScreen || covered || switcherShows || switcherPull.isHeld ||
                        editing || finding || peek != null || (sheetOpen && tier == LayoutTier.Expanded),
                handleShown = chromeAtRest,
                handleWaits = devConsole.window?.edge?.let(floatingTabWindow::isInFrontAt) == true,
                handleShift = handles.console,
                beside = floatingTabWindow.edge,
            )
            LibrarySheetHost(
                sheet = librarySheet,
                library = library,
                shortcuts = shortcuts,
                onOpen = { url ->
                    librarySheet = null
                    controller.submit(url, searchTemplate)
                },
                onDismiss = { librarySheet = null },
                downloads = downloads,
                site =
                    desktopSite.origin?.takeIf { !page.isBlank }?.let { origin ->
                        ActiveSite(
                            settings = controller.siteSettings,
                            data = controller.siteData,
                            origin = origin,
                            isPrivate = tabs.isPrivate,
                            // Not known before the page is there.
                            isSecure = page.isSecure.takeIf { page.hasPage },
                            isDarkPaused = darkSite.isPaused,
                            isLoading = page.isLoading,
                        )
                    },
                translatable =
                    session?.takeIf { page.isOnWeb }?.let {
                        TranslatablePage(
                            session = it,
                            translator = controller.translator,
                            url = page.url,
                            isTakenUp = offerTakenFor == page.url,
                            onOriginal = { controller.translationOffers.made(page.url, tabs.isPrivate) },
                            service = browserSettings.translationService,
                            onGoogle = { language ->
                                notOfferedAgain(page.url)
                                controller.translateWithGoogle(it, language)
                            },
                            onGoogleOriginal = {
                                notOfferedAgain(page.url)
                                controller.showOriginalOfGoogle(it)
                            },
                        )
                    },
                isPrivate = tabs.isPrivate,
                back = sheetBack,
                takesBack = !covered,
                searchReady = sheetSearches,
                quiet = sheetHeld,
                side = sheetSide,
                floats = tier == LayoutTier.Expanded,
                barRoom = barHeight + FetchTheme.spacing.pillMargin * 2,
                parked = sheetParked,
                onPark = { parked ->
                    // Its search, out of sight, has no more use for the keyboard.
                    if (parked) releaseKeyboard()
                    sheetParked = parked
                },
                handleShown =
                    chromeAtRest && !devConsole.isInFrontAt(sheetSide.edge) &&
                        !floatingTabWindow.isInFrontAt(sheetSide.edge),
            )
            // The strip shows the new tab; the pill only counts it.
            val openHeld = { url: String, pageUrl: String? ->
                controller.openLinkInNewTab(url, pageUrl)
                haptics.confirm()
                if (tier != LayoutTier.Expanded) {
                    Toast.makeText(context, R.string.link_opened, Toast.LENGTH_SHORT).show()
                }
            }
            ImageHandoverHost(
                images,
                shownTabIds = setOfNotNull(tabs.stageTabId, tabs.pairedTab?.id, tabs.floatingOut?.tabId),
            )
            LinkMenu(
                request = linkMenu.takeUnless { covered || pictureInPicture },
                actions =
                    LinkMenuActions(
                        onOpen =
                            if (browserSettings.linkPreviews == LinkPreviewMode.Off) {
                                null
                            } else {
                                { link -> controller.followLink(link.url, link.pageUrl) }
                            },
                        onPeek = { link, at -> controller.peekAt(link.url, Rect(at, at), link.pageUrl) },
                        onOpenTab = { openHeld(it.url, it.pageUrl) },
                        onOpenSplit =
                            if (splitRoom.fits) {
                                { link ->
                                    haptics.confirm()
                                    controller.openLinkInSplit(link.url, link.pageUrl)
                                }
                            } else {
                                null
                            },
                        onCopy = { copyLink(context, it.url, isPrivate = tabs.isPrivate) },
                        onShare = { shareLink(context, it.text, it.url) },
                        image =
                            ImageMenuActions(
                                onOpenTab = { openHeld(it.url, it.pageUrl.takeUnless { _ -> it.isInForeignFrame }) },
                                onCopy = { image -> session?.let { images.copy(it, image) } },
                                onCopyAddress = { copyLink(context, it.url, isPrivate = tabs.isPrivate) },
                                onSave = { image -> session?.let { images.save(it, image) } },
                                onShare = { image ->
                                    val tab = tabs.activeTabId
                                    session?.let { if (tab != null) images.share(it, image, tab) }
                                },
                            ),
                        onDismiss = controller::dismissLinkMenu,
                    ),
            )
            // Over what has Back below it, though the window itself lies under the bar.
            BackStepHandler(
                BackStep(peekBack, controller::dismissPeek).takeIf { peek != null && !pictureInPicture && !covered },
            )
            if (menu.isPresent) {
                BackPreviewSurface(menuBack, menuOpen)
                val closing = MenuClosing(isOpen = { menuOpen }, onClose = { menuOpen = false })
                OverflowMenu(
                    actions = menuActions(pageActions, closing),
                    groups =
                        menuGroups(
                            pageActions,
                            closing,
                            tools =
                                listOfNotNull(
                                    devConsoleMenuItem(devConsole, closing, hasPage = !isOnNewTabPage)
                                        .takeIf { browserSettings.isDevConsoleOn },
                                ),
                        ),
                    foot = menuTabActions(pageActions, tabs, controller, closing),
                    tooltips = tooltips,
                    side = if (tier == LayoutTier.Expanded) browserSettings.urlPillSide else UrlPillSide.Right,
                    popover = menu,
                    onDismiss = { menuOpen = false },
                    anchor = barAnchor,
                    arrangement = MenuLayout.Grid,
                )
            }
            val textApps = rememberTextApps(hasSelection)
            val selectionMenu = rememberFetchPopover(selectionMenuOpen, back = { selectionMenuBack.progress })
            if (selectionMenu.isPresent) {
                BackPreviewSurface(selectionMenuBack, selectionMenuOpen)
                OverflowMenu(
                    groups =
                        listOf(
                            MenuGroup(
                                MenuBlock.Rows(
                                    listOf(
                                        MenuItem(
                                            label = stringResource(R.string.selection_select_all),
                                            icon = FetchIcons.Select,
                                            onClick = {
                                                selectionMenuOpen = false
                                                session?.selectAll()
                                            },
                                            enabled = selection?.canSelectAll == true,
                                            tag = SELECTION_ALL_TAG,
                                        ),
                                    ) +
                                        textApps.map { app ->
                                            MenuItem(
                                                app.label,
                                                null,
                                                { withSelection { openTextApp(context, app, it) } },
                                            )
                                        },
                                ),
                            ),
                        ),
                    side = if (tier == LayoutTier.Expanded) browserSettings.urlPillSide else UrlPillSide.Right,
                    popover = selectionMenu,
                    onDismiss = { selectionMenuOpen = false },
                    anchor = barAnchor,
                    title = stringResource(R.string.selection_actions),
                    button = BarAnchor::moreButton,
                    tag = SELECTION_MENU_TAG,
                )
            }
            HoldTooltip(tooltips)
            pendingAppLink?.takeIf { it.isPrivate }?.let { request ->
                AppLinkDialog(
                    onOpen = { openApp(request) },
                    onStay = { controller.finishAppLink(request, opened = false) },
                )
            }
        }
    }
}

/** The address of a page that [tab] has on the way and its [session] has not reported yet (a link from another app). */
@Composable
private fun rememberOpeningUrl(
    tab: TabModel?,
    session: EngineSession?,
    page: EngineSessionState,
): String? {
    val onItsWay = tab?.takeIf { page.isBlank && session != null && !it.isBlank }?.url
    var failed by remember(tab?.id, onItsWay) { mutableStateOf(false) }
    LaunchedEffect(tab?.id, onItsWay) {
        if (onItsWay == null) return@LaunchedEffect
        // One that never starts (an address the engine cannot read) leaves the new tab page.
        delay(OPENING_TIMEOUT_MS)
        failed = true
    }
    return onItsWay.takeUnless { failed }
}

/** What the strip's tab drag acts on. */
@Composable
private fun rememberTabDragTarget(controller: BrowserController): TabDragTarget {
    // The stack is composed after the drag that reads it, so the page is awaited by its session.
    return remember(controller) {
        object : TabDragTarget {
            override val stageTabId: String? get() = controller.tabs.value.stageTabId
            override val split: SplitPair? get() = controller.tabs.value.split

            override fun drop(
                tabId: String,
                side: SplitSlot,
            ): Boolean = controller.openInSplit(tabId, side)

            override fun canFloatAt(
                tabId: String,
                side: ScreenSide,
            ): Boolean {
                val tabs = controller.tabs.value
                // Its window can go over to the other side, or come out again.
                return tabs.canFloat(tabId) ||
                    (
                        tabs.hasRoomToFloat &&
                            tabs.floating?.let { it.tabId == tabId && (it.isParked || it.side != side) } == true
                    )
            }

            override fun isFloatingOut(tabId: String): Boolean =
                controller.tabs.value.floatingOut
                    ?.tabId == tabId

            override fun float(
                tabId: String,
                side: ScreenSide,
            ): Boolean = controller.dropInWindow(tabId, side)

            override suspend fun awaitPage(tabId: String) {
                val session = controller.session.value ?: return
                combine(session.state, session.surfacePainted) { page, painted ->
                    page.isBlank || (page.hasPainted && painted)
                }.first { it }
            }
        }
    }
}

/** What the pill would show, as plain text. */
private fun AddressLabel.pageName(): String =
    when (this) {
        AddressLabel.Empty -> ""
        is AddressLabel.Host -> host
        is AddressLabel.Search -> query
        is AddressLabel.Raw -> text
    }

/** A tab's name in the strip and the switcher: its title, else what the pill would show. */
private fun TabModel.displayTitle(searchTemplate: String): String =
    title.ifBlank {
        addressLabel(url, searchTemplate).pageName()
    }

/** Turns Dark web pages on, or off if they [are][on], and says so: a page dark by itself shows no difference. */
@Composable
private fun darkPagesAction(
    on: Boolean,
    onChange: (Boolean) -> Unit,
): GestureAction =
    GestureAction(
        label = stringResource(if (on) R.string.hold_dark_pages_off else R.string.hold_dark_pages_on),
        done = stringResource(if (on) R.string.hold_dark_pages_now_off else R.string.hold_dark_pages_now_on),
        onPerform = { onChange(!on) },
    )

/** Shows the device's Downloads folder, where Fetch saves to, in its own app for files. */
private fun openDownloadsFolder(context: Context) {
    try {
        context.startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.hold_downloads_folder_none, Toast.LENGTH_SHORT).show()
    }
}

/** Offers the page to other apps through Android's share sheet. */
private fun shareLink(
    context: Context,
    title: String,
    url: String,
) {
    val send =
        Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, url)
            if (title.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, title)
        }
    try {
        context.startActivity(shareSheet(context, send, R.string.menu_share_chooser))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.menu_share_none, Toast.LENGTH_SHORT).show()
    }
}

/**
 * Tells the engine how much of the bottom of the page the bar takes, so `position: fixed`
 * content at the bottom stays above it: the full bar at most, with the Back / Forward pill
 * above it while that shows ([navigation]), less while collapsed. With both on the bar there is no
 * such pill ([navigationFloats]), and the page need never leave room for it. A page that is not
 * [under the bar][isUnderBar] has nothing to stay above.
 */
@Composable
private fun ToolbarGeometry(
    session: EngineSession?,
    isUnderBar: Boolean,
    barHeight: Dp,
    navigationFloats: Boolean,
    mode: BarMode,
    strategy: CollapseStrategy,
    hidden: Boolean,
    overKeyboard: Boolean,
    navigation: Boolean,
) {
    if (session == null) return
    val density = LocalDensity.current
    val spacing = FetchTheme.spacing
    val navigationBars = WindowInsets.navigationBars
    val covered by rememberUpdatedState { navigationBar: Int ->
        // The page then ends above the keyboard, and the system's navigation bar is under it.
        val inPage = if (overKeyboard) 0 else navigationBar

        fun bar(withPill: Boolean) = density.barOverPage(spacing, navigationBar = 0, barHeight, withPill)
        val full = if (isUnderBar) navigationBar + bar(navigationFloats) else 0
        val visible =
            when {
                !isUnderBar -> 0
                hidden -> inPage
                mode != BarMode.Collapsed -> inPage + bar(navigation)
                strategy == CollapseStrategy.Hide -> inPage
                else -> inPage + with(density) { (spacing.touchTarget + spacing.pillMargin * 2).roundToPx() }
            }
        full to visible
    }
    LaunchedEffect(session, navigationBars, density) {
        // Android tells of its bars after the first composition: read there, a page would first hear of a bar without them.
        snapshotFlow { covered(navigationBars.getBottom(density)) }.collect { (full, visible) ->
            session.setDynamicToolbarMaxHeight(full)
            session.setVisibleToolbarHeight(visible)
        }
    }
}

/** A page in fullscreen (a video) gets the whole screen: the system bars hide until swiped in. */
@Composable
private fun FullScreenSystemBars(fullScreen: Boolean) {
    val activity = LocalActivity.current ?: return
    val view = LocalView.current
    DisposableEffect(activity, view, fullScreen) {
        val insets = WindowCompat.getInsetsController(activity.window, view)
        if (fullScreen) {
            insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insets.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { if (fullScreen) insets.show(WindowInsetsCompat.Type.systemBars()) }
    }
}

/** Brings a window that is [park]ed back in, as its handle does, or parks it. */
private fun toggleParked(
    park: EdgePark,
    haptics: FetchHaptics,
) {
    if (!park.parked) haptics.pillSnap()
    park.onPark(!park.parked)
}

/** Whether the page of a parked preview waits for an answer. What all sessions ask for together, [shown] has as well. */
@Composable
private fun LinkPeek.isAsking(shown: EngineSession?): Boolean {
    val prompt by session.prompt.collectAsStateWithLifecycle()
    val permission by session.permissionRequest.collectAsStateWithLifecycle()
    val shared by key(shown) { (shown?.permissionRequest ?: NoPermissionRequest).collectAsStateWithLifecycle() }
    return prompt != null || (permission != null && permission !== shared)
}

private val NoPermissionRequest = MutableStateFlow<EnginePermissionRequest?>(null)

private val EngineSessionState.security: PageSecurity
    get() =
        when {
            // It is the page's, not that of where the tab is going.
            !hasPage || loadingUrl != null -> PageSecurity.None

            isSecure -> PageSecurity.Secure

            url.startsWith("http:", ignoreCase = true) -> PageSecurity.NotSecure

            else -> PageSecurity.None
        }

/**
 * The colors along the edges of [session]'s page at [url], in [tab], while [sampling], or null
 * until they are known. They are read back once the page settles (it loads, changes title, stops
 * scrolling or is darkened, [isDarkened]), and again a moment later, for what a page paints after that. While it scrolls they are
 * read every [PAGE_SCROLL_SAMPLE_MS], often enough to keep up with its background without making
 * every frame wait for a readback. Each tab keeps its page's colors ([known]), so coming back to the tab, or to the very
 * top, shows them at once.
 */
@Composable
private fun rememberPageColors(
    session: EngineSession?,
    tab: String?,
    url: String,
    sampling: Boolean,
    known: KnownPageColors,
    isDarkened: Boolean,
): PageColors? {
    LaunchedEffect(session, tab, sampling, isDarkened) {
        if (session == null || tab == null || !sampling) return@LaunchedEffect

        suspend fun read(
            url: String,
            atTop: Boolean,
        ) {
            val colors = session.samplePageEdgeColors() ?: return
            val veryTop = if (atTop) Color(colors.top) else known[tab]?.takeIf { it.url == url }?.veryTop
            known[tab] = PageColors(url, veryTop, Color(colors.background), Color(colors.bottom))
        }
        launch {
            session.scroll.map { it.scrollY }.distinctUntilChanged().drop(1).conflate().collect {
                val url = session.state.value.url
                delay(PAGE_SCROLL_SAMPLE_MS)
                // A page left meanwhile may still be on screen: the new one is read once it settles.
                if (session.state.value.url == url) read(url, atTop = false)
            }
        }
        combine(session.state, session.scroll) { state, scroll ->
            PageSettleKey(state.url, state.title, state.isLoading, scroll.scrollY)
        }.distinctUntilChanged().collectLatest { key ->
            for (wait in longArrayOf(PAGE_SETTLE_MS, PAGE_REPAINT_MS)) {
                delay(wait)
                read(key.url, atTop = key.scrollY == 0)
            }
        }
    }
    return tab?.let { known[it] }?.takeIf { it.url == url }
}

/** The colors of each tab's page. By tab, not session, so a closed tab's session is not kept. */
@Stable
private class KnownPageColors {
    private val colors = mutableStateMapOf<String, PageColors>()

    operator fun get(tab: String): PageColors? = colors[tab]

    operator fun set(
        tab: String,
        page: PageColors,
    ) {
        if (colors.size >= REMEMBERED_PAGE_COLORS && tab !in colors) colors.clear()
        colors[tab] = page
    }
}

/** The colors of a preview's page, from when they are read until the page is seen in its [tab]. */
private class KeptPageColors {
    var page: PageColors? = null
    var tab: String? = null

    fun handTo(known: KnownPageColors) {
        val page = page ?: return
        tab?.let { known[it] = page }
        this.page = null
        tab = null
    }
}

private data class PageColors(
    val url: String,
    /** The page's own background along its very top; null for a page not seen there yet. */
    val veryTop: Color?,
    /** The page's background at its top, and what was at its bottom, where they were last read. */
    val background: Color,
    val bottom: Color,
)

/** These of [session]'s page, as it is now. */
private fun PageEdgeColors.of(session: EngineSession) =
    PageColors(
        url = session.state.value.url,
        veryTop = Color(top).takeIf { session.scroll.value.scrollY == 0 },
        background = Color(background),
        bottom = Color(bottom),
    )

/** What changes the edges of a page; its load progress and media do not. */
private data class PageSettleKey(
    val url: String,
    val title: String,
    val isLoading: Boolean,
    val scrollY: Int,
)

/**
 * How much of the status bar [session]'s page content has scrolled up under: 0 at the very top of
 * the page, 1 once it has scrolled by the status bar's height. Scroll positions are CSS pixels,
 * which GeckoView keeps at about a dp. Read it while drawing: it changes every frame of a scroll.
 */
@Composable
private fun rememberStatusBarCovered(session: EngineSession?): FloatState {
    val statusBar = with(LocalDensity.current) { WindowInsets.systemBarsIgnoringVisibility.getTop(this).toDp() }
    val covered = remember { mutableFloatStateOf(1f) }
    LaunchedEffect(session, statusBar) {
        val scroll = session?.scroll
        if (scroll == null || statusBar <= 0.dp) {
            covered.floatValue = 1f
            return@LaunchedEffect
        }
        scroll.collect { covered.floatValue = (it.scrollY / statusBar.value).coerceIn(0f, 1f) }
    }
    return covered
}

/**
 * Each system bar's icons dark over a light color and light over a dark one, or as the theme has
 * them without one. The navigation bar's also decides the shade Android puts behind its buttons.
 * Keyed on the configuration too: the activity picks the system bars' style again on every
 * configuration change it handles.
 */
@Composable
private fun SystemBarIcons(
    overStatusBar: Color?,
    overNavigationBar: Color?,
) {
    val activity = LocalActivity.current ?: return
    val view = LocalView.current
    val themeDark = FetchTheme.colors.isDark
    val darkStatusIcons = overStatusBar?.isLight() ?: !themeDark
    val darkNavigationIcons = overNavigationBar?.isLight() ?: !themeDark
    val configuration = LocalConfiguration.current
    DisposableEffect(activity, view, darkStatusIcons, darkNavigationIcons, themeDark, configuration) {
        val insets = WindowCompat.getInsetsController(activity.window, view)
        insets.isAppearanceLightStatusBars = darkStatusIcons
        insets.isAppearanceLightNavigationBars = darkNavigationIcons
        onDispose {
            insets.isAppearanceLightStatusBars = !themeDark
            insets.isAppearanceLightNavigationBars = !themeDark
        }
    }
}

/** Whether black contrasts with this color more than white does. */
private fun Color.isLight(): Boolean = luminance() > EQUAL_CONTRAST_LUMINANCE

private fun FocusManager.clearFocusQuietly(keyboard: SoftwareKeyboardController?) {
    clearFocus(force = true)
    keyboard?.hide()
}

private val NoSelection: StateFlow<PageSelection?> = MutableStateFlow(null)
private val NoFind: StateFlow<EngineFindState> = MutableStateFlow(EngineFindState())
private val BANNER_MAX_WIDTH = 560.dp
internal val NAVIGATION = listOf(BarAction.Back, BarAction.Forward)

/** How long a page must stay still before its colors are read. */
private const val PAGE_SETTLE_MS = 150L

/** How often its colors are read while it scrolls. */
private const val PAGE_SCROLL_SAMPLE_MS = 150L

/** Until the stored ones are read. */
private val DEFAULT_SETTINGS = BrowserSettings()

/** When to read them again, for what a page paints after it loads or stops. */
private const val PAGE_REPAINT_MS = 1_000L

/** Enough tabs' page colors to come back to; more are read again when shown. */
private const val REMEMBERED_PAGE_COLORS = 32

/** Past half covered, the status bar is more glass than the page's color. */
private const val HALF_COVERED = 0.5f

/** How far in the tab switcher is once a page pulled into it no longer has the status bar. */
private const val PULLED_FROM_TOP = 0.08f

/** The luminance at which black and white text contrast equally with a color. */
private const val EQUAL_CONTRAST_LUMINANCE = 0.179f
private const val ENGINE_WARM_UP_DELAY_MS = 300L

/** How long a page that a swipe asks for may take to begin loading; one still open in its tab never does. */
private const val LOAD_START_MS = 2_000L

/** How long a link may take to start loading before the tab shows as the new tab it still is. */
private const val OPENING_TIMEOUT_MS = 10_000L

const val EDITING_SCRIM_TAG = "editing_scrim"
const val STATUS_BAR_EDGE_TAG = "status_bar_edge"
