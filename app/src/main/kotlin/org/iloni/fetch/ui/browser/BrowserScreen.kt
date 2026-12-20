package org.iloni.fetch.ui.browser

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.iloni.fetch.R
import org.iloni.fetch.ReleaseChannel
import org.iloni.fetch.appContainer
import org.iloni.fetch.browser.AppLinkRequest
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.browser.BrowserTabsState
import org.iloni.fetch.browser.TabBack
import org.iloni.fetch.browser.TabModel
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.CollapseStrategy
import org.iloni.fetch.core.data.settings.SettingsRepository
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.data.shortcuts.ShortcutRepository
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.LocalFetchGlassBlurEnabled
import org.iloni.fetch.core.design.LocalFetchGlassState
import org.iloni.fetch.core.design.fetchGlassSource
import org.iloni.fetch.core.engine.EngineEvent
import org.iloni.fetch.core.engine.EngineInfo
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.EngineSessionState
import org.iloni.fetch.core.engine.EngineSurface
import org.iloni.fetch.tier.LayoutTier
import org.iloni.fetch.tier.LayoutTierPolicy
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.DismissScrim
import org.iloni.fetch.ui.bar.AddressLabel
import org.iloni.fetch.ui.bar.BarActions
import org.iloni.fetch.ui.bar.BarMode
import org.iloni.fetch.ui.bar.BrowserBar
import org.iloni.fetch.ui.bar.PageChrome
import org.iloni.fetch.ui.bar.PageSecurity
import org.iloni.fetch.ui.bar.ScrollCollapse
import org.iloni.fetch.ui.bar.TabStripItem
import org.iloni.fetch.ui.bar.addressLabel
import org.iloni.fetch.ui.debug.DebugPanel
import org.iloni.fetch.ui.debug.DebugPanelActions
import org.iloni.fetch.ui.debug.DebugPanelState
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.tabs.TabSwitcherCallbacks
import org.iloni.fetch.ui.tabs.TabSwitcherHost
import org.iloni.fetch.ui.tabs.asTabPictures

/**
 * The browser: the page edge to edge, the bar floating over it in the window's tier, and the
 * menu, pull-to-refresh and back handling around them. State that must outlive the activity
 * lives in [controller]; what is here is the chrome's own state.
 *
 * [window] decides the tier (ADR 0003). [showDebugTools] adds Milestone 1's debug panel to
 * the menu. [appLauncher] starts links that belong to other apps, and [onReturnToApp] leaves
 * Fetch for the app that sent a tab's link (both default to the activity's). The new tab
 * page's pinned [shortcuts] default to the app's. In [pictureInPicture] only the page shows.
 */
@Composable
fun BrowserScreen(
    controller: BrowserController,
    settings: SettingsRepository,
    engine: EngineInfo,
    channel: ReleaseChannel,
    window: WindowGeometry,
    modifier: Modifier = Modifier,
    showDebugTools: Boolean = false,
    appLauncher: ExternalAppLauncher? = null,
    onReturnToApp: (() -> Unit)? = null,
    pictureInPicture: Boolean = false,
    shortcuts: ShortcutRepository = LocalContext.current.appContainer.shortcuts,
) {
    val tabs by controller.tabs.collectAsStateWithLifecycle()
    val session by controller.session.collectAsStateWithLifecycle()
    val debug by controller.debug.collectAsStateWithLifecycle()
    val browserSettings by settings.settings.collectAsStateWithLifecycle(initialValue = BrowserSettings())
    val page by (session?.state ?: NoSession).collectAsStateWithLifecycle()
    val latestPage by rememberUpdatedState(page)

    val tier = LayoutTierPolicy.tier(window, debug.tierOverride)
    LaunchedEffect(controller, tier) { controller.onTierChanged(tier) }

    val haptics = FetchTheme.haptics
    val context = LocalContext.current
    val activity = LocalActivity.current
    val launcher = appLauncher ?: remember(context) { contextAppLauncher(context) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()

    var collapse by remember { mutableStateOf(ScrollCollapse()) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var editor by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    var switcherOpen by rememberSaveable { mutableStateOf(false) }
    var switcherShowsPrivate by rememberSaveable { mutableStateOf(false) }
    var debugOpen by rememberSaveable { mutableStateOf(false) }
    val mode =
        when {
            editing -> BarMode.Editing
            collapse.collapsed -> BarMode.Collapsed
            else -> BarMode.Browsing
        }

    // The page's scroll drives the collapse; collected here, not in composition, because it
    // changes every frame.
    LaunchedEffect(session) {
        val current = session
        collapse = ScrollCollapse(scrollY = current?.scroll?.value?.scrollY ?: 0)
        if (current == null) return@LaunchedEffect
        launch {
            current.scroll.collect { scroll ->
                val next = collapse.scrolledTo(scroll.scrollY)
                if (collapse.collapsed && !next.collapsed && scroll.deltaY < 0) haptics.pillSnap()
                collapse = next
            }
        }
        launch {
            current.events.collect { event ->
                if (event == EngineEvent.ShowToolbarRequested) collapse = collapse.expanded()
            }
        }
    }

    // While the bar edits, the engine starts, so the first page loads sooner. Waiting for the
    // morph to settle keeps the engine's start off its frames.
    LaunchedEffect(editing) {
        if (editing) {
            delay(ENGINE_WARM_UP_DELAY_MS)
            controller.openSession()
        }
    }

    // The keyboard the page asked for takes the bar away; the bar's own keyboard does not.
    val density = LocalDensity.current
    val ime = WindowInsets.ime
    val imeVisible by remember(ime, density) { derivedStateOf { ime.getBottom(density) > 0 } }
    var imeFromBar by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        snapshotFlow { imeVisible }.collect { visible -> if (!visible) imeFromBar = false }
    }
    val barHidden = pictureInPicture || page.isFullScreen || (imeVisible && !editing && !imeFromBar)

    fun stopEditing() {
        editing = false
        collapse = collapse.expanded()
        focusManager.clearFocusQuietly(keyboard)
        // No soft keyboard came up for the bar (a hardware keyboard): the next one is the page's.
        if (!imeVisible) imeFromBar = false
    }

    fun startEditing(text: String) {
        editor = TextFieldValue(text, TextRange(0, text.length))
        editing = true
        imeFromBar = true
        menuOpen = false
        switcherOpen = false
    }

    // A new tab opens on its new tab page, with the address bar ready (spec: New tab page).
    fun openNewTab(isPrivate: Boolean) {
        controller.openTab(isPrivate = isPrivate)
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

    val pull = remember(density) { PullRefreshState(thresholdPx = with(density) { PULL_THRESHOLD.toPx() }) }
    LaunchedEffect(pull.isRefreshing) {
        if (!pull.isRefreshing) return@LaunchedEffect
        // A reload that never starts (nothing to reload) must not leave the spinner up.
        withTimeoutOrNull(RELOAD_START_TIMEOUT_MS) { snapshotFlow { latestPage.isLoading }.first { it } }
        snapshotFlow { latestPage.isLoading }.first { !it }
        pull.onRefreshFinished()
    }

    ToolbarGeometry(session = session, mode = mode, strategy = browserSettings.collapseStrategy, hidden = barHidden)
    FullScreenSystemBars(page.isFullScreen)

    // Back (spec: Gestures): the chrome's own layers, then the page's history, then the tab
    // that opened this one or the app that sent it, then out of Fetch.
    val backAction: (() -> Unit)? =
        when {
            debugOpen -> ({ debugOpen = false })

            menuOpen -> ({ menuOpen = false })

            switcherOpen -> ({ switcherOpen = false })

            editing -> ({ stopEditing() })

            page.isFullScreen -> ({ session?.exitFullScreen() })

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
    BackHandler(enabled = backAction != null) { backAction?.invoke() }

    val searchTemplate = browserSettings.searchEngine.searchTemplate
    val label = addressLabel(page.url, searchTemplate)
    val chrome =
        PageChrome(
            label = label,
            security =
                when {
                    page.isBlank -> PageSecurity.None
                    page.isSecure -> PageSecurity.Secure
                    page.url.startsWith("http:", ignoreCase = true) -> PageSecurity.NotSecure
                    else -> PageSecurity.None
                },
            isLoading = page.isLoading,
            progress = page.progress,
            tabTitle = page.title.ifBlank { (label as? AddressLabel.Host)?.host.orEmpty() },
        )
    // Until saved tabs are back, the screen does not know yet whether a page is coming.
    val showNewTabPage = page.isBlank && (tabs.isRestored || tabs.activeTab != null)
    val stripTabs =
        tabs.tabs.map { tab ->
            TabStripItem(id = tab.id, title = tab.displayTitle(searchTemplate), isActive = tab.id == tabs.activeTabId)
        }

    CompositionLocalProvider(
        LocalFetchGlassState provides rememberHazeState(),
        // Fetch's own new tab page can always be blurred; a page only through a TextureView.
        // The live blur setting turns it off everywhere, for the plain tint.
        LocalFetchGlassBlurEnabled provides
            (browserSettings.preferLiveBlur && (debug.renderBackend.supportsBackdropBlur || page.isBlank)),
    ) {
        val glass = FetchTheme.glass
        val colors = FetchTheme.colors
        Box(
            modifier =
                modifier.fillMaxSize().background(
                    if (tabs.isPrivate) colors.privateSurface else colors.background,
                ),
        ) {
            Box(Modifier.fillMaxSize().fetchGlassSource(glass)) {
                session?.let { current ->
                    EngineSurface(
                        session = current,
                        modifier = Modifier.fillMaxSize(),
                        backend = debug.renderBackend,
                        // Fetch's own new tab page sits over a blank page: nothing to refresh.
                        onPull = { distance ->
                            if (!editing && !page.isBlank && pull.onPull(distance)) haptics.pillSnap()
                        },
                        onPullEnd = { released -> if (pull.onPullEnd(released && !page.isBlank)) controller.reload() },
                    )
                }
                if (showNewTabPage) {
                    NewTabPage(
                        engine = engine,
                        channel = channel,
                        shortcuts = shortcuts,
                        searchTemplate = searchTemplate,
                        onOpen = { url -> if (controller.submit(url, searchTemplate)) stopEditing() },
                        modifier = Modifier.fillMaxSize(),
                        isPrivate = tabs.isPrivate,
                        // The page's own taps end editing, so its shortcuts stay tappable meanwhile.
                        onBackgroundTap = { if (editing) stopEditing() },
                    )
                }
            }
            PullRefreshIndicator(pull, Modifier.align(Alignment.TopCenter))
            if (editing && !showNewTabPage) {
                // A tap outside the bar ends editing.
                DismissScrim(onDismiss = ::stopEditing, modifier = Modifier.testTag(EDITING_SCRIM_TAG))
            }
            BrowserBar(
                tier = tier,
                mode = mode,
                strategy = browserSettings.collapseStrategy,
                side = browserSettings.urlPillSide,
                page = chrome,
                editor = editor,
                actions =
                    BarActions(
                        onStartEditing = { startEditing(if (page.isBlank) "" else page.url) },
                        onEditorChange = { editor = it },
                        onSubmit = {
                            if (controller.submit(editor.text, searchTemplate)) {
                                stopEditing()
                            } else {
                                haptics.reject()
                            }
                        },
                        onExpand = {
                            collapse = collapse.expanded()
                            haptics.pillSnap()
                        },
                        onTabs = {
                            menuOpen = false
                            switcherShowsPrivate = tabs.isPrivate
                            switcherOpen = true
                        },
                        onNewTab = { openNewTab(tabs.isPrivate) },
                        onSelectTab = controller::selectTab,
                        onMenu = {
                            switcherOpen = false
                            menuOpen = true
                        },
                    ),
                modifier = Modifier.align(Alignment.BottomCenter),
                tabCount = tabs.tabs.size.coerceAtLeast(1),
                isPrivate = tabs.isPrivate,
                tabs = stripTabs,
                hidden = barHidden,
            )
            val pictures = remember(controller) { controller.tabThumbnails.asTabPictures() }
            TabSwitcherHost(
                open = switcherOpen,
                tabs = tabs,
                showingPrivate = switcherShowsPrivate,
                callbacks =
                    TabSwitcherCallbacks(
                        onSelect = controller::selectTab,
                        onClose = { id -> controller.closeTab(id) },
                        onNewTab = ::openNewTab,
                        onCloseAllPrivate = controller::closeAllPrivateTabs,
                        onShowPrivate = { switcherShowsPrivate = it },
                        onDismiss = { switcherOpen = false },
                    ),
                title = { it.displayTitle(searchTemplate) },
                host = { (addressLabel(it.url, searchTemplate) as? AddressLabel.Host)?.host.orEmpty() },
                pictures = pictures,
                liveBlur = browserSettings.preferLiveBlur,
            )
            if (menuOpen) {
                OverflowMenu(
                    items =
                        menuItems(
                            page = page,
                            tabs = tabs,
                            hasSession = session != null,
                            showDebugTools = showDebugTools,
                            controller = controller,
                            onClose = { menuOpen = false },
                            onNewTab = ::openNewTab,
                            onOpenDebug = { debugOpen = true },
                        ),
                    side = if (tier == LayoutTier.Expanded) browserSettings.urlPillSide else UrlPillSide.Right,
                    onDismiss = { menuOpen = false },
                )
            }
            if (debugOpen) {
                DebugPanel(
                    state =
                        DebugPanelState(
                            backend = debug.renderBackend,
                            strategy = browserSettings.collapseStrategy,
                            side = browserSettings.urlPillSide,
                            tierOverride = debug.tierOverride,
                            window = window,
                            tier = tier,
                            glassMode = glass.mode,
                        ),
                    actions =
                        DebugPanelActions(
                            onBackend = controller::setRenderBackend,
                            onStrategy = { scope.launch { settings.setCollapseStrategy(it) } },
                            onSide = { scope.launch { settings.setUrlPillSide(it) } },
                            onTierOverride = controller::setTierOverride,
                            onDismiss = { debugOpen = false },
                        ),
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

@Composable
private fun menuItems(
    page: EngineSessionState,
    tabs: BrowserTabsState,
    hasSession: Boolean,
    showDebugTools: Boolean,
    controller: BrowserController,
    onClose: () -> Unit,
    onNewTab: (isPrivate: Boolean) -> Unit,
    onOpenDebug: () -> Unit,
): List<MenuItem> {
    fun action(run: () -> Unit): () -> Unit =
        {
            onClose()
            run()
        }
    return buildList {
        add(
            MenuItem(
                stringResource(R.string.menu_back),
                FetchIcons.ArrowBack,
                action { controller.goBack() },
                page.canGoBack,
            ),
        )
        add(
            MenuItem(
                stringResource(R.string.menu_forward),
                FetchIcons.ArrowForward,
                action(controller::goForward),
                page.canGoForward,
            ),
        )
        if (page.isLoading) {
            add(MenuItem(stringResource(R.string.menu_stop), FetchIcons.Close, action(controller::stop)))
        } else {
            add(
                MenuItem(
                    stringResource(R.string.menu_reload),
                    FetchIcons.Refresh,
                    action(controller::reload),
                    !page.isBlank,
                ),
            )
        }
        add(
            MenuItem(
                label = stringResource(R.string.menu_desktop),
                icon = null,
                onClick = action(controller::toggleDesktopMode),
                enabled = hasSession && !page.isBlank,
                checked = page.desktopMode,
                tag = MENU_DESKTOP_TAG,
            ),
        )
        add(
            MenuItem(
                stringResource(R.string.menu_new_tab),
                FetchIcons.Plus,
                action { onNewTab(false) },
                tag = MENU_NEW_TAB_TAG,
            ),
        )
        add(
            MenuItem(
                stringResource(R.string.menu_new_private_tab),
                FetchIcons.Private,
                action { onNewTab(true) },
                tag = MENU_NEW_PRIVATE_TAB_TAG,
            ),
        )
        add(
            MenuItem(
                label = stringResource(R.string.menu_close_tab),
                icon = FetchIcons.Close,
                onClick = action { tabs.activeTabId?.let { controller.closeTab(it) } },
                enabled = tabs.activeTab != null,
                tag = MENU_CLOSE_TAB_TAG,
            ),
        )
        if (tabs.isPrivate) {
            add(
                MenuItem(
                    stringResource(R.string.menu_close_private_tabs),
                    null,
                    action(controller::closeAllPrivateTabs),
                    tag = MENU_CLOSE_PRIVATE_TABS_TAG,
                ),
            )
        }
        if (showDebugTools) {
            add(MenuItem(stringResource(R.string.menu_debug), null, action(onOpenDebug), tag = MENU_DEBUG_TAG))
        }
    }
}

/**
 * Tells the engine how much of the bottom of the page the bar takes, so `position: fixed`
 * content at the bottom stays above it: the full bar at most, less while collapsed.
 */
@Composable
private fun ToolbarGeometry(
    session: EngineSession?,
    mode: BarMode,
    strategy: CollapseStrategy,
    hidden: Boolean,
) {
    if (session == null) return
    val density = LocalDensity.current
    val spacing = FetchTheme.spacing
    val navigationBar = WindowInsets.navigationBars.getBottom(density)
    val full = navigationBar + with(density) { (spacing.pillHeight + spacing.pillMargin * 2).roundToPx() }
    val mini = navigationBar + with(density) { (spacing.touchTarget + spacing.pillMargin * 2).roundToPx() }
    val visible =
        when {
            hidden -> navigationBar
            mode != BarMode.Collapsed -> full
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

private fun FocusManager.clearFocusQuietly(keyboard: SoftwareKeyboardController?) {
    clearFocus(force = true)
    keyboard?.hide()
}

private val NoSession: StateFlow<EngineSessionState> = MutableStateFlow(EngineSessionState())

private val PULL_THRESHOLD = 72.dp
private const val ENGINE_WARM_UP_DELAY_MS = 300L
private const val RELOAD_START_TIMEOUT_MS = 2_000L

const val EDITING_SCRIM_TAG = "editing_scrim"
