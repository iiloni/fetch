package org.iloni.fetch.ui.browser

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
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
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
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
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.iloni.fetch.R
import org.iloni.fetch.appContainer
import org.iloni.fetch.appicon.AppIcons
import org.iloni.fetch.browser.AppLinkRequest
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.browser.BrowserTabsState
import org.iloni.fetch.browser.DarkSiteState
import org.iloni.fetch.browser.DesktopSiteState
import org.iloni.fetch.browser.SplitPair
import org.iloni.fetch.browser.SplitSide
import org.iloni.fetch.browser.TabBack
import org.iloni.fetch.browser.TabModel
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.CollapseStrategy
import org.iloni.fetch.core.data.settings.SettingsRepository
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.data.shortcuts.ShortcutRepository
import org.iloni.fetch.core.design.FetchGlassMode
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
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.EngineSessionState
import org.iloni.fetch.core.engine.LinkKind
import org.iloni.fetch.core.engine.RenderBackend
import org.iloni.fetch.downloads.FetchDownloadManager
import org.iloni.fetch.tier.LayoutTier
import org.iloni.fetch.tier.LayoutTierPolicy
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.BackPreviewSurface
import org.iloni.fetch.ui.BackStep
import org.iloni.fetch.ui.BackStepHandler
import org.iloni.fetch.ui.DismissScrim
import org.iloni.fetch.ui.LocalFavicons
import org.iloni.fetch.ui.bar.AddressLabel
import org.iloni.fetch.ui.bar.AddressSlide
import org.iloni.fetch.ui.bar.AddressSuggestions
import org.iloni.fetch.ui.bar.BarActions
import org.iloni.fetch.ui.bar.BarAnchor
import org.iloni.fetch.ui.bar.BarCollapse
import org.iloni.fetch.ui.bar.BarEdge
import org.iloni.fetch.ui.bar.BarMode
import org.iloni.fetch.ui.bar.BrowserBar
import org.iloni.fetch.ui.bar.FindChrome
import org.iloni.fetch.ui.bar.NavigationChrome
import org.iloni.fetch.ui.bar.PageChrome
import org.iloni.fetch.ui.bar.PageSecurity
import org.iloni.fetch.ui.bar.ScrollCollapsePolicy
import org.iloni.fetch.ui.bar.TabStripGroup
import org.iloni.fetch.ui.bar.TabStripItem
import org.iloni.fetch.ui.bar.addressLabel
import org.iloni.fetch.ui.bar.barEdgeVisible
import org.iloni.fetch.ui.bar.barMode
import org.iloni.fetch.ui.bar.navigationPillVisible
import org.iloni.fetch.ui.extensions.AdBlockerBanner
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.library.LibraryRepositories
import org.iloni.fetch.ui.library.addMissing
import org.iloni.fetch.ui.library.rememberLibraryWriter
import org.iloni.fetch.ui.library.toggle
import org.iloni.fetch.ui.peek.LinkMenu
import org.iloni.fetch.ui.peek.LinkMenuActions
import org.iloni.fetch.ui.peek.PeekActions
import org.iloni.fetch.ui.peek.PeekSheet
import org.iloni.fetch.ui.peek.copyLink
import org.iloni.fetch.ui.rememberBackPreview
import org.iloni.fetch.ui.sites.ActiveSite
import org.iloni.fetch.ui.splash.SplashHandoff
import org.iloni.fetch.ui.split.PanePose
import org.iloni.fetch.ui.split.SplitActions
import org.iloni.fetch.ui.split.SplitDivider
import org.iloni.fetch.ui.split.SplitDropZone
import org.iloni.fetch.ui.split.SplitView
import org.iloni.fetch.ui.split.TabDragLayer
import org.iloni.fetch.ui.split.TabDragTarget
import org.iloni.fetch.ui.split.rememberTabDrag
import org.iloni.fetch.ui.tabs.RunNewTabEntrance
import org.iloni.fetch.ui.tabs.TabCard
import org.iloni.fetch.ui.tabs.TabGroupDialog
import org.iloni.fetch.ui.tabs.TabSwitcherCallbacks
import org.iloni.fetch.ui.tabs.TabSwitcherHost
import org.iloni.fetch.ui.tabs.asTabPictures
import org.iloni.fetch.ui.tabs.newTabStage
import org.iloni.fetch.ui.tabs.rememberNewTabEntrance
import org.iloni.fetch.ui.tabs.rememberTabSelection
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
 * Downloads sheet, and [onOpenSettings] the Settings row; without them the rows are left out.
 * In [pictureInPicture] only the page shows. While [covered] by another full screen
 * (Settings), the browser keeps everything as it is but hides from accessibility services,
 * gives up the keyboard, focus and Back, lets the status bar's icons follow the theme and holds
 * back its ad blocker banner. A cold start's [splash] is told when the first screen is settled,
 * and hands its icon to the new tab page's wordmark.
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
    onOpenSettings: (() -> Unit)? = null,
    covered: Boolean = false,
    splash: SplashHandoff? = null,
) {
    val tabs by controller.tabs.collectAsStateWithLifecycle()
    val session by controller.session.collectAsStateWithLifecycle()
    val browserSettings by settings.settings.collectAsStateWithLifecycle(initialValue = BrowserSettings())
    val page by session.collectState()
    val findState by key(session) { (session?.findState ?: NoFind).collectAsStateWithLifecycle() }
    val desktopSite by controller.desktopSite.collectAsStateWithLifecycle()
    val darkSite by controller.darkSite.collectAsStateWithLifecycle()
    val pairedSession by controller.pairedSession.collectAsStateWithLifecycle()
    val pairedPage by pairedSession.collectState()
    val linkMenu by controller.linkMenu.collectAsStateWithLifecycle()
    val peek by controller.peek.collectAsStateWithLifecycle()
    val appIcon by appIcons.current.collectAsStateWithLifecycle()
    val adBlocker by controller.extensions.adBlocker.collectAsStateWithLifecycle()

    val tier = LayoutTierPolicy.tier(window)
    // The small window of picture-in-picture is not a fold: the tabs come back to the tier they left.
    LaunchedEffect(controller, tier, pictureInPicture) { if (!pictureInPicture) controller.onTierChanged(tier) }

    val haptics = FetchTheme.haptics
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
    val tabSelection = rememberTabSelection()
    // The group whose name and color are being changed, from its header in the switcher or its label.
    var editedGroup by remember { mutableStateOf<String?>(null) }
    var switcherShowsPrivate by rememberSaveable { mutableStateOf(false) }
    var librarySheet by rememberSaveable { mutableStateOf<LibrarySheet?>(null) }
    // The menu opens from the pill, wherever the tier and side put it.
    val barAnchor = remember { BarAnchor() }
    val newTab = rememberNewTabEntrance()
    // Find in page lives with the session's highlights, which do not outlive this screen, so
    // it is not saved: leaving the screen clears the search (below).
    var finding by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf(TextFieldValue()) }
    val mode = barMode(editing = editing, finding = finding, collapsed = collapse.collapsed)

    // The keyboard the page asked for takes the bar away; the bar's own keyboard does not.
    val density = LocalDensity.current
    val ime = WindowInsets.ime
    val imeVisible by remember(ime, density) { derivedStateOf { ime.getBottom(density) > 0 } }
    var imeFromBar by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        snapshotFlow { imeVisible }.collect { visible -> if (!visible) imeFromBar = false }
    }
    val barHidden = pictureInPicture || page.isFullScreen || (imeVisible && !editing && !finding && !imeFromBar)

    fun releaseKeyboard() {
        focusManager.clearFocusQuietly(keyboard)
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

    // The tabs whose pages are on screen, as of the last change of page: one, or split view's two.
    val inSight = remember { mutableSetOf<String>() }
    // The page's scroll drives the collapse; collected here, not in composition, because it
    // changes every frame.
    LaunchedEffect(session) {
        val current = session
        val scrollY = current?.scroll?.value?.scrollY ?: 0
        // Moving between two panes is no new page: the bar stays as the user left it.
        if (tabs.activeTabId in inSight) collapse.movedTo(scrollY, collapsePolicy) else collapse.reset(scrollY)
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
        // The bar comes back quietly: no haptic, however it expands.
        launch {
            var placements = current.scroll.value.placements
            current.scroll.collect { scroll ->
                if (scroll.placements == placements) {
                    collapse.scrolledTo(scroll.scrollY, collapsePolicy)
                } else {
                    // A page put where it was left (reopened, gone back to) was not scrolled there.
                    placements = scroll.placements
                    collapse.reset(scroll.scrollY)
                }
            }
        }
        launch {
            current.events.collect { event ->
                if (event == EngineEvent.ShowToolbarRequested) collapse.expand()
            }
        }
    }

    // After the effect above, which asks what was in sight before the change.
    LaunchedEffect(tabs.activeTabId, tabs.split) {
        inSight.clear()
        inSight += listOfNotNull(tabs.activeTabId, tabs.pairedTab?.id)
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
        librarySheet = null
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

    fun openSwitcher() {
        menuOpen = false
        stopFinding()
        switcherShowsPrivate = tabs.isPrivate
        switcherOpen = true
        controller.refreshActiveThumbnail()
    }

    // A new tab opens on its new tab page, with the address bar ready (spec: New tab page).
    fun openNewTab(isPrivate: Boolean) {
        val opened = controller.openTab(isPrivate = isPrivate)
        // The switcher brings its own new tabs in; the others grow out of the pill, over the page
        // they leave, which the page stack keeps up meanwhile. A new tab page already showing is
        // the very same page: it stays where it is, rather than a copy sliding over it.
        val samePage =
            isPrivate == tabs.isPrivate && page.isBlank && tabs.activeTab?.isBlank != false && tabs.split == null
        if (!switcherOpen && (newTab.isRunning || !samePage)) {
            newTab.beginFromBar(pill = barAnchor.bounds, tabId = opened)
        }
        startEditing("")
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
            page = session,
            // Fetch's own new tab page sits over a blank page: nothing to refresh.
            enabled = !editing && !page.isBlank,
            isLoading = page.isLoading,
            onRefresh = { bypassCache -> controller.reload(bypassCache) },
        )

    for (visible in listOfNotNull(session, pairedSession)) {
        // Its own, so moving the focus between two panes tells neither page anything anew.
        key(visible) {
            ToolbarGeometry(
                session = visible,
                mode = mode,
                strategy = browserSettings.collapseStrategy,
                hidden = barHidden,
                // As the bar's state has it, menus and sheets aside, so fixed content does not jump under them.
                navigation = navigationPillVisible(mode, hasPage = !page.isBlank, chromeAtRest = !barHidden),
            )
        }
    }
    FullScreenSystemBars(page.isFullScreen)
    // The tab has a page on the way whose session has not reported it yet (a link from another app).
    val onItsWay = tabs.activeTab?.takeIf { page.isBlank && session != null && !it.isBlank }?.url
    var openingFailed by remember(tabs.activeTabId, onItsWay) { mutableStateOf(false) }
    LaunchedEffect(tabs.activeTabId, onItsWay) {
        if (onItsWay == null) return@LaunchedEffect
        // One that never starts (an address the engine cannot read) leaves the new tab page.
        delay(OPENING_TIMEOUT_MS)
        openingFailed = true
    }
    val openingUrl = onItsWay.takeUnless { openingFailed }
    val pictures = remember(controller) { controller.tabThumbnails.asTabPictures() }
    // Until saved tabs are back, the screen does not know yet whether a page is coming.
    val showNewTabPage = page.isBlank && openingUrl == null && (tabs.isRestored || tabs.activeTab != null)
    RunNewTabEntrance(newTab, showing = tabs.activeTabId.takeIf { showNewTabPage })
    // The tab switcher carries the page over itself, and a SurfaceView can be neither faded nor
    // stacked: the new page then shows at once, under its cover until it has drawn.
    var switcherWasOpen by remember { mutableStateOf(false) }
    SideEffect { switcherWasOpen = switcherOpen }
    val cutsPages =
        switcherOpen || switcherWasOpen || pictureInPicture || !renderBackend.supportsBackdropBlur
    val splitView = remember { SplitView() }
    val split = tabs.split?.takeIf { tier == LayoutTier.Expanded || pictureInPicture }
    val tabDrag =
        rememberTabDrag(
            view = splitView,
            target = rememberTabDragTarget(controller),
            enabled = tier == LayoutTier.Expanded && !cutsPages && !barHidden && !covered && mode == BarMode.Browsing,
        )
    splitView.isStill = cutsPages || tier != LayoutTier.Expanded || FetchTheme.motion.reducedMotion
    splitView.isMaximized = split != null && (page.isFullScreen || pictureInPicture)
    if (split != null) splitView.follow(split.ratio) else splitView.release()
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
                activeSide = split?.sideOf(tab.id)?.opposite ?: SplitSide.Left,
                ratio = splitView.ratio,
                inPlace = tabDrag.isLanding,
            )
        }
    val pageStack =
        rememberPageStack(
            PageContent(
                tabId = tabs.activeTabId,
                session = session,
                isPrivate = tabs.isPrivate,
                showsNewTabPage = showNewTabPage,
                opening = openingUrl != null,
            ),
            cut = cutsPages,
            arriving = newTab.bringsIn(tabs.activeTabId),
            beside = beside,
            still = splitView.isStill,
        )
    LaunchedEffect(split, pageStack) { if (split != null) tabDrag.onSplitShown() }
    // The panes are cards on Fetch's own background, below the status bar; so is a page making room.
    val framed by remember(pageStack) {
        derivedStateOf {
            !splitView.isMaximized && (splitView.lean != null || pageStack.layers.any { it.side != null })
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
            enabled = browserSettings.siteTint && !tabs.isPrivate && shown?.isPrivate == false && !switcherOpen,
            tab = shown?.tabId,
            hasPage = !showNewTabPage && !shownPage.isBlank,
            pageColor = pageColors?.let { it.veryTop ?: it.background },
        )
    val statusBarCovered = rememberStatusBarCovered(shownSession)
    val atPageTop by remember { derivedStateOf { statusBarCovered.floatValue < HALF_COVERED } }
    // Over the page the system bars' icons suit its colors; over Fetch's own screens, the theme.
    // Halfway through a swipe to another tab, the bars go over to its page.
    val leaning = pageStack.leaning
    val pageBehindBars = (leaning != null || statusBarEdge) && !covered && !switcherOpen
    val bottomColor = if (leaning != null) knownColors[leaning.tab.tabId]?.bottom else pageColors?.bottom
    val topColor =
        when {
            leaning != null -> leaning.topColor
            atPageTop -> pageColors?.veryTop
            else -> pageColors?.background
        }
    SystemBarIcons(
        overStatusBar = topColor.takeIf { pageBehindBars },
        overNavigationBar = bottomColor.takeIf { pageBehindBars && librarySheet == null && peek == null },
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
    val fullScreenBack = rememberBackPreview()
    val pageBack = rememberBackPreview()
    BackStepHandler(
        when {
            covered -> {
                null
            }

            menuOpen -> {
                BackStep(menuBack) { menuOpen = false }
            }

            librarySheet != null -> {
                BackStep(sheetBack) { librarySheet = null }
            }

            switcherOpen && tabSelection.isActive -> {
                BackStep(selectionBack) { tabSelection.end() }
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

            page.isFullScreen -> {
                BackStep(fullScreenBack) { session?.exitFullScreen() }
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
    // A SurfaceView's page cannot be moved with the finger, and with reduced motion none is.
    val pageCue = pageBack.takeUnless { cutsPages || FetchTheme.motion.reducedMotion }

    // Covered, nothing underneath keeps the keyboard or takes focus (below): keys and typing
    // go to the screen on top, not to the bar or a page field out of sight.
    LaunchedEffect(covered) { if (covered) releaseKeyboard() }
    LaunchedEffect(downloads) {
        downloads?.listRequests?.collect {
            releaseKeyboard()
            menuOpen = false
            switcherOpen = false
            controller.dismissLinkMenu()
            // It would cover the sheet.
            controller.closePeek()
            librarySheet = LibrarySheet.Downloads
        }
    }

    val searchTemplate = browserSettings.searchEngine.searchTemplate
    val label = addressLabel(openingUrl ?: page.url, searchTemplate)
    val chrome =
        PageChrome(
            label = label,
            security = page.security,
            isLoading = page.isLoading,
            progress = page.progress,
            tabTitle = page.title.ifBlank { (label as? AddressLabel.Host)?.host.orEmpty() },
        )
    val stripGroups =
        tabs.groups.associate { group ->
            val count = tabs.tabs.count { it.groupId == group.id }
            group.id to TabStripGroup(group.id, group.name, group.color, group.isCollapsed, count)
        }
    val stripTabs =
        tabs.tabs.map { tab ->
            TabStripItem(
                id = tab.id,
                title = tab.displayTitle(searchTemplate),
                isActive = tab.id == tabs.activeTabId,
                host = (addressLabel(tab.url, searchTemplate) as? AddressLabel.Host)?.host.orEmpty(),
                url = tab.url,
                inSplit = split?.contains(tab.id) == true,
                group = stripGroups[tab.groupId],
            )
        }
    val activeIndex = tabs.tabs.indexOfFirst { it.id == tabs.activeTabId }

    fun neighbor(delta: Int): PageNeighbor? {
        if (activeIndex < 0) return null
        val tab = tabs.tabs.getOrNull(activeIndex + delta) ?: return null
        val item = stripTabs[activeIndex + delta]
        return PageNeighbor(
            tabId = tab.id,
            isPrivate = tab.isPrivate,
            showsNewTabPage = tab.isBlank,
            card = TabCard(tab.id, item.title, item.host, isActive = false, url = tab.url),
            topColor = knownColors[tab.id]?.takeIf { it.url == tab.url }?.background,
        )
    }
    val pageSwipes =
        rememberPageSwipes(
            stack = pageStack,
            pictures = pictures,
            previous = neighbor(-1),
            next = neighbor(1),
            enabled = !cutsPages,
        )

    fun neighborChrome(delta: Int): PageChrome? {
        if (activeIndex < 0) return null
        val tab = tabs.tabs.getOrNull(activeIndex + delta) ?: return null
        return PageChrome(
            label = addressLabel(tab.url, searchTemplate),
            // Only what the engine says of a page it has open: an address alone proves nothing.
            security = controller.pageOf(tab.id)?.security ?: PageSecurity.None,
        )
    }
    val nextIsRight = LocalLayoutDirection.current == LayoutDirection.Ltr
    val addressOffset =
        remember(pageStack) { { pageStack.current?.let { it.slot - pageStack.slide.position } ?: 0f } }
    val addresses =
        AddressSlide(
            left = neighborChrome(if (nextIsRight) -1 else 1),
            right = neighborChrome(if (nextIsRight) 1 else -1),
            offset = addressOffset,
        )

    CompositionLocalProvider(
        LocalFavicons provides controller.favicons,
        LocalFetchGlassState provides rememberHazeState(),
        LocalFetchGlassWash provides siteTint,
        // Fetch's own new tab page can always be blurred; a page only through a TextureView.
        // The live blur setting turns it off everywhere, for the plain tint.
        LocalFetchGlassBlurEnabled provides
            (browserSettings.preferLiveBlur && (renderBackend.supportsBackdropBlur || page.isBlank)),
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
                    onPull = pull::onPull,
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
                        )
                    },
                    modifier = Modifier.fillMaxSize(),
                    split = splitView,
                    onFocusPane = controller::selectTab,
                    back = pageCue,
                )
            }
            // It slides with its page. The page a swipe brings in has its own, which fades in over
            // its face's rather than from the color of the page before it.
            val shownSlot = pageStack.shown?.slot ?: 0
            key(shownSlot) {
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
                    )
                }
            }
            // Held, over everything; landing, under the bar and the page's blurred end, as its page will be.
            TabDragLayer(tabDrag, splitView, tabs.isPrivate, pictures)
            BarEdge(
                visible =
                    barEdgeVisible(
                        mode,
                        hasPage = shownSession != null && !shownPage.isBlank,
                        // The menu and sheets leave it be: the bar stays where it is under them.
                        pageInView =
                            !barHidden && !imeVisible && !switcherOpen && !covered &&
                                // Without a live blur it is one page's color, and there are two.
                                (!framed || glass.mode == FetchGlassMode.Blur),
                    ),
                anchor = barAnchor,
                modifier = Modifier.align(Alignment.BottomCenter),
                pageColor = bottomColor.takeUnless { framed },
            )
            PullRefreshIndicator(
                pull.state,
                Modifier.align(Alignment.TopCenter).absoluteOffset {
                    // Over the pane it refreshes, whose side is the same in every layout direction.
                    val side = pageStack.current?.side.takeUnless { splitView.isMaximized }
                    val pane = side?.let { splitView.area.bounds(PanePose.pane(it, splitView.liveRatio)) }
                    IntOffset(pane?.let { (it.center.x - splitView.area.width / 2).roundToInt() } ?: 0, 0)
                },
            )
            SplitDropZone(tabDrag, splitView, tabs.isPrivate)
            SplitDivider(
                view = splitView,
                visible =
                    split != null && !splitView.isMaximized && !switcherOpen && !covered && librarySheet == null &&
                        !tabDrag.isLanding,
                focused = split?.sideOf(tabs.activeTabId.orEmpty()) ?: SplitSide.Left,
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
                    ),
            )
            if (editing && !showNewTabPage) {
                // A tap outside the bar ends editing.
                DismissScrim(onDismiss = ::stopEditing, modifier = Modifier.testTag(EDITING_SCRIM_TAG))
            }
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
            // Over the page, above the pill, the banner and Back / Forward step aside for the
            // chrome's other layers.
            val chromeAtRest =
                (mode == BarMode.Browsing || mode == BarMode.Collapsed) &&
                    !barHidden && !menuOpen && !switcherOpen && librarySheet == null && !covered &&
                    linkMenu == null && peek == null
            val navigationShown = navigationPillVisible(mode, hasPage = session != null && !page.isBlank, chromeAtRest)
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
                            onStartEditing = { startEditing(if (page.isBlank) openingUrl.orEmpty() else page.url) },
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
                            onToggleGroup = { id ->
                                haptics.tabSwitch()
                                controller.toggleGroup(id)
                            },
                            onEditGroup = { id -> editedGroup = id },
                            onMenu = {
                                switcherOpen = false
                                menuOpen = true
                            },
                            onSwipeToTab = { delta ->
                                if (controller.selectAdjacentTab(delta)) collapse.expand()
                            },
                            onSwipeUp = ::openSwitcher,
                            onFindQueryChange = { value ->
                                val changed = value.text != findQuery.text
                                findQuery = value
                                if (changed) session?.findInPage(value.text)
                            },
                            onFindNext = { session?.findNext() },
                            onFindPrevious = { session?.findPrevious() },
                            onFindClose = ::stopFinding,
                            onBack = { tabBack?.invoke() },
                            onForward = controller::goForward,
                        ),
                    modifier = Modifier.align(Alignment.BottomCenter),
                    tabCount = tabs.tabs.size.coerceAtLeast(1),
                    isPrivate = tabs.isPrivate,
                    tabs = stripTabs,
                    hidden = barHidden,
                    find =
                        FindChrome(
                            query = findQuery,
                            currentMatch = findState.currentMatch,
                            totalMatches = findState.totalMatches,
                            // Counts that do not answer the query in the field yet are marked as such.
                            searching = findState.isSearching || findState.query != findQuery.text,
                        ),
                    hasPreviousTab = activeIndex > 0,
                    hasNextTab = activeIndex in 0 until tabs.tabs.lastIndex,
                    anchor = barAnchor,
                    navigation =
                        NavigationChrome(
                            shown = navigationShown,
                            canGoBack = tabBack != null,
                            canGoForward = page.canGoForward,
                        ),
                    swipeFollower = pageSwipes,
                    addresses = addresses,
                    lift = tabDrag,
                )
            }
            // Above Back / Forward while they show, so the two never overlap.
            val bannerLift by animateDpAsState(
                if (navigationShown) FetchTheme.spacing.touchTarget + FetchTheme.spacing.pillMargin else 0.dp,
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
                            bottom = FetchTheme.spacing.pillHeight + FetchTheme.spacing.pillMargin * 2 + bannerLift,
                        ).widthIn(max = BANNER_MAX_WIDTH),
            )
            val write = rememberLibraryWriter()
            val resources = LocalResources.current
            TabSwitcherHost(
                open = switcherOpen,
                tabs = tabs,
                showingPrivate = switcherShowsPrivate,
                callbacks =
                    TabSwitcherCallbacks(
                        onSelect = controller::selectTab,
                        onClose = controller::closeTabs,
                        onNewTab = ::openNewTab,
                        onShowPrivate = { switcherShowsPrivate = it },
                        onDismiss = { switcherOpen = false },
                        onGroup = { ids, name, color -> controller.groupTabs(ids, name, color) },
                        onAddToGroup = { ids, id -> controller.addToGroup(ids, id) },
                        onRemoveFromGroup = { ids -> controller.removeFromGroup(ids) },
                        onToggleGroup = { id -> controller.toggleGroup(id) },
                        onEditGroup = { id -> editedGroup = id },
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
            )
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
                            // Reset as a page starts loading, before the new one's is known.
                            isSecure = page.isSecure.takeIf { it || !page.isLoading },
                            isDarkPaused = darkSite.isPaused,
                            isLoading = page.isLoading,
                        )
                    },
                isPrivate = tabs.isPrivate,
                back = sheetBack,
                takesBack = !covered,
            )
            val splits = tier == LayoutTier.Expanded
            LinkMenu(
                request = linkMenu.takeUnless { covered || pictureInPicture },
                actions =
                    LinkMenuActions(
                        onPeek = { controller.peekAt(it.url) },
                        onOpenTab = {
                            controller.openLinkInNewTab(it.url)
                            haptics.confirm()
                            // The strip shows the new tab; the pill only counts it.
                            if (!splits) Toast.makeText(context, R.string.link_opened, Toast.LENGTH_SHORT).show()
                        },
                        onOpenSplit =
                            if (splits) {
                                { link ->
                                    haptics.confirm()
                                    controller.openLinkInSplit(link.url)
                                }
                            } else {
                                null
                            },
                        onCopy = { copyLink(context, it.url, isPrivate = tabs.isPrivate) },
                        onShare = { shareLink(context, it.text, it.url) },
                        onDismiss = controller::dismissLinkMenu,
                    ),
            )
            PeekSheet(
                peek = peek.takeUnless { pictureInPicture },
                actions =
                    PeekActions(
                        onClose = controller::closePeek,
                        onPromote = {
                            haptics.confirm()
                            controller.promotePeek()
                        },
                        onSplit =
                            if (splits) {
                                {
                                    haptics.confirm()
                                    controller.promotePeek(beside = true)
                                }
                            } else {
                                null
                            },
                    ),
                backend = renderBackend,
                takesBack = !covered,
            )
            // Composed until it has gone back into its button, a moment after it closes.
            val menu = rememberFetchPopover(menuOpen, back = { menuBack.progress })
            if (menu.isPresent) {
                BackPreviewSurface(menuBack, menuOpen)
                // Null until the repository answers, so the star never acts on a guess.
                val stored by remember(library, page.url) {
                    if (page.isBlank) flowOf(false) else library.bookmarks.isBookmarked(page.url)
                }.collectAsStateWithLifecycle(initialValue = null)
                // What the last tap asked for, until the repository shows it: the star shows it
                // at once, and a second tap meanwhile is ignored rather than writing twice.
                var requested by remember(page.url) { mutableStateOf<Boolean?>(null) }
                LaunchedEffect(stored) { if (requested == stored) requested = null }
                val bookmarked = requested ?: stored ?: false
                val writeBookmark = rememberLibraryWriter()
                val hooks =
                    MenuHooks(
                        isOpen = { menuOpen },
                        onClose = { menuOpen = false },
                        onNewTab = ::openNewTab,
                        onShare = { shareLink(context, page.title, page.url) },
                        onToggleBookmark = toggle@{
                            if (!menuOpen) return@toggle
                            val current = stored ?: return@toggle
                            if (requested != null) return@toggle
                            val url = page.url
                            val title = page.title.ifBlank { chrome.tabTitle }
                            requested = !current
                            haptics.confirm()
                            writeBookmark {
                                try {
                                    library.bookmarks.toggle(url, title, current)
                                } catch (error: Exception) {
                                    // The star goes back to what is stored; the writer logs the failure.
                                    requested = null
                                    throw error
                                }
                            }
                        },
                        onOpenSheet = { librarySheet = it },
                        onFind = ::startFinding,
                        onOpenDownloads = { librarySheet = LibrarySheet.Downloads }.takeIf { downloads != null },
                        onOpenSettings = onOpenSettings,
                    )
                OverflowMenu(
                    actions = menuActions(page, bookmarked, controller, hooks),
                    items = menuItems(page, tabs, session != null, desktopSite, darkSite, controller, hooks),
                    side = if (tier == LayoutTier.Expanded) browserSettings.urlPillSide else UrlPillSide.Right,
                    popover = menu,
                    onDismiss = { menuOpen = false },
                    anchor = barAnchor,
                )
            }
            pendingAppLink?.takeIf { it.isPrivate }?.let { request ->
                AppLinkDialog(
                    onOpen = { openApp(request) },
                    onStay = { controller.finishAppLink(request, opened = false) },
                )
            }
        }
    }
}

/** What the strip's tab drag acts on. */
@Composable
private fun rememberTabDragTarget(controller: BrowserController): TabDragTarget {
    // The stack is composed after the drag that reads it, so the page is awaited by its session.
    return remember(controller) {
        object : TabDragTarget {
            override val activeTabId: String? get() = controller.tabs.value.activeTabId
            override val split: SplitPair? get() = controller.tabs.value.split

            override fun drop(
                tabId: String,
                side: SplitSide,
            ): Boolean = controller.openInSplit(tabId, side)

            override suspend fun awaitPage(tabId: String) {
                val session = controller.session.value ?: return
                combine(session.state, session.surfacePainted) { page, painted ->
                    page.isBlank || (page.hasPainted && painted)
                }.first { it }
            }
        }
    }
}

/** A tab's name in the strip and the switcher: its title, else what the pill would show. */
private fun TabModel.displayTitle(searchTemplate: String): String =
    title.ifBlank {
        when (val label = addressLabel(url, searchTemplate)) {
            AddressLabel.Empty -> ""
            is AddressLabel.Host -> label.host
            is AddressLabel.Search -> label.query
            is AddressLabel.Raw -> label.text
        }
    }

/** What the menu's rows do beyond the controller's own calls. A null hook leaves its row out. */
private class MenuHooks(
    val isOpen: () -> Boolean,
    val onClose: () -> Unit,
    val onNewTab: (isPrivate: Boolean) -> Unit,
    val onShare: () -> Unit,
    val onToggleBookmark: () -> Unit,
    val onOpenSheet: (LibrarySheet) -> Unit,
    val onFind: () -> Unit,
    val onOpenDownloads: (() -> Unit)?,
    val onOpenSettings: (() -> Unit)?,
) {
    /**
     * Runs [run] after closing the menu. Only once: a second tap can arrive before the menu has
     * drawn itself closed, and does nothing.
     */
    fun closing(run: () -> Unit): () -> Unit =
        {
            if (isOpen()) {
                onClose()
                run()
            }
        }
}

/** The icon row along the top of the menu: forward, reload or stop, share and the bookmark star. */
@Composable
private fun menuActions(
    page: EngineSessionState,
    bookmarked: Boolean,
    controller: BrowserController,
    hooks: MenuHooks,
): List<MenuAction> {
    val onWeb = !page.isBlank && LinkKind.of(page.url) == LinkKind.Web
    return listOf(
        MenuAction(
            label = stringResource(R.string.menu_forward),
            icon = FetchIcons.ArrowForward,
            onClick = hooks.closing(controller::goForward),
            enabled = page.canGoForward,
            tag = MENU_FORWARD_TAG,
        ),
        if (page.isLoading) {
            MenuAction(
                label = stringResource(R.string.menu_stop),
                icon = FetchIcons.Close,
                onClick = hooks.closing(controller::stop),
                tag = MENU_RELOAD_TAG,
            )
        } else {
            MenuAction(
                label = stringResource(R.string.menu_reload),
                icon = FetchIcons.Refresh,
                onClick = hooks.closing(controller::reload),
                enabled = !page.isBlank,
                tag = MENU_RELOAD_TAG,
            )
        },
        MenuAction(
            label = stringResource(R.string.menu_share),
            icon = FetchIcons.Share,
            onClick = hooks.closing(hooks.onShare),
            enabled = onWeb,
            tag = MENU_SHARE_TAG,
        ),
        // The star stays open, so the change shows on it.
        MenuAction(
            label = stringResource(if (bookmarked) R.string.menu_bookmark_remove else R.string.menu_bookmark_add),
            icon = if (bookmarked) FetchIcons.StarFilled else FetchIcons.Star,
            onClick = hooks.onToggleBookmark,
            enabled = onWeb,
            active = bookmarked,
            tag = MENU_BOOKMARK_TAG,
        ),
    )
}

@Composable
private fun menuItems(
    page: EngineSessionState,
    tabs: BrowserTabsState,
    hasSession: Boolean,
    desktopSite: DesktopSiteState,
    darkSite: DarkSiteState,
    controller: BrowserController,
    hooks: MenuHooks,
): List<MenuItem> {
    val hasPage = hasSession && !page.isBlank
    return buildList {
        add(
            MenuItem(
                stringResource(R.string.menu_new_tab),
                FetchIcons.Plus,
                hooks.closing { hooks.onNewTab(false) },
                tag = MENU_NEW_TAB_TAG,
            ),
        )
        add(
            MenuItem(
                stringResource(R.string.menu_new_private_tab),
                FetchIcons.Private,
                hooks.closing { hooks.onNewTab(true) },
                tag = MENU_NEW_PRIVATE_TAB_TAG,
            ),
        )
        add(
            MenuItem(
                stringResource(R.string.menu_bookmarks),
                FetchIcons.Bookmarks,
                hooks.closing { hooks.onOpenSheet(LibrarySheet.Bookmarks) },
                tag = MENU_BOOKMARKS_TAG,
            ),
        )
        add(
            MenuItem(
                stringResource(R.string.menu_history),
                FetchIcons.History,
                hooks.closing { hooks.onOpenSheet(LibrarySheet.History) },
                tag = MENU_HISTORY_TAG,
            ),
        )
        hooks.onOpenDownloads?.let { open ->
            add(
                MenuItem(
                    stringResource(R.string.menu_downloads),
                    FetchIcons.Download,
                    hooks.closing(open),
                    tag = MENU_DOWNLOADS_TAG,
                ),
            )
        }
        add(
            MenuItem(
                stringResource(R.string.menu_find),
                FetchIcons.Search,
                hooks.closing(hooks.onFind),
                enabled = hasPage,
                tag = MENU_FIND_TAG,
            ),
        )
        add(
            MenuItem(
                label = stringResource(R.string.menu_desktop),
                icon = FetchIcons.Desktop,
                onClick = hooks.closing(controller::toggleDesktopMode),
                enabled = hasPage,
                checked = page.desktopMode,
                tag = MENU_DESKTOP_TAG,
                detail =
                    when {
                        !hasPage || desktopSite.origin == null -> null
                        desktopSite.isOverridden -> stringResource(R.string.menu_desktop_overridden)
                        else -> stringResource(R.string.menu_desktop_automatic)
                    },
            ),
        )
        add(
            MenuItem(
                label = stringResource(R.string.menu_dark_page),
                icon = FetchIcons.Moon,
                onClick = hooks.closing(controller::toggleDarkPage),
                enabled = hasPage && darkSite.origin != null && !darkSite.isPaused,
                checked = darkSite.isDarkened,
                tag = MENU_DARK_PAGE_TAG,
                detail =
                    when {
                        !hasPage || darkSite.origin == null -> null
                        darkSite.isPaused -> stringResource(R.string.menu_dark_page_paused)
                        darkSite.isOverridden -> stringResource(R.string.menu_dark_page_overridden)
                        else -> stringResource(R.string.menu_dark_page_automatic)
                    },
            ),
        )
        add(
            MenuItem(
                stringResource(R.string.menu_site_settings),
                FetchIcons.Site,
                hooks.closing { hooks.onOpenSheet(LibrarySheet.Site) },
                enabled = hasPage && desktopSite.origin != null,
                tag = MENU_SITE_TAG,
            ),
        )
        hooks.onOpenSettings?.let { open ->
            add(
                MenuItem(
                    stringResource(R.string.menu_settings),
                    FetchIcons.Settings,
                    hooks.closing(open),
                    tag = MENU_SETTINGS_TAG,
                ),
            )
        }
        add(
            MenuItem(
                label = stringResource(R.string.menu_close_tab),
                icon = FetchIcons.Close,
                onClick = hooks.closing { tabs.activeTabId?.let { controller.closeTab(it) } },
                enabled = tabs.activeTab != null,
                tag = MENU_CLOSE_TAB_TAG,
            ),
        )
        if (tabs.isPrivate) {
            add(
                MenuItem(
                    stringResource(R.string.menu_close_private_tabs),
                    null,
                    hooks.closing(controller::closeAllPrivateTabs),
                    tag = MENU_CLOSE_PRIVATE_TABS_TAG,
                ),
            )
        }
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
        context.startActivity(Intent.createChooser(send, context.getString(R.string.menu_share_chooser)))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.menu_share_none, Toast.LENGTH_SHORT).show()
    }
}

/**
 * Tells the engine how much of the bottom of the page the bar takes, so `position: fixed`
 * content at the bottom stays above it: the full bar at most, with the Back / Forward pill
 * above it while that shows ([navigation]), less while collapsed.
 */
@Composable
private fun ToolbarGeometry(
    session: EngineSession?,
    mode: BarMode,
    strategy: CollapseStrategy,
    hidden: Boolean,
    navigation: Boolean,
) {
    if (session == null) return
    val density = LocalDensity.current
    val spacing = FetchTheme.spacing
    val navigationBar = WindowInsets.navigationBars.getBottom(density)
    val bar = navigationBar + with(density) { (spacing.pillHeight + spacing.pillMargin * 2).roundToPx() }
    val navigationPill = with(density) { (spacing.touchTarget + spacing.pillMargin).roundToPx() }
    val full = bar + navigationPill
    val mini = navigationBar + with(density) { (spacing.touchTarget + spacing.pillMargin * 2).roundToPx() }
    val visible =
        when {
            hidden -> navigationBar
            mode != BarMode.Collapsed -> bar + if (navigation) navigationPill else 0
            strategy == CollapseStrategy.Hide -> navigationBar
            else -> mini
        }
    LaunchedEffect(session, full) { session.setDynamicToolbarMaxHeight(full) }
    LaunchedEffect(session, full, visible) { session.setVisibleToolbarHeight(visible) }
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

private val EngineSessionState.security: PageSecurity
    get() =
        when {
            isBlank -> PageSecurity.None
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

private data class PageColors(
    val url: String,
    /** The page's own background along its very top; null for a page not seen there yet. */
    val veryTop: Color?,
    /** The page's background at its top, and what was at its bottom, where they were last read. */
    val background: Color,
    val bottom: Color,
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

private val NoFind: StateFlow<EngineFindState> = MutableStateFlow(EngineFindState())
private val BANNER_MAX_WIDTH = 560.dp

/** How long a page must stay still before its colors are read. */
private const val PAGE_SETTLE_MS = 150L

/** How often its colors are read while it scrolls. */
private const val PAGE_SCROLL_SAMPLE_MS = 150L

/** When to read them again, for what a page paints after it loads or stops. */
private const val PAGE_REPAINT_MS = 1_000L

/** Enough tabs' page colors to come back to; more are read again when shown. */
private const val REMEMBERED_PAGE_COLORS = 32

/** Past half covered, the status bar is more glass than the page's color. */
private const val HALF_COVERED = 0.5f

/** The luminance at which black and white text contrast equally with a color. */
private const val EQUAL_CONTRAST_LUMINANCE = 0.179f
private const val ENGINE_WARM_UP_DELAY_MS = 300L

/** How long a link may take to start loading before the tab shows as the new tab it still is. */
private const val OPENING_TIMEOUT_MS = 10_000L

const val EDITING_SCRIM_TAG = "editing_scrim"
const val STATUS_BAR_EDGE_TAG = "status_bar_edge"
