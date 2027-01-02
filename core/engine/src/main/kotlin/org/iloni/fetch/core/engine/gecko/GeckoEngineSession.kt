package org.iloni.fetch.core.engine.gecko

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.ui.geometry.Rect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.iloni.fetch.core.engine.CapturePolicy
import org.iloni.fetch.core.engine.DesktopModePolicy
import org.iloni.fetch.core.engine.EngineEvent
import org.iloni.fetch.core.engine.EngineFavicon
import org.iloni.fetch.core.engine.EngineFindState
import org.iloni.fetch.core.engine.EngineHistoryPage
import org.iloni.fetch.core.engine.EngineNavigation
import org.iloni.fetch.core.engine.EnginePermissionRequest
import org.iloni.fetch.core.engine.EnginePromptRequest
import org.iloni.fetch.core.engine.EngineRequestQueue
import org.iloni.fetch.core.engine.EngineScroll
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.EngineSessionSnapshot
import org.iloni.fetch.core.engine.EngineSessionState
import org.iloni.fetch.core.engine.ExternalApps
import org.iloni.fetch.core.engine.ExternalLink
import org.iloni.fetch.core.engine.HistoryDirection
import org.iloni.fetch.core.engine.LanguagePair
import org.iloni.fetch.core.engine.LinkKind
import org.iloni.fetch.core.engine.LinkTap
import org.iloni.fetch.core.engine.MediaPlaybackState
import org.iloni.fetch.core.engine.PageEdgeColors
import org.iloni.fetch.core.engine.PageHold
import org.iloni.fetch.core.engine.PageImage
import org.iloni.fetch.core.engine.PageImageResult
import org.iloni.fetch.core.engine.PagePlace
import org.iloni.fetch.core.engine.PageSelection
import org.iloni.fetch.core.engine.PageTranslation
import org.iloni.fetch.core.engine.PageTranslator
import org.iloni.fetch.core.engine.SitePermissionChoice
import org.iloni.fetch.core.engine.pageBackgroundColor
import org.iloni.fetch.core.engine.pageImageOf
import org.iloni.fetch.core.engine.pageLinkOf
import org.iloni.fetch.core.engine.pageSideColor
import org.iloni.fetch.core.engine.webSiteOf
import org.json.JSONException
import org.json.JSONObject
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.NavigationDelegate.LoadRequest
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.MediaSession
import org.mozilla.geckoview.PanZoomController
import org.mozilla.geckoview.ScreenLength
import org.mozilla.geckoview.TranslationsController
import org.mozilla.geckoview.WebRequestError
import org.mozilla.geckoview.WebResponse
import org.mozilla.geckoview.expectSize
import kotlin.math.roundToInt

/**
 * [EngineSession] over one [GeckoSession]. GeckoView calls its delegates on the main thread;
 * each one maps onto the session's state flows. The session is attached to at most one
 * [GeckoView] at a time ([attach], [detach]), and remembers the toolbar geometry so a new
 * view picks it up. GeckoView itself deactivates a session whose view releases it, so
 * background tabs stop rendering.
 *
 * A private session ([isPrivate]) runs in Gecko's private browsing context: its cookies,
 * storage and cache are kept apart and discarded when the last private session closes. It
 * reports no visits and returns no saved state, so nothing of it can be written to disk.
 *
 * Prompts and permission requests queue on [prompt] and [permissionRequest]; closing the
 * session, or losing its content process, dismisses them so Gecko is never left waiting.
 * Autofill is GeckoView's own: the [GeckoView] a session is attached to installs its Android
 * Autofill delegate (`setSession`), so this class must never set `autofillDelegate`.
 *
 * A response Gecko will not display becomes [EngineEvent.DownloadRequested]; Gecko's own copy
 * of the body is closed at once, since Android's `DownloadManager` fetches the file again.
 * The page's media session ([MediaSession]) maps onto [EngineSessionState.media].
 *
 * The icons a page declares come from [iconHelper], and [iconLoader] fetches the best of them.
 * [imageLoader] fetches an image the user held, and [linkPreviews] tells of the links tapped while those are
 * to be previewed.
 *
 * With [windowFor], the session is the new window the page's link to that address asked for: GeckoView opens it
 * and Gecko loads it. For an empty address the window is empty, and nobody hears of it until its page sends it
 * somewhere ([holdEmpty]). [createWindow] makes such a session, in a layout and for an address.
 *
 * Until a view shows it the page has the size of its [place], and room for the bar if it [isUnderBar].
 */
internal class GeckoEngineSession(
    context: Context,
    private val runtime: GeckoRuntime,
    override val isPrivate: Boolean,
    desktopMode: Boolean,
    private val externalApps: ExternalApps,
    /** Android permission requests every session shares (see [GeckoPermissionDelegate]). */
    appPermissions: EngineRequestQueue<EnginePermissionRequest>,
    private val iconHelper: PageIconHelper,
    private val iconLoader: PageIconLoader,
    private val imageLoader: PageImageLoader,
    private val linkPreviews: LinkPreviewHelper,
    private val translator: PageTranslator,
    private val privateSessions: PrivateSessions,
    capturePolicy: CapturePolicy,
    storedChoice: suspend (PermissionQuestion) -> SitePermissionChoice,
    private val place: () -> PagePlace? = { null },
    isUnderBar: Boolean = false,
    windowFor: String? = null,
    private val createWindow: (desktopMode: Boolean, url: String) -> GeckoEngineSession,
) : EngineSession {
    val session = GeckoSession(sessionSettings(isPrivate, desktopMode))

    private val resources = context.applicationContext.resources

    private val mutableState = MutableStateFlow(EngineSessionState(isPrivate = isPrivate, desktopMode = desktopMode))
    override val state: StateFlow<EngineSessionState> = mutableState.asStateFlow()

    private val mutableScroll = MutableStateFlow(EngineScroll())
    override val scroll: StateFlow<EngineScroll> = mutableScroll.asStateFlow()

    private val mutableEvents =
        MutableSharedFlow<EngineEvent>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val events: SharedFlow<EngineEvent> = mutableEvents.asSharedFlow()

    private val mutableSavedStateVersion = MutableStateFlow(0L)
    override val savedStateVersion: StateFlow<Long> = mutableSavedStateVersion.asStateFlow()

    private val prompts = EngineRequestQueue<EnginePromptRequest>()
    override val prompt: StateFlow<EnginePromptRequest?> = prompts.current

    private val permissions = EngineRequestQueue<EnginePermissionRequest>()

    /** Lives until [close]: derives [permissionRequest] and loads [favicon]. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val main = Handler(Looper.getMainLooper())

    // The app's Android permission requests come first: a site of this tab may be waiting on one.
    override val permissionRequest: StateFlow<EnginePermissionRequest?> =
        combine(appPermissions.current, permissions.current) { app, site -> app ?: site }
            .stateIn(scope, SharingStarted.Eagerly, appPermissions.current.value ?: permissions.current.value)

    private val mutableFavicon = MutableStateFlow<EngineFavicon?>(null)
    override val favicon: StateFlow<EngineFavicon?> = mutableFavicon.asStateFlow()

    private var iconJob: Job? = null

    /** The last choices looked up and the icon they gave, if any: a site's pages share theirs. */
    private var iconLookup: IconLookup? = null

    /** Counts the engine's updates to [savedState], a private session's too. */
    private val stateUpdates = MutableStateFlow(0L)

    private var view: GeckoView? = null

    private val surfacePaint = SurfacePaintGate(scope)
    override val surfacePainted: StateFlow<Boolean> = surfacePaint.painted

    private val selections = GeckoSelectionDelegate(scope)
    override val selection: StateFlow<PageSelection?> = selections.selection

    private var toolbarMaxHeight = place()?.toolbar?.takeIf { isUnderBar } ?: 0
    private var visibleToolbarHeight = toolbarMaxHeight

    private var desktopModePolicy: DesktopModePolicy? = null

    /** The latest history and form state, to rebuild the page after its content process dies. */
    private var savedState: GeckoSession.SessionState? = null

    /** The session whose page this one's took the place of ([setHistoryBefore]). */
    private var before: GeckoEngineSession? = null

    /** What rebuilds the page after a crash too soon after the last, run by the user's reload. */
    private var pendingRecovery: (() -> Unit)? = null
    private var lastCrashAt = Long.MIN_VALUE / 2
    private var closed = false

    private val firstPage = FirstPageGate()

    private val earlySteps = EarlySteps(scope) { firstPage.awaitsRestored }

    /** What the callbacks below make of [state] while a page is on its way. */
    private val pageLoad = PageLoad(desktopMode, onArrived = ::onPageArrived)

    /** The mode the next page loads in. The page on screen keeps its own until then, as does [state]. */
    private val layoutMode = LayoutMode(desktopMode, pageLoad, ::applyDesktopMode)

    private val giveUpAsked = Runnable { mutableState.update(pageLoad::heldUp) }

    /** The address of the page on screen, or none while that is not the one [state] tells of. */
    private val shownUrl: String get() = state.value.run { if (hasPage) url else "" }

    /** What was last asked for, to ask again if the content process dies before it starts. */
    private var requestedUrl: String? = windowFor?.ifEmpty { null }

    /** Whether [requestedUrl] was a page's link, which must not be asked for again as the user's own address. */
    private var requestedLink = windowFor != null

    private var opensWindows = false

    /** The link whose window GeckoView is about to ask for ([Navigation.onNewSession]). */
    private var windowLink: EngineEvent.OpenInNewTab? = null

    /** The sign-in that window is a part of. */
    private var windowSignIn: SignIn? = null

    /** The empty window this page has open and has not sent anywhere yet ([holdEmpty]). */
    private var emptyWindow: GeckoEngineSession? = null

    /** The page this window is the [emptyWindow] of. */
    private var heldBy: GeckoEngineSession? = null

    /** The sign-in at another site that this page is a part of, whose addresses stay here. */
    private var signIn: SignIn? = null

    /** The last web address Gecko asked about and was let load, which a redirect comes from. */
    private var lastRequest: String? = null

    /** The user's touch just had this page sent on, by itself or by one that has it as a window. */
    private var sentOn: SentOn? = null

    private val giveUpEmptyWindow = Runnable { closeEmptyWindow() }

    /** Refuses what this window asks while it is out of sight. */
    private var refusing: Job? = null

    /** Whether what moves the page is the user, for [scroll]. */
    private val placement = PagePlacement()

    private val selfScroll =
        SelfScrollRepair(scope, SystemClock::uptimeMillis) {
            if (!closed) {
                session.panZoomController.scrollBy(
                    ScreenLength.zero(),
                    ScreenLength.zero(),
                    PanZoomController.SCROLL_BEHAVIOR_AUTO,
                )
            }
        }

    private val keyboard = KeyboardRequests(session.textInput.delegate)

    private val translations =
        TranslationTracker(scope, ::translatePage, ::restorePage) { translator.downloadSize(it) > 0 }

    /** What a private page's translation must not leave behind. */
    private val recentTargets = if (isPrivate) RecentTargets.ofGecko() else null

    /** The page's active media session, which the media commands control. */
    private var mediaSession: MediaSession? = null

    /** Reaches the page's sound whether or not it has a [mediaSession]: many pages that play never get one. */
    private val audio = PageAudio(session)

    init {
        session.navigationDelegate = Navigation()
        session.progressDelegate = Progress()
        session.contentDelegate = Content()
        session.scrollDelegate = Scroll()
        session.compositorScrollDelegate = WhoScrolls()
        session.mediaSessionDelegate = Media()
        session.mediaDelegate = Recording()
        session.setTranslationsSessionDelegate(Translation())
        // Private sessions record no history at all, so they get no history delegate.
        if (!isPrivate) session.historyDelegate = History()
        session.promptDelegate =
            GeckoPromptDelegate(
                context.applicationContext,
                prompts,
                onLeaveAsked = { mutableState.update(pageLoad::heldUp) },
                onStay = ::forgetAsked,
            )
        session.permissionDelegate =
            GeckoPermissionDelegate(
                context.applicationContext,
                isPrivate,
                permissions,
                appPermissions,
                capturePolicy,
                scope,
                storedChoice,
            ) { shownUrl }
        session.selectionActionDelegate = selections
        session.textInput.setDelegate(keyboard)
        iconHelper.attach(session, ::onPageIcons)
        linkPreviews.attach(session, ::onLinkTap)
        if (windowFor == null) {
            open()
        } else {
            firstPage.expect(windowFor)
            // GeckoView opens it, a message or two from now.
            if (isPrivate) privateSessions.onOpening(this)
        }
    }

    private fun open() {
        session.open(runtime)
        val shownIn = view?.takeIf { it.width > 0 && it.height > 0 }
        val place = place()
        val display = resources.displayMetrics
        session.expectSize(
            width = shownIn?.width ?: place?.width ?: display.widthPixels,
            height = shownIn?.height ?: place?.height ?: display.heightPixels,
            toolbar = toolbarMaxHeight,
        )
        if (!isPrivate) return
        privateSessions.onOpening(this)
        // Any question would do: Gecko answers the first once the page is there.
        session.userAgent.accept({ privateSessions.onStarted(this) }, { privateSessions.onFailed(this) })
    }

    /** Shows this session in [target], taking it from any view that showed it before. */
    fun attach(target: GeckoView) {
        if (closed || view === target) return
        view?.let(::detach)
        onSurfaceReplaced()
        selections.toolbar = (target as? FetchGeckoView)?.selectionToolbar
        // First, as the view tells the session of its own as it gets it.
        target.setDynamicToolbarMaxHeight(toolbarMaxHeight)
        target.setSession(session)
        view = target
        target.setVerticalClipping(verticalClipping(visibleToolbarHeight, toolbarMaxHeight))
        selfScroll.onShown()
    }

    /** Releases the session from [target]; a no-op if another view has taken it since. */
    fun detach(target: GeckoView) {
        if (view !== target) return
        // Seen again, the page has nothing selected: its actions are not coming back by themselves.
        selections.clear()
        selections.forget()
        selections.toolbar = null
        target.releaseSession()
        view = null
        selfScroll.onHidden()
        onSurfaceReplaced()
    }

    /** The session's surface went away, or a new and still empty one took its place. */
    fun onSurfaceReplaced() = surfacePaint.reset()

    /** [from]'s surface lost the page: the session's own, unless another view has taken it since. */
    fun onSurfaceLost(from: GeckoView) {
        if (view === from) onSurfaceReplaced()
    }

    /** The surface showing the session has a new frame on screen, or its page has just painted. */
    fun onSurfaceFrame() {
        val shownIn = view as? FetchGeckoView ?: return
        surfacePaint.onChange(hasPage = state.value.hasPainted, look = shownIn::surfaceContent)
    }

    /** The user took hold of the page: from here on its position changes are scrolls. */
    fun onUserInput() {
        placement.onUserInput()
        keyboard.onUserInput()
    }

    override fun holdKeyboard() = keyboard.hold()

    /** A finger went [down] on the page, or left it. */
    fun onTouch(down: Boolean) {
        selections.onTouch(down)
        selfScroll.onTouch(down)
    }

    /** The user pressed a key that scrolls a page, or turned the wheel. */
    fun onScrollInput() = selfScroll.onScrollInput()

    fun onTap() {
        mutableEvents.tryEmit(EngineEvent.PageTapped)
    }

    override fun loadUrl(url: String) = load(url, GeckoSession.Loader(), isLink = false)

    override fun loadLink(
        url: String,
        from: EngineSession?,
        sendsReferrer: Boolean,
    ) {
        val loader =
            if (sendsReferrer && from is GeckoEngineSession && from.isPrivate == isPrivate && from.isOpen) {
                // Gecko takes the page's own standing and referrer policy from its session.
                GeckoSession.Loader().referrer(from.session)
            } else {
                linkFromNowhere()
            }
        load(url, loader, isLink = true)
    }

    override fun loadBlank() {
        // The gate would go on waiting for that page, and hold back the blank one.
        if (!state.value.hasPage) {
            mutableState.update(pageLoad::abandoned)
            layoutMode.forgotten(hasPage = false)
        }
        load(EngineSessionState.ABOUT_BLANK, GeckoSession.Loader(), isLink = false)
    }

    private val isOpen: Boolean get() = !closed && session.isOpen

    /**
     * For a link whose page cannot be named. With no referrer at all Gecko has the load be the user's own, with
     * the cookies that keeps for them. One that is no website is not sent, and gives the load no standing with
     * any site.
     */
    private fun linkFromNowhere() = GeckoSession.Loader().referrer(NO_WEBSITE)

    private fun load(
        url: String,
        loader: GeckoSession.Loader,
        isLink: Boolean,
    ) {
        earlySteps.drop()
        pendingRecovery = null
        requestedUrl = url
        requestedLink = isLink
        if (state.value.isBlank) firstPage.expect(url)
        if (isLink) {
            forgetAsked()
        } else {
            mutableState.update { pageLoad.asked(it, url) }
            // A page can put off being left for as long as it likes, and must not look like where the user is going.
            main.removeCallbacks(giveUpAsked)
            main.postDelayed(giveUpAsked, ASKED_MS)
        }
        session.load(loader.uri(url))
    }

    private fun forgetAsked() {
        mutableState.update(pageLoad::forgotten)
        layoutMode.forgotten(state.value.hasPage)
    }

    override fun setOpensWindows(opens: Boolean) {
        opensWindows = opens
    }

    override fun setOffersLinkPreviews(offers: Boolean) = linkPreviews.setOffered(session, offers)

    override fun setKeepsTabLinks(keeps: Boolean) = linkPreviews.setKeepsTabLinks(session, keeps)

    override fun reload(bypassCache: Boolean) {
        // The user's way to ask again for an icon that failed or changed.
        iconLookup = null
        earlySteps.drop()
        forgetAsked()
        if (!state.value.isBlank) layoutMode.setOff(layoutMode.wanted, state.value.url)
        val recover = pendingRecovery
        if (recover != null) {
            pendingRecovery = null
            recover()
            return
        }
        session.reload(reloadFlags(bypassCache))
    }

    override fun stop() {
        earlySteps.drop()
        session.stop()
        forgetAsked()
        // Stopped before its page started: nothing of it will report the end.
        if (!firstPage.admitsDocument) mutableState.update { pageLoad.stopped(it, success = false) }
        layoutMode.settle(state.value.hasPage)
    }

    override fun goBack() =
        earlySteps.take {
            // Gecko passes over pages the user never touched, but the one left for the new tab page is what they want back.
            val skipsUntouched = !state.value.isBlank
            expectHistory(historyPage(offset = -1, skipsUntouched))
            session.goBack(skipsUntouched)
        }

    override fun goForward() =
        earlySteps.take {
            expectHistory(historyPage(offset = 1, skipsUntouched = true))
            session.goForward()
        }

    override suspend fun historyPages(direction: HistoryDirection): List<EngineHistoryPage> {
        // A restored page on its way has the history it was restored with, which Gecko may not have taken up yet.
        val isFresh = !firstPage.awaitsRestored && refreshSavedState(HISTORY_TIMEOUT_MS)
        val history = savedState ?: return emptyList()
        val current = history.currentPage() ?: return emptyList()
        if (!isFresh && current.url != state.value.url) return emptyList()
        val entries = history.entries()
        // As for goBack: the page left for the new tab page counts, touched or not.
        val skipsNearest = direction == HistoryDirection.Forward || !state.value.isBlank
        return historySteps(current.index, direction, current.count, skipsNearest) { entries.wasUsed(it) }
            .map { EngineHistoryPage(it, history[it].uri.orEmpty(), history[it].title.orEmpty()) }
    }

    override fun goToHistoryPage(page: EngineHistoryPage) =
        earlySteps.take {
            val history = savedState
            if (closed || history?.getOrNull(page.index)?.uri != page.url) return@take
            expectHistory(historyPageAt(history, page.index))
            session.gotoHistoryIndex(page.index)
        }

    /**
     * Gecko does not ask about pages from its history, so the layout of the [destination] is chosen here.
     * An entry of the page on screen (`pushState`, a part of the page) loads nothing, and one that is not known
     * may be such: the page keeps its layout then.
     */
    private fun expectHistory(destination: HistoryPage?) {
        mutableState.update { pageLoad.expected(it, destination?.url) }
        if (destination == null || destination.isSameDocument) return
        val desktop = modeFor(LinkRequest(destination.url, isDirectNavigation = true).toNavigation())
        layoutMode.setOff(desktop, destination.url)
    }

    /**
     * Where a step leads, with [offset] 1 or -1. What Gecko last told of its history is only trusted once that has caught
     * up with the page showing.
     */
    private fun historyPage(
        offset: Int,
        skipsUntouched: Boolean,
    ): HistoryPage? {
        val history = savedState ?: return null
        val current = history.currentIndex
        if (history.getOrNull(current)?.uri != state.value.url) return null
        val entries = history.entries()
        val index = historyDestination(current, offset, history.size) { !skipsUntouched || entries.wasUsed(it) }
        return historyPageAt(history, index)
    }

    private fun historyPageAt(
        history: GeckoSession.SessionState,
        index: Int,
    ): HistoryPage? {
        val url = history.getOrNull(index)?.uri ?: return null
        val entries = history.entries()
        val document = entries.getOrNull(index)?.document
        val current = entries.getOrNull(history.currentIndex)?.document
        return HistoryPage(url, isSameDocument = document != null && document == current)
    }

    /** Has the engine tell of its history now rather than seconds later, which is too late for a quick Back. */
    private fun askForHistory() {
        if (!closed && session.isOpen) session.flushSessionState()
    }

    override fun setDesktopMode(
        enabled: Boolean,
        reload: Boolean,
    ) {
        val hasPage = state.value.hasPage
        val reloads = reload && !state.value.isBlank
        val isNow = layoutMode.want(enabled, hasPage)
        // Nothing is laid out yet, so the new mode is already the page's.
        if (isNow || (reloads && !hasPage)) mutableState.update { it.copy(desktopMode = enabled) }
        if (reloads) {
            reload()
        } else if (hasPage && layoutMode.isHeldBack) {
            askForHistory()
        }
    }

    private fun applyDesktopMode(desktop: Boolean) {
        // It would win over the mode.
        if (desktop) session.settings.userAgentOverride = null
        session.settings.userAgentMode = userAgentMode(desktop)
        session.settings.viewportMode = viewportMode(desktop)
    }

    override fun setDesktopModePolicy(policy: DesktopModePolicy?) {
        desktopModePolicy = policy
    }

    override fun setDynamicToolbarMaxHeight(heightPx: Int) {
        val height = heightPx.coerceAtLeast(0)
        if (height == toolbarMaxHeight) return
        toolbarMaxHeight = height
        visibleToolbarHeight = visibleToolbarHeight.coerceAtMost(height)
        // GeckoView resets the clipping when the maximum changes, so it is applied again.
        view?.setDynamicToolbarMaxHeight(height)
        view?.setVerticalClipping(verticalClipping(visibleToolbarHeight, height))
    }

    override fun setVisibleToolbarHeight(heightPx: Int) {
        val height = heightPx.coerceIn(0, toolbarMaxHeight)
        if (height == visibleToolbarHeight) return
        visibleToolbarHeight = height
        view?.setVerticalClipping(verticalClipping(height, toolbarMaxHeight))
    }

    override fun scrollToTop(smooth: Boolean) {
        if (closed) return
        placement.onUserInput()
        selfScroll.onSentToTop()
        session.panZoomController.scrollTo(
            ScreenLength.zero(),
            ScreenLength.top(),
            if (smooth) PanZoomController.SCROLL_BEHAVIOR_SMOOTH else PanZoomController.SCROLL_BEHAVIOR_AUTO,
        )
    }

    override fun exitFullScreen() = session.exitFullScreen()

    override fun playMedia() {
        mediaSession?.play()
    }

    override fun pauseMedia() {
        mediaSession?.pause()
    }

    override fun stopMedia() {
        mediaSession?.stop()
    }

    override fun setShelved(shelved: Boolean) {
        if (!closed) setHushed(shelved)
    }

    /** Whether the page is hidden and silent. */
    private fun setHushed(hushed: Boolean) {
        session.settings.suspendMediaWhenInactive = hushed
        // Pausing does not reach the Web Audio API, which plays on in a hidden page.
        audio.muteAudio(hushed)
        // A background page is inactive by now; one still on its way off the screen, or back on it, is not.
        if (hushed || view != null) session.setActive(!hushed)
    }

    override fun setHistoryBefore(session: EngineSession) {
        before = session as? GeckoEngineSession
    }

    /** [savedState], after the history of the session [before], or that one's alone until this one has a page. */
    private fun wholeState(): GeckoSession.SessionState? {
        val earlier = before?.wholeState() ?: return savedState
        // A blank page after one of its own is where the user went from there.
        val hasOwn = state.value.run { !isBlank || canGoBack || canGoForward }
        val own = savedState?.takeIf { hasOwn } ?: return earlier
        return joinHistories(earlier.toString(), own.toString())?.let(GeckoSession.SessionState::fromString) ?: own
    }

    override fun saveState(): String? = if (isPrivate) null else wholeState()?.toString()

    override fun flushState() {
        if (!closed && !isPrivate && session.isOpen) session.flushSessionState()
    }

    override fun restoreState(serialized: String): Boolean {
        if (closed) return false
        return restore(GeckoSession.SessionState.fromString(serialized) ?: return false)
    }

    override suspend fun snapshot(): EngineSessionSnapshot? {
        refreshSavedState(FLUSH_TIMEOUT_MS)
        return wholeState()?.let(::GeckoSnapshot)
    }

    /** Brings [savedState] up to date. False without an answer in time: the last that Gecko sent is moments old at most. */
    private suspend fun refreshSavedState(timeoutMs: Long): Boolean {
        if (closed || !session.isOpen) return false
        val before = stateUpdates.value
        session.flushSessionState()
        return withTimeoutOrNull(timeoutMs) { stateUpdates.first { it != before } } != null
    }

    override fun restore(snapshot: EngineSessionSnapshot): Boolean =
        !closed && snapshot is GeckoSnapshot && restore(snapshot.state)

    private fun restore(restored: GeckoSession.SessionState): Boolean {
        earlySteps.drop()
        savedState = restored
        pendingRecovery = null
        val page = restored.currentPage()
        firstPage.expect(page?.url.orEmpty(), isRestored = page != null)
        session.restoreState(restored)
        // The page reports itself as it loads; until then the bar shows where it is going.
        if (page != null) {
            mutableState.update {
                it.restored(
                    url = page.url,
                    title = page.title,
                    canGoBack = page.index > 0,
                    canGoForward = page.index < page.count - 1,
                )
            }
        }
        return true
    }

    override suspend fun captureThumbnail(maxWidthPx: Int): Bitmap? {
        val target = view ?: return null
        if (closed || !state.value.hasPage) return null
        val pixels =
            try {
                target.capturePixels().await()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // No surface yet, or it went away while the frame was read.
                null
            } ?: return null
        return pixels.scaledToWidth(maxWidthPx).takeUnless { it.isEmptyCapture() }
    }

    override suspend fun captureFrame(): Bitmap? {
        val target = view ?: return null
        if (closed || !state.value.hasPage) return null
        val frame =
            try {
                target.readFrame()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The surface went away while its pixels were read.
                null
            }
        return frame?.takeUnless { it.isEmptyCapture() }
    }

    override suspend fun samplePageEdgeColors(): PageEdgeColors? {
        val target = view ?: return null
        if (closed || !state.value.hasPage) return null
        val edges =
            try {
                target.readPageEdges()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The surface went away while its pixels were read.
                null
            } ?: return null
        val background = pageSideColor(edges.topArea, SAMPLE_WIDTH_PX) ?: return null
        // What shows beside the page until it is laid out again, should it come back in a larger window.
        session.compositorController.clearColor = background
        return PageEdgeColors(
            top = pageBackgroundColor(edges.top) ?: return null,
            background = background,
            bottom = pageBackgroundColor(edges.bottom) ?: return null,
        )
    }

    override fun close() {
        if (closed) return
        closed = true
        val isCapturing = state.value.isCapturing
        // Requests Gecko still sends while the session closes are refused at once.
        prompts.close()
        permissions.close()
        closeEmptyWindow()
        main.removeCallbacks(giveUpAsked)
        scope.cancel()
        iconHelper.detach(session)
        linkPreviews.detach(session)
        // Whatever followed this tab's media (the system controls) lets it go.
        mediaSession = null
        mutableState.update { it.copy(media = it.media.deactivated(), isCapturing = false) }
        view?.let(::detach)
        if (!isPrivate) return endSession()
        // Nothing keeps a camera or microphone on, whatever else is lost.
        privateSessions.close(this, mayWait = !isCapturing, retire = ::retire, end = ::endSession)
    }

    /** The page is closed but there for a moment longer: out of sight, silent, going nowhere and refused what it asks. */
    private fun retire() {
        setHushed(true)
        // Without one GeckoView refuses. The app's own permissions would be asked for over another page.
        session.permissionDelegate = null
        // A response that is a download already is no longer the page's, and goes on.
        session.stop()
    }

    private fun endSession() {
        if (session.isOpen) session.close()
        // Only now does Gecko note no more.
        recentTargets?.putBack()
    }

    /**
     * The content process showing this page crashed or was killed (Android reclaims it under
     * memory pressure while Fetch is in the background); GeckoView has closed the session.
     * Reopen it and rebuild the page from its saved state, unless it crashed again within
     * [CRASH_LOOP_WINDOW_MS]: then wait for the user to reload rather than crash in a loop.
     */
    private fun onContentProcessGone() {
        if (closed) return
        earlySteps.drop()
        // Whatever the page was asking or playing died with its process.
        dismissRequests()
        closeEmptyWindow()
        selections.forget()
        mediaSession = null
        if (!session.isOpen) open()
        // Closing it, the session let go of the view's surface, and asks for none as it opens.
        (view as? FetchGeckoView)?.requestNewSurface()
        val now = SystemClock.elapsedRealtime()
        val crashLoop = now - lastCrashAt < CRASH_LOOP_WINDOW_MS
        lastCrashAt = now
        val saved = savedState
        // On a blank page with a history, what was asked for last may be a page further on.
        val url = if (state.value.isBlank) saved?.currentPage()?.url ?: requestedUrl else state.value.url
        val isLink = requestedLink
        val recover: (() -> Unit)? =
            when {
                saved != null -> ({ rebuild(saved) })
                url != null -> ({ session.load((if (isLink) linkFromNowhere() else GeckoSession.Loader()).uri(url)) })
                else -> null
            }
        firstPage.expect(url.orEmpty(), isRestored = saved?.currentPage() != null)
        pageLoad.lost()
        translations.onPageLost()
        // The reopened session is empty; rebuilding the page reports its history again.
        mutableState.update { it.contentProcessGone() }
        layoutMode.forgotten(hasPage = false)
        setDesktopMode(layoutMode.wanted)
        onSurfaceReplaced()
        if (crashLoop) pendingRecovery = recover else recover?.invoke()
    }

    private fun rebuild(saved: GeckoSession.SessionState) {
        session.restoreState(saved)
        // Any other page reports its history once it is there.
        val blank = saved.currentPage()?.takeIf { it.url == EngineSessionState.ABOUT_BLANK } ?: return
        mutableState.update { it.copy(canGoBack = blank.index > 0, canGoForward = blank.index < blank.count - 1) }
    }

    /** The page at [pageUrl] declared [icons]: loads the best one, unless the last lookup was the same. */
    private fun onPageIcons(
        pageUrl: String,
        icons: List<DeclaredIcon>,
    ) {
        if (closed) return
        val choices = iconChoices(pageUrl, icons)
        iconJob?.cancel()
        val known = iconLookup?.takeIf { it.answers(choices, SystemClock.elapsedRealtime()) }
        if (known != null) {
            known.icon?.let { mutableFavicon.value = EngineFavicon(pageUrl, it) }
            return
        }
        iconJob =
            scope.launch {
                val icon = iconLoader.load(pageUrl, choices, isPrivate)
                iconLookup = IconLookup(choices, icon, SystemClock.elapsedRealtime())
                if (icon != null) mutableFavicon.value = EngineFavicon(pageUrl, icon)
            }
    }

    /**
     * The user tapped a link that its page left to Fetch. One that belongs to another app still goes there, as
     * it would have if followed.
     */
    private fun onLinkTap(reported: ReportedTap) {
        if (closed) return
        val link = LinkRequest(reported.url, triggerUri = shownUrl, hasUserGesture = true)
        when (val decision = loadDecision(link, externalApps, signInAfter(link))) {
            is LoadDecision.OpenApp -> {
                val pageUrl = shownUrl.takeIf { reported.sendsReferrer }
                mutableEvents.tryEmit(EngineEvent.ExternalAppLink(decision.link, pageUrl))
            }

            else -> {
                val tap =
                    LinkTap(
                        reported.url,
                        view?.let { reported.boundsIn(it) },
                        reported.opensNewTab,
                        reported.sendsReferrer,
                    )
                mutableEvents.tryEmit(EngineEvent.LinkTapped(tap))
            }
        }
    }

    /**
     * Keeps [window], which the page opened with no address, out of sight: sites open one as they are tapped, while
     * they may, and send it on once they know where to. Only then is it a tab ([onEmptyWindowSent]). One that
     * goes nowhere closes with its page, or after a while.
     */
    private fun holdEmpty(window: GeckoEngineSession) {
        closeEmptyWindow()
        if (closed || !window.isOpen) return window.close()
        emptyWindow = window
        window.heldBy = this
        window.refuseRequests()
        main.postDelayed(giveUpEmptyWindow, EMPTY_WINDOW_MS)
    }

    private fun releaseEmptyWindow(): GeckoEngineSession? {
        val window = emptyWindow ?: return null
        main.removeCallbacks(giveUpEmptyWindow)
        emptyWindow = null
        window.heldBy = null
        window.refusing?.cancel()
        return window
    }

    /** Nobody sees what an empty window asks, such as an alert, for which its page would wait. */
    private fun refuseRequests() {
        refusing =
            scope.launch {
                combine(prompts.current, permissions.current) { prompt, permission -> prompt ?: permission }
                    .filterNotNull()
                    .collect { dismissRequests() }
            }
    }

    private fun closeEmptyWindow() {
        releaseEmptyWindow()?.close()
    }

    /** The page has sent its [emptyWindow] to [link], which goes where a new window for it would have gone. */
    private fun onEmptyWindowSent(link: LinkRequest): GeckoResult<AllowOrDeny>? {
        val pageUrl = link.pageUrl(shownUrl)
        val signingIn = signInAfter(link)
        when (val decision = emptyWindowDecision(link, externalApps, signingIn)) {
            LoadDecision.Allow -> {
                return null
            }

            is LoadDecision.OpenInNewTab -> {
                val window = releaseEmptyWindow() ?: return GeckoResult.fromValue(AllowOrDeny.DENY)
                window.expectLink(decision.url)
                window.beginAt(decision.url, signingIn)
                handOver(EngineEvent.OpenInNewTab(decision.url, pageUrl), window)
                val answer = GeckoResult<AllowOrDeny>()
                // The app hears of it in a message of its own, and only then says which layout it is to have.
                main.post {
                    if (!window.closed) window.chooseMode(link)
                    answer.complete(if (window.closed) AllowOrDeny.DENY else AllowOrDeny.ALLOW)
                }
                return answer
            }

            is LoadDecision.OpenApp -> {
                mutableEvents.tryEmit(EngineEvent.ExternalAppLink(decision.link, pageUrl))
            }

            LoadDecision.Deny, LoadDecision.OpenEmptyWindow -> {
                Unit
            }
        }
        // Not while GeckoView is still asking about it.
        main.post(giveUpEmptyWindow)
        return GeckoResult.fromValue(AllowOrDeny.DENY)
    }

    private fun handOver(
        link: EngineEvent.OpenInNewTab,
        window: GeckoEngineSession,
    ) {
        val isWanted = window.isOpen && !window.state.value.isCloseRequested
        val isHeard = !closed && mutableEvents.subscriptionCount.value > 0
        if (!isWanted || !isHeard || !mutableEvents.tryEmit(link.copy(session = window))) window.close()
    }

    private fun signInAfter(link: LinkRequest): SignIn? = signIn.following(link, previous = lastRequest)

    /** The session is on its way to [url], as a part of [signingIn] if there is one. */
    private fun beginAt(
        url: String,
        signingIn: SignIn?,
    ) {
        signIn = signingIn
        if (LinkKind.of(url) == LinkKind.Web) lastRequest = url
    }

    /** From here on this window is one for the page's link to [url], as if it had never been empty. */
    private fun expectLink(url: String) {
        requestedUrl = url
        requestedLink = true
        savedState = null
        // Gecko asks about a page's own load once it has started.
        firstPage.expect(url, hasStarted = true)
        mutableState.update { pageLoad.sent(it, url) }
    }

    /** The mode [navigation] is to be requested in. */
    private fun modeFor(navigation: EngineNavigation?): Boolean =
        navigation?.let { desktopModePolicy?.wantsDesktop(it) } ?: layoutMode.wanted

    /** Gecko holds the request for [link] until it is answered, and takes up the settings first. */
    private fun chooseMode(link: LinkRequest) {
        if (closed) return
        val navigation = link.toNavigation()
        // A part of the page on screen loads nothing, and neither may what is not a website, such as a script.
        val mayStay = if (link.isDirectNavigation) isPartOf(shownUrl, link.uri) else navigation == null
        if (mayStay && !pageLoad.isUnderWay) return
        val desktop = modeFor(navigation)
        val override = navigation?.let { userAgentOverride(it, desktop, wasDesktop = layoutMode.applied) }
        if (override != null && override != UserAgentOverride.Keep) {
            session.settings.userAgentOverride =
                GeckoSession.getDefaultUserAgent().takeIf { override == UserAgentOverride.Mobile }
        }
        layoutMode.setOff(desktop, link.uri.takeIf { link.isDirectNavigation && !link.isRedirect })
        if (!state.value.hasPage) mutableState.update { it.copy(desktopMode = desktop) }
    }

    /** The page before this one is gone. */
    private fun onPageArrived() {
        // A touch on that one says nothing of this one.
        placement.onNewPage()
        translations.onPageArrived()
        // Not as the load starts: it can turn out a download, and the page stays.
        closeEmptyWindow()
    }

    private fun dismissRequests() {
        prompts.dismissAll()
        permissions.dismissAll()
    }

    private inner class Navigation : GeckoSession.NavigationDelegate {
        override fun onLocationChange(
            session: GeckoSession,
            url: String?,
            perms: MutableList<GeckoSession.PermissionDelegate.ContentPermission>,
            hasUserGesture: Boolean,
        ) {
            // Also of the blank page that a window begins with.
            if (isPrivate) privateSessions.onStarted(this@GeckoEngineSession)
            if (!firstPage.admitsLocation(url.orEmpty())) return
            // Whatever asks from here on may be the new page.
            sentOn = null
            val isSamePage = !pageLoad.isUnderWay && state.value.hasPage
            mutableState.update { pageLoad.moved(it, url.orEmpty()) }
            layoutMode.moved(url.orEmpty(), state.value.hasPage)
            if (isSamePage && layoutMode.isHeldBack) askForHistory()
        }

        override fun onCanGoBack(
            session: GeckoSession,
            canGoBack: Boolean,
        ) {
            if (firstPage.admitsHistory) mutableState.update { it.copy(canGoBack = canGoBack) }
        }

        override fun onCanGoForward(
            session: GeckoSession,
            canGoForward: Boolean,
        ) {
            if (firstPage.admitsHistory) mutableState.update { it.copy(canGoForward = canGoForward) }
            // GeckoView tells of this last, after the address.
            if (!firstPage.awaitsRestored) earlySteps.release()
        }

        override fun onLoadRequest(
            session: GeckoSession,
            request: LoadRequest,
        ): GeckoResult<AllowOrDeny>? {
            if (closed) return GeckoResult.fromValue(AllowOrDeny.DENY)
            val link =
                LinkRequest(
                    uri = request.uri,
                    triggerUri = request.triggerUri,
                    target = request.target,
                    hasUserGesture = request.hasUserGesture,
                    isDirectNavigation = request.isDirectNavigation,
                    isRedirect = request.isRedirect,
                )
            heldBy?.let { return it.onEmptyWindowSent(link) }
            val signingIn = signInAfter(link)
            val decision = loadDecision(link, externalApps, signingIn)
            if (link.hasUserGesture && !link.isRedirect &&
                link.target != GeckoSession.NavigationDelegate.TARGET_WINDOW_NEW
            ) {
                sentOn =
                    SentOn(link.triggerUri, isAllowed = decision == LoadDecision.Allow, SystemClock.elapsedRealtime())
            }
            return when (decision) {
                LoadDecision.Allow -> {
                    beginAt(link.uri, signingIn)
                    chooseMode(link)
                    null
                }

                LoadDecision.Deny -> {
                    if (link.isDirectNavigation) forgetAsked()
                    GeckoResult.fromValue(AllowOrDeny.DENY)
                }

                is LoadDecision.OpenInNewTab -> {
                    val opened = EngineEvent.OpenInNewTab(decision.url, link.pageUrl(shownUrl))
                    if (mayOpenWindow) {
                        windowLink = opened
                        windowSignIn = signingIn
                        null
                    } else {
                        mutableEvents.tryEmit(opened)
                        GeckoResult.fromValue(AllowOrDeny.DENY)
                    }
                }

                LoadDecision.OpenEmptyWindow -> {
                    if (mayOpenWindow) {
                        windowLink = EngineEvent.OpenInNewTab(url = "")
                        null
                    } else {
                        GeckoResult.fromValue(AllowOrDeny.DENY)
                    }
                }

                is LoadDecision.OpenApp -> {
                    val pageUrl = link.pageUrl(shownUrl)
                    mutableEvents.tryEmit(EngineEvent.ExternalAppLink(decision.link, pageUrl))
                    GeckoResult.fromValue(AllowOrDeny.DENY)
                }
            }
        }

        private val mayOpenWindow: Boolean get() = opensWindows && view != null && !closed

        override fun onNewSession(
            session: GeckoSession,
            uri: String,
        ): GeckoResult<GeckoSession>? {
            val link = windowLink ?: return null
            windowLink = null
            if (closed) return null
            val window = createWindow(layoutMode.wanted, link.url)
            if (link.url.isNotEmpty()) window.beginAt(link.url, windowSignIn)
            windowSignIn = null
            val result = GeckoResult<GeckoSession>()
            // GeckoView opens the window in a message of its own once it has the result, and nothing may show or
            // close it before that. So the app hears of it one message later.
            main.post {
                result.complete(window.session)
                main.post { if (link.url.isEmpty()) holdEmpty(window) else handOver(link, window) }
            }
            return result
        }

        override fun onLoadError(
            session: GeckoSession,
            uri: String?,
            error: WebRequestError,
        ): GeckoResult<String>? {
            mutableState.update { pageLoad.failed(it, uri.orEmpty()) }
            // Refused before it started, if the page is still there.
            if (state.value.hasPage) layoutMode.forgotten(hasPage = true) else translations.onPageLost()
            return null
        }
    }

    private inner class Progress : GeckoSession.ProgressDelegate {
        override fun onPageStart(
            session: GeckoSession,
            url: String,
        ) {
            if (!firstPage.admitsStart(url)) return
            val desktopMode = layoutMode.started()
            mutableState.update { pageLoad.started(it, url, desktopMode) }
            selections.forget()
            placement.onNewPage()
            translations.onPageStart()
            selfScroll.onNewPage()
            mutableScroll.update { it.placedAt(0) }
        }

        override fun onPageStop(
            session: GeckoSession,
            success: Boolean,
        ) {
            if (!firstPage.admitsStop()) return
            mutableState.update { pageLoad.stopped(it, success) }
            layoutMode.settle(state.value.hasPage)
            earlySteps.release()
            if (desktopModePolicy != null) askForHistory()
        }

        override fun onProgressChange(
            session: GeckoSession,
            progress: Int,
        ) {
            if (firstPage.admitsDocument) mutableState.update { it.progressed(progress) }
        }

        override fun onSecurityChange(
            session: GeckoSession,
            securityInfo: GeckoSession.ProgressDelegate.SecurityInformation,
        ) {
            if (firstPage.admitsDocument) mutableState.update { pageLoad.secured(it, securityInfo.isSecure) }
        }

        override fun onSessionStateChange(
            session: GeckoSession,
            sessionState: GeckoSession.SessionState,
        ) {
            savedState = sessionState
            stateUpdates.update { it + 1 }
            if (!isPrivate) mutableSavedStateVersion.update { it + 1 }
        }
    }

    private inner class History : GeckoSession.HistoryDelegate {
        override fun onVisited(
            session: GeckoSession,
            url: String,
            lastVisitedURL: String?,
            flags: Int,
        ): GeckoResult<Boolean> {
            val visit = visitToRecord(url, lastVisitedURL, flags, isPrivate) ?: return GeckoResult.fromValue(false)
            mutableEvents.tryEmit(EngineEvent.PageVisited(visit))
            return GeckoResult.fromValue(true)
        }
    }

    private inner class Content : GeckoSession.ContentDelegate {
        override fun onTitleChange(
            session: GeckoSession,
            title: String?,
        ) {
            if (firstPage.admitsDocument) mutableState.update { pageLoad.titled(it, title.orEmpty()) }
        }

        override fun onFocusRequest(session: GeckoSession) {
            if (closed) return
            val sent = sentOn?.takeIf { SystemClock.elapsedRealtime() - it.at < SENT_JUST_NOW_MS }
            sentOn = sent?.takeUnless { it.isAllowed }
            // For an address that did not load, as an app's: there is nothing new to see here.
            if (sent?.isAllowed == false) return
            mutableEvents.tryEmit(EngineEvent.WindowCalled(sentFrom = sent?.from))
        }

        override fun onCloseRequest(session: GeckoSession) {
            val holder = heldBy
            // Not while GeckoView is still telling of it.
            if (holder != null) main.post(holder.giveUpEmptyWindow)
            mutableState.update { it.copy(isCloseRequested = true) }
        }

        override fun onFirstContentfulPaint(session: GeckoSession) {
            // What the page that opened this window put in it is not the page.
            if (!state.value.hasPage) return
            mutableState.update { it.copy(hasPainted = true) }
            onSurfaceFrame()
        }

        override fun onFirstComposite(session: GeckoSession) {
            // A SurfaceView reports no frames of its own; the compositor starting in it comes closest.
            if ((view as? FetchGeckoView)?.reportsFrames == false) onSurfaceFrame()
        }

        override fun onFullScreen(
            session: GeckoSession,
            fullScreen: Boolean,
        ) {
            mutableState.update { it.copy(isFullScreen = fullScreen) }
        }

        override fun onContextMenu(
            session: GeckoSession,
            screenX: Int,
            screenY: Int,
            element: GeckoSession.ContentDelegate.ContextElement,
        ) {
            if (closed) return
            val page = shownUrl
            val isForeign = !isSameOrigin(element.baseUri, page)
            val link =
                pageLinkOf(
                    element.linkUri,
                    element.linkText?.ifBlank { null } ?: element.altText,
                    pageUrl = page.takeUnless { isForeign },
                )
            val image =
                element.srcUri
                    .takeIf { element.type == GeckoSession.ContentDelegate.ContextElement.TYPE_IMAGE }
                    ?.let { pageImageOf(it, element.altText?.ifBlank { null } ?: element.title, page, isForeign) }
            if (link == null && image == null) return
            // Gecko gives the page's own idea of the screen; the view knows where the finger is.
            val touch = (view as? FetchGeckoView)?.lastTouch
            mutableEvents.tryEmit(
                EngineEvent.LongPressed(PageHold(link, image, x = touch?.x ?: 0f, y = touch?.y ?: 0f)),
            )
        }

        override fun onShowDynamicToolbar(geckoSession: GeckoSession) {
            mutableEvents.tryEmit(EngineEvent.ShowToolbarRequested)
        }

        override fun onExternalResponse(
            session: GeckoSession,
            response: WebResponse,
        ) {
            val request = response.toDownloadRequest(pageUrl = state.value.url, isPrivate = isPrivate)
            if (closed) request.close() else mutableEvents.offerDownload(request)
        }

        override fun onCrash(session: GeckoSession) = onContentProcessGone()

        override fun onKill(session: GeckoSession) = onContentProcessGone()
    }

    private inner class Media : MediaSession.Delegate {
        override fun onActivated(
            session: GeckoSession,
            mediaSession: MediaSession,
        ) {
            this@GeckoEngineSession.mediaSession = mediaSession
            updateMedia { it.activated() }
        }

        override fun onDeactivated(
            session: GeckoSession,
            mediaSession: MediaSession,
        ) {
            if (this@GeckoEngineSession.mediaSession === mediaSession) this@GeckoEngineSession.mediaSession = null
            updateMedia { it.deactivated() }
        }

        override fun onMetadata(
            session: GeckoSession,
            mediaSession: MediaSession,
            meta: MediaSession.Metadata,
        ) {
            updateMedia { it.withMetadata(meta.title, meta.artist) }
        }

        override fun onFeatures(
            session: GeckoSession,
            mediaSession: MediaSession,
            features: Long,
        ) {
            updateMedia { it.withFeatures(features) }
        }

        override fun onPlay(
            session: GeckoSession,
            mediaSession: MediaSession,
        ) {
            this@GeckoEngineSession.mediaSession = mediaSession
            updateMedia { it.playing() }
        }

        override fun onPause(
            session: GeckoSession,
            mediaSession: MediaSession,
        ) {
            updateMedia { it.paused() }
        }

        override fun onStop(
            session: GeckoSession,
            mediaSession: MediaSession,
        ) {
            updateMedia { it.stopped() }
        }

        override fun onFullscreen(
            session: GeckoSession,
            mediaSession: MediaSession,
            enabled: Boolean,
            meta: MediaSession.ElementMetadata?,
        ) {
            updateMedia {
                if (meta == null) {
                    it.fullscreen(enabled)
                } else {
                    it.fullscreen(
                        enabled = enabled,
                        hasVideo = meta.videoTrackCount > 0,
                        videoWidth = meta.width.toPixels(),
                        videoHeight = meta.height.toPixels(),
                    )
                }
            }
        }
    }

    private inner class Recording : GeckoSession.MediaDelegate {
        override fun onRecordingStatusChanged(
            session: GeckoSession,
            devices: Array<GeckoSession.MediaDelegate.RecordingDevice>,
        ) {
            val capturing = devices.any { it.status == GeckoSession.MediaDelegate.RecordingDevice.Status.RECORDING }
            if (!closed) {
                mutableState.update { it.copy(isCapturing = capturing) }
            } else if (capturing && session.isOpen) {
                // Let to just before it was closed ([retire]).
                session.close()
            }
        }
    }

    private inline fun updateMedia(transform: (MediaPlaybackState) -> MediaPlaybackState) {
        if (closed) return
        mutableState.update { it.copy(media = transform(it.media)) }
    }

    private inner class Scroll : GeckoSession.ScrollDelegate {
        override fun onScrollChanged(
            session: GeckoSession,
            scrollX: Int,
            scrollY: Int,
        ) {
            mutableScroll.update { placement.moved(it, scrollY) }
            selections.onScrolled()
            selfScroll.onMoved(scrollY)
        }
    }

    private inner class WhoScrolls : GeckoSession.CompositorScrollDelegate {
        override fun onScrollChanged(
            session: GeckoSession,
            update: GeckoSession.ScrollPositionUpdate,
        ) {
            if (update.source == GeckoSession.ScrollPositionUpdate.SOURCE_USER_INTERACTION) selfScroll.onUserMoved()
        }
    }

    override suspend fun loadImage(image: PageImage): PageImageResult = imageLoader.load(image, isPrivate)

    override fun setOffersSelectionActions(offers: Boolean) = selections.setOffered(offers)

    override fun copySelection() = selections.copy()

    override fun selectAll() = selections.selectAll()

    override fun clearSelection() = selections.clear()

    // Find in page, through GeckoView's finder. A closed session has no page to search. It is the user who has the page
    // scroll to a match, without touching it.

    private val finder = PageFinder.of(session.finder)

    override val findState: StateFlow<EngineFindState> get() = finder.state

    override fun findInPage(query: String) {
        if (closed) return
        onUserInput()
        finder.find(query)
    }

    override fun findNext() {
        if (closed) return
        onUserInput()
        finder.next()
    }

    override fun findPrevious() {
        if (closed) return
        onUserInput()
        finder.previous()
    }

    override fun clearFind() {
        if (!closed) finder.clear()
    }

    // Translating the page, by the engine's own translator.

    override val translation: StateFlow<PageTranslation> get() = translations.state

    override fun translate(pair: LanguagePair) {
        if (!closed) translations.translate(pair)
    }

    override fun showOriginal() {
        if (!closed) translations.showOriginal()
    }

    private suspend fun translatePage(pair: LanguagePair) {
        recentTargets?.hold(pair)
        try {
            session.sessionTranslation?.translate(pair.from, pair.to, null)?.await()
        } catch (error: TranslationsController.TranslationsException) {
            // Refused, nothing more comes of it.
            recentTargets?.putBack()
            throw error
        }
    }

    private suspend fun restorePage() {
        try {
            session.sessionTranslation?.restoreOriginalPage()?.await()
        } catch (_: TranslationsController.TranslationsException) {
            // It never got to translating the page, which is all the more reason to load it anew.
            session.reload()
        }
    }

    private inner class Translation : TranslationsController.SessionTranslation.Delegate {
        override fun onTranslationStateChange(
            session: GeckoSession,
            state: TranslationsController.SessionTranslation.TranslationState?,
        ) {
            if (closed) return
            val languages = state?.detectedLanguages
            val told =
                EngineTranslation(
                    pair = state?.requestedTranslationPair?.toLanguagePair(),
                    isReady = state?.isEngineReady == true,
                    isVisible = state?.hasVisibleChange == true,
                    hasFailed = state?.error != null,
                    pageLanguage = languages?.docLangTag,
                    isPageLanguageKnown = languages?.isDocLangTagSupported == true,
                )
            translations.onEngine(told)
            // A page that was loaded again for it is only translated, and its language noted, by now.
            told.pair?.let { recentTargets?.putBack(it) }
        }
    }

    companion object {
        /** A crash this soon after the previous one leaves the page for the user to reload. */
        const val CRASH_LOOP_WINDOW_MS = 15_000L

        /** How long [snapshot] waits for the engine's latest state. */
        const val FLUSH_TIMEOUT_MS = 1_000L

        /** The user is holding a button meanwhile. */
        const val HISTORY_TIMEOUT_MS = 500L

        /** How long a window may stay empty: sites ask their server where to send it, over a slow network too. */
        const val EMPTY_WINDOW_MS = 30_000L

        /** The engine reports a window called by its name right after its new address, on a slow device a moment later. */
        const val SENT_JUST_NOW_MS = 1_000L

        /** How long an address the user asked for shows without its load starting. */
        const val ASKED_MS = 5_000L

        /** A referrer Gecko sends to no one. */
        const val NO_WEBSITE = "about:blank"

        fun sessionSettings(
            isPrivate: Boolean,
            desktopMode: Boolean,
        ): GeckoSessionSettings =
            GeckoSessionSettings
                .Builder()
                .usePrivateMode(isPrivate)
                // The runtime's content blocking settings choose what is blocked; each session
                // still has to opt in to having it applied.
                .useTrackingProtection(true)
                .userAgentMode(userAgentMode(desktopMode))
                .viewportMode(viewportMode(desktopMode))
                .build()

        private fun userAgentMode(desktop: Boolean) =
            if (desktop) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP else GeckoSessionSettings.USER_AGENT_MODE_MOBILE

        private fun viewportMode(desktop: Boolean) =
            if (desktop) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP else GeckoSessionSettings.VIEWPORT_MODE_MOBILE
    }
}

/** GeckoView hands out a [MediaSession] only for media it can control, but muting works without any. */
private class PageAudio(
    session: GeckoSession,
) : MediaSession(session)

/** A session's state as Gecko gave it. Not a data class: nothing of it belongs in a log. */
private class GeckoSnapshot(
    val state: GeckoSession.SessionState,
) : EngineSessionSnapshot

/**
 * The controls a page's media session supports, from GeckoView's [MediaSession.Feature] bits.
 * A page that reports neither play nor pause has declared no handlers of its own; Gecko still
 * plays and pauses its media, so both stay available.
 */
internal fun MediaPlaybackState.withFeatures(features: Long): MediaPlaybackState {
    val canPlay = features and MediaSession.Feature.PLAY != 0L
    val canPause = features and MediaSession.Feature.PAUSE != 0L
    if (!canPlay && !canPause) return withControls(canPlay = true, canPause = true)
    return withControls(canPlay = canPlay, canPause = canPause)
}

private fun Long.toPixels(): Int = coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()

/** A top-level navigation GeckoView asks about, without GeckoView's types. */
internal data class LinkRequest(
    val uri: String,
    /** The page the navigation started from, if any. */
    val triggerUri: String? = null,
    val target: Int = GeckoSession.NavigationDelegate.TARGET_WINDOW_CURRENT,
    val hasUserGesture: Boolean = false,
    /** Fetch itself asked for it: a typed address, a restored tab, a link from another app. */
    val isDirectNavigation: Boolean = false,
    /** The server at the address before sent the navigation on to this one. */
    val isRedirect: Boolean = false,
)

/** A page sent to an address at the user's touch, which [isAllowed] or not, by the page at [from]. */
private class SentOn(
    val from: String?,
    val isAllowed: Boolean,
    val at: Long,
)

/**
 * [showing], the page the session shows, if the link is its own; null for one in a frame of another site, or of
 * no site Gecko would name.
 */
internal fun LinkRequest.pageUrl(showing: String): String? = showing.takeIf { isSameOrigin(triggerUri, it) }

/** Whether [url] is a place on the page at [page], which going there does not load again. */
internal fun isPartOf(
    page: String,
    url: String,
): Boolean = '#' in url && page.substringBefore('#') == url.substringBefore('#')

/** Whether both are web pages of one origin. */
internal fun isSameOrigin(
    one: String?,
    other: String,
): Boolean {
    val origin = one?.let(::originOf) ?: return false
    return origin == originOf(other)
}

/** The navigation whose layout the app chooses, or null for anything but a web page. */
internal fun LinkRequest.toNavigation(): EngineNavigation? =
    if (LinkKind.of(uri) == LinkKind.Web) {
        EngineNavigation(uri, isRedirect, hasUserGesture, isDirectNavigation)
    } else {
        null
    }

/** What a navigation does to the session's user agent beside its mode. */
internal enum class UserAgentOverride {
    /** Whatever there is stays. */
    Keep,

    /** The mode alone decides. */
    None,

    /** The mobile one is named outright. */
    Mobile,
}

/**
 * GeckoView's mobile mode is the lack of a user agent of its own, and a redirected request copies
 * the one before it, so a desktop site's redirect would reach a mobile one as desktop. The mobile
 * user agent is then named, until the tab next sets off for somewhere.
 */
internal fun userAgentOverride(
    navigation: EngineNavigation,
    desktop: Boolean,
    wasDesktop: Boolean,
): UserAgentOverride =
    when {
        desktop || !navigation.isRedirect -> UserAgentOverride.None
        wasDesktop -> UserAgentOverride.Mobile
        else -> UserAgentOverride.Keep
    }

/** What to do with a navigation GeckoView asks about. */
internal sealed interface LoadDecision {
    data object Allow : LoadDecision

    data object Deny : LoadDecision

    data class OpenInNewTab(
        val url: String,
    ) : LoadDecision

    /** A new window with no address yet, which its page is to send somewhere. */
    data object OpenEmptyWindow : LoadDecision

    data class OpenApp(
        val link: ExternalLink,
    ) : LoadDecision
}

/**
 * Only a link the user followed may leave the browser: a page cannot start apps on its own,
 * and what Fetch loads itself (a typed address, a link another app sent) is never handed
 * back out, so Fetch and an app cannot pass a link between them forever.
 *
 * - Schemes only apps open (`mailto:`, `intent:`) go to [apps], or nowhere.
 * - A web link goes to the app that owns its domain, unless the user is already on that site
 *   in Fetch: following links within a site keeps them here, as in other browsers.
 * - While the user is [signingIn] at one site for another, web links stay, whoever owns them.
 * - A web link meant for a new window opens in a new tab; a pop-up without a gesture, or a
 *   new window for a non-web document, is refused: where Fetch loads the new tab itself, that must
 *   never carry a page into a local document Gecko would refuse it.
 * - An empty new window is the page's own and has nothing in it. Where it may go from there is [emptyWindowDecision]'s.
 */
internal fun loadDecision(
    request: LinkRequest,
    apps: ExternalApps,
    signingIn: SignIn? = null,
): LoadDecision {
    val kind = LinkKind.of(request.uri)
    val followed = request.hasUserGesture && !request.isDirectNavigation
    if (kind == LinkKind.External) {
        if (!followed) return LoadDecision.Deny
        return apps.forExternalLink(request.uri)?.let(LoadDecision::OpenApp) ?: LoadDecision.Deny
    }
    if (kind == LinkKind.Web && followed && signingIn == null && !request.staysOnSite()) {
        apps.forWebLink(request.uri)?.let { return LoadDecision.OpenApp(it) }
    }
    return when {
        request.target != GeckoSession.NavigationDelegate.TARGET_WINDOW_NEW -> LoadDecision.Allow
        request.hasUserGesture && kind == LinkKind.Web -> LoadDecision.OpenInNewTab(request.uri)
        request.hasUserGesture && request.isBlank -> LoadDecision.OpenEmptyWindow
        else -> LoadDecision.Deny
    }
}

private val LinkRequest.isBlank: Boolean get() = uri.isEmpty() || uri == EngineSessionState.ABOUT_BLANK

/**
 * Where a page may send the empty window it opened ([LoadDecision.OpenEmptyWindow]): to the web, which makes it a
 * new tab, or to an app, as a link for a new window goes. The user's touch was needed to open it, and is not
 * again. Any other document is refused, as it is for a new window; blank again, it is still empty.
 */
internal fun emptyWindowDecision(
    request: LinkRequest,
    apps: ExternalApps,
    signingIn: SignIn? = null,
): LoadDecision {
    val decision = loadDecision(request, apps, signingIn)
    return when {
        decision != LoadDecision.Allow || request.isBlank -> decision
        LinkKind.of(request.uri) == LinkKind.Web -> LoadDecision.OpenInNewTab(request.uri)
        else -> LoadDecision.Deny
    }
}

private fun LinkRequest.staysOnSite(): Boolean {
    val from = triggerUri?.let(::webSiteOf) ?: return false
    return from == webSiteOf(uri)
}

/**
 * The address a visit adds to history, or null: only top-level web pages of a regular
 * session, never a redirect that led elsewhere, an error page or a reload of the page
 * the session last visited ([lastVisitedUrl]).
 */
internal fun visitToRecord(
    url: String,
    lastVisitedUrl: String?,
    flags: Int,
    isPrivate: Boolean,
): String? {
    val skipped =
        GeckoSession.HistoryDelegate.VISIT_REDIRECT_SOURCE or
            GeckoSession.HistoryDelegate.VISIT_REDIRECT_SOURCE_PERMANENT or
            GeckoSession.HistoryDelegate.VISIT_UNRECOVERABLE_ERROR
    return url.takeIf {
        !isPrivate &&
            url != lastVisitedUrl &&
            flags and GeckoSession.HistoryDelegate.VISIT_TOP_LEVEL != 0 &&
            flags and skipped == 0 &&
            LinkKind.of(url) == LinkKind.Web
    }
}

/** The entry a saved session shows, at [index] of [count] history entries. */
private class SavedPage(
    val url: String,
    val title: String,
    val index: Int,
    val count: Int,
)

private fun GeckoSession.SessionState.currentPage(): SavedPage? =
    try {
        val index = currentIndex
        val count = size
        if (index !in 0 until count) {
            null
        } else {
            val item = get(index)
            SavedPage(item.uri.orEmpty(), item.title.orEmpty(), index, count)
        }
    } catch (_: RuntimeException) {
        // History this engine cannot read (from an older version): the session still restores.
        null
    }

/** What the history says of each of its entries, which GeckoView only gives out serialized. */
private fun GeckoSession.SessionState.entries(): List<HistoryEntry> =
    try {
        historyEntries(toString())
    } catch (_: JSONException) {
        emptyList()
    }

/** Where Back or Forward leads, and whether that is only another address of the page on screen. */
private class HistoryPage(
    val url: String,
    val isSameDocument: Boolean,
)

internal data class HistoryEntry(
    /** The user did something there. */
    val wasUsed: Boolean,
    /** Entries that share it are one page at several addresses, between which nothing loads. */
    val document: Long?,
)

/** Gecko takes an entry that it says nothing of for one that was used. */
private fun List<HistoryEntry>.wasUsed(index: Int): Boolean = getOrNull(index)?.wasUsed ?: true

internal fun historyEntries(sessionState: String): List<HistoryEntry> {
    val entries = JSONObject(sessionState).optJSONObject("history")?.optJSONArray("entries") ?: return emptyList()
    return (0 until entries.length()).map {
        val entry = entries.optJSONObject(it)
        HistoryEntry(
            // Gecko takes an entry that does not say for one that was used.
            wasUsed = entry?.optBoolean("hasUserInteraction", true) ?: true,
            document = entry?.optLong("docIdentifier")?.takeIf { id -> id != 0L },
        )
    }
}

/**
 * Where Back ([offset] -1) or Forward (1) leads from the entry [current] of [count]. Gecko passes over
 * pages the user never touched, so they cannot trap Back, but never over the first or last entry.
 */
internal fun historyDestination(
    current: Int,
    offset: Int,
    count: Int,
    wasUsed: (Int) -> Boolean,
): Int {
    var index = current + offset
    while (index in 1 until count - 1 && !wasUsed(index)) index += offset
    return index
}

/**
 * Every entry that Back or Forward stops at on the way from [current], the nearest first. Without [skipsNearest]
 * the first step leads to the very next one, used or not.
 */
internal fun historySteps(
    current: Int,
    direction: HistoryDirection,
    count: Int,
    skipsNearest: Boolean = true,
    wasUsed: (Int) -> Boolean,
): List<Int> {
    val offset = if (direction == HistoryDirection.Back) -1 else 1
    val nearest = historyDestination(current, offset, count) { !skipsNearest || wasUsed(it) }
    return generateSequence(nearest) { historyDestination(it, offset, count, wasUsed) }
        .takeWhile { it in 0 until count }
        .toList()
}

/** Where the link is in the window, on the page [view] shows. */
private fun ReportedTap.boundsIn(view: GeckoView): Rect? {
    val at = IntArray(2)
    view.getLocationInWindow(at)
    return boundsIn(at[0].toFloat(), at[1].toFloat(), view.width)
}

private fun Bitmap.scaledToWidth(maxWidthPx: Int): Bitmap {
    if (width <= maxWidthPx || maxWidthPx <= 0) return this
    val height = (height * maxWidthPx / width.toFloat()).roundToInt().coerceAtLeast(1)
    return Bitmap.createScaledBitmap(this, maxWidthPx, height, true).also { if (it !== this) recycle() }
}

/** Whether a capture holds no page: the surface was going away, and only its clear color was read. */
private fun Bitmap.isEmptyCapture(): Boolean {
    val row = IntArray(width)
    return (0 until height step CAPTURE_ROW_STEP).all { y ->
        getPixels(row, 0, width, 0, y, width, 1)
        isEmptyCapture(row)
    }
}

/** Whether [pixels] (ARGB) are all clear, or all pure black, as a lost surface reads. */
internal fun isEmptyCapture(pixels: IntArray): Boolean = pixels.all { it ushr 24 == 0 } || pixels.all { it == BLACK }

private const val CAPTURE_ROW_STEP = 8
private const val BLACK = 0xFF shl 24

// How each GeckoView callback changes the session state. Pure, so tested without the engine.

/** The content process died: the address stays for a reload, nothing else of the page does. */
internal fun EngineSessionState.contentProcessGone(): EngineSessionState =
    copy(
        loadingUrl = null,
        isAwaited = !isBlank,
        isLoading = false,
        progress = 0,
        canGoBack = false,
        canGoForward = false,
        isSecure = false,
        isFullScreen = false,
        media = MediaPlaybackState(),
        isCapturing = false,
        hasPainted = false,
    )

/**
 * GeckoView's vertical clipping for a toolbar showing [visible] of its [max] height. The engine
 * already lays the page out above the whole toolbar, and the clipping moves its fixed content
 * from there: 0 with the toolbar all in view, and down (negative) by what is out of it.
 */
internal fun verticalClipping(
    visible: Int,
    max: Int,
): Int = visible - max

/**
 * How the engine is asked to reload. A hard refresh sets both flags, as desktop Firefox does, so
 * a proxy's cache on the way does not answer for the site either.
 */
internal fun reloadFlags(bypassCache: Boolean): Int =
    if (bypassCache) {
        GeckoSession.LOAD_FLAGS_BYPASS_CACHE or GeckoSession.LOAD_FLAGS_BYPASS_PROXY
    } else {
        GeckoSession.LOAD_FLAGS_NONE
    }

private fun TranslationsController.SessionTranslation.TranslationPair.toLanguagePair(): LanguagePair? {
    return LanguagePair(from = fromLanguage ?: return null, to = toLanguage ?: return null)
}

/**
 * A saved session was restored: until its page reports itself, the state shows the address
 * and title it is loading, so a restored tab never flashes the new tab page.
 */
internal fun EngineSessionState.restored(
    url: String,
    title: String,
    canGoBack: Boolean,
    canGoForward: Boolean,
): EngineSessionState =
    copy(
        url = url,
        loadingUrl = null,
        isAwaited = url.isNotEmpty() && url != EngineSessionState.ABOUT_BLANK,
        title = title,
        isLoading = url.isNotEmpty(),
        progress = 0,
        canGoBack = canGoBack,
        canGoForward = canGoForward,
        isSecure = false,
    )

internal fun EngineSessionState.progressed(progress: Int): EngineSessionState =
    copy(progress = progress.coerceIn(0, 100))
