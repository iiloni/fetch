package org.iloni.fetch.core.engine.testing

import android.graphics.Bitmap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.iloni.fetch.core.engine.BrowserEngine
import org.iloni.fetch.core.engine.CapturePolicy
import org.iloni.fetch.core.engine.DesktopModePolicy
import org.iloni.fetch.core.engine.DownloadRequest
import org.iloni.fetch.core.engine.EngineActivityLauncher
import org.iloni.fetch.core.engine.EngineEvent
import org.iloni.fetch.core.engine.EngineFavicon
import org.iloni.fetch.core.engine.EngineFindState
import org.iloni.fetch.core.engine.EngineHistoryPage
import org.iloni.fetch.core.engine.EngineInfo
import org.iloni.fetch.core.engine.EngineNavigation
import org.iloni.fetch.core.engine.EnginePermissionRequest
import org.iloni.fetch.core.engine.EnginePromptRequest
import org.iloni.fetch.core.engine.EngineRequestQueue
import org.iloni.fetch.core.engine.EngineScroll
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.EngineSessionSnapshot
import org.iloni.fetch.core.engine.EngineSessionState
import org.iloni.fetch.core.engine.ExternalLink
import org.iloni.fetch.core.engine.HistoryDirection
import org.iloni.fetch.core.engine.ImageProblem
import org.iloni.fetch.core.engine.LanguagePair
import org.iloni.fetch.core.engine.LinkKind
import org.iloni.fetch.core.engine.LinkPreviews
import org.iloni.fetch.core.engine.LinkTap
import org.iloni.fetch.core.engine.MediaPlaybackState
import org.iloni.fetch.core.engine.PageEdgeColors
import org.iloni.fetch.core.engine.PageHold
import org.iloni.fetch.core.engine.PageImage
import org.iloni.fetch.core.engine.PageImageResult
import org.iloni.fetch.core.engine.PageLink
import org.iloni.fetch.core.engine.PagePlace
import org.iloni.fetch.core.engine.PageSelection
import org.iloni.fetch.core.engine.PageTranslation
import org.iloni.fetch.core.engine.TrackingProtection

/**
 * A [BrowserEngine] for tests: no GeckoRuntime, no native code. Sessions record what was
 * asked of them and let the test play the page's side (finishing a load, scrolling,
 * requesting the toolbar). `EngineSurface` shows a fake session as an empty box.
 */
class FakeBrowserEngine(
    override val info: EngineInfo = EngineInfo(name = "FakeEngine", version = "1.0"),
    override val extensions: FakeExtensionManager = FakeExtensionManager(),
) : BrowserEngine {
    val sessions = mutableListOf<FakeEngineSession>()

    /** The most recently created session. */
    val session: FakeEngineSession get() = sessions.last()

    override fun createSession(
        isPrivate: Boolean,
        desktopMode: Boolean,
        isUnderBar: Boolean,
    ): FakeEngineSession {
        val session = FakeEngineSession(isPrivate, desktopMode)
        session.reportsLoads = reportsLoads
        session.expectedToolbar = pagePlace?.toolbar?.takeIf { isUnderBar } ?: 0
        return session.also(sessions::add)
    }

    /** What [expectPagesAt] gave, in order. */
    val pagePlaces = mutableListOf<PagePlace>()

    val pagePlace: PagePlace? get() = pagePlaces.lastOrNull()

    override fun expectPagesAt(place: PagePlace) {
        pagePlaces += place
    }

    /** What new sessions have as [FakeEngineSession.reportsLoads]. */
    var reportsLoads = true

    /** The level [setTrackingProtection] last applied. */
    var trackingProtection: TrackingProtection = TrackingProtection.Standard
        private set

    /** Every level passed to [setTrackingProtection], in order. */
    val trackingProtectionChanges = mutableListOf<TrackingProtection>()

    override fun setTrackingProtection(level: TrackingProtection) {
        trackingProtection = level
        trackingProtectionChanges += level
    }

    /** What [setDeviceTheme] last gave. */
    var isDeviceDark: Boolean? = null
        private set

    override fun setDeviceTheme(isDark: Boolean) {
        isDeviceDark = isDark
    }

    /** What [setDarkPages] last asked for. */
    var darkPages = false
        private set

    /** The sites [setDarkPageSites] last gave for regular sessions, and for private ones. */
    var darkPageSites: Map<String, Boolean> = emptyMap()
        private set
    var privateDarkPageSites: Map<String, Boolean> = emptyMap()
        private set

    override fun setDarkPages(enabled: Boolean) {
        darkPages = enabled
    }

    override fun setDarkPageSites(
        sites: Map<String, Boolean>,
        privateSites: Map<String, Boolean>,
    ) {
        darkPageSites = sites
        privateDarkPageSites = privateSites
    }

    /** What [setDarkPagesPaused] last asked for. */
    var darkPagesPaused = false
        private set

    override fun setDarkPagesPaused(paused: Boolean) {
        darkPagesPaused = paused
    }

    /** Whether the engine would darken [origin]'s pages, by all it has been told. */
    fun darkens(
        origin: String,
        isPrivate: Boolean = false,
    ): Boolean = !darkPagesPaused && ((if (isPrivate) privateDarkPageSites else darkPageSites)[origin] ?: darkPages)

    /** What [setLinkPreviews] last asked for. */
    var linkPreviews = LinkPreviews.Off
        private set

    override fun setLinkPreviews(previews: LinkPreviews) {
        linkPreviews = previews
    }

    override val devConsole = FakeDevConsoleBridge()

    override val sitePermissions = FakeSitePermissions()

    override val siteData = FakeSiteDataStore()

    override val translator = FakePageTranslator()

    /** What [setCapturePolicy] last set, for a test to ask as the engine does. */
    var capturePolicy: CapturePolicy? = null
        private set

    override fun setCapturePolicy(policy: CapturePolicy?) {
        capturePolicy = policy
    }

    /** The launcher [setActivityLauncher] last set: the visible activity, or null. */
    var activityLauncher: EngineActivityLauncher? = null
        private set

    override fun setActivityLauncher(launcher: EngineActivityLauncher?) {
        activityLauncher = launcher
    }

    override fun releaseActivityLauncher(launcher: EngineActivityLauncher) {
        if (activityLauncher === launcher) activityLauncher = null
    }

    /** How many times [clearBrowsingData] ran. */
    var browsingDataClears = 0
        private set

    override suspend fun clearBrowsingData() {
        browsingDataClears++
    }
}

/**
 * An [EngineSession] with an in-memory history. [loadUrl] starts a load that stays in
 * progress until [finishLoading]; navigation updates `canGoBack` and `canGoForward` as the
 * engine would, and a regular session reports each web page it commits as a visit and a
 * change to its saved state. [saveState] serializes the history, so a restored fake session
 * comes back with it, and a private one, like the engine's, returns nothing. [snapshot] holds
 * the same for either kind, and waits for [snapshotGate] when a test sets one. [showFavicon]
 * plays the page's icon arriving. Navigations ask the [DesktopModePolicy] first as the engine's do:
 * [loadUrl], [reload], Back and Forward, a link the user follows ([followLink]) and a page or server
 * sending the tab on ([sendTo]).
 *
 * Find in page searches [pageText], case-insensitively, and answers at once.
 *
 * The test plays the page asking with [showPrompt] and [requestPermission]; the requests
 * record their own answers through the callbacks the test builds them with. [close]
 * dismisses whatever is still pending, as the engine's session does.
 *
 * Media plays as the page reports it ([updateMedia]); the media commands move it the way the
 * engine's media session answers them and count each call. [requestDownload] plays a response
 * the engine would not display.
 */
class FakeEngineSession(
    override val isPrivate: Boolean = false,
    desktopMode: Boolean = false,
) : EngineSession {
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
    override val permissionRequest: StateFlow<EnginePermissionRequest?> = permissions.current

    private val mutableFavicon = MutableStateFlow<EngineFavicon?>(null)
    override val favicon: StateFlow<EngineFavicon?> = mutableFavicon.asStateFlow()

    /** Prompts and permission requests still waiting for an answer. */
    val pendingRequests: Int get() = prompts.size + permissions.size

    private val history = mutableListOf<String>()
    private var index = -1

    /** Every URL passed to [loadUrl], in order. */
    val loadedUrls = mutableListOf<String>()
    var reloads = 0
        private set

    /** How many of the [reloads] bypassed the cache. */
    var hardReloads = 0
        private set
    var stops = 0
        private set
    var desktopReloads = 0
        private set

    /** The room its page had for the bar before anything showed it. */
    var expectedToolbar = 0
        internal set

    var dynamicToolbarMaxHeight = 0
        private set
    var visibleToolbarHeight = 0
        private set
    var isClosed = false
        private set
    var mediaPlays = 0
        private set
    var mediaPauses = 0
        private set
    var mediaStops = 0
        private set

    /** The mode the next navigation loads in, as [setDesktopMode] last asked. */
    var requestedDesktopMode = desktopMode
        private set

    /** Every state [restoreState] accepted, in order. */
    val restoredStates = mutableListOf<String>()

    /** What [captureThumbnail] and [captureFrame] return while the session shows a page. */
    var thumbnail: Bitmap? = null
    var thumbnailCaptures = 0
        private set

    /** What [samplePageEdgeColors] returns while the session shows a page, as ARGB colors. */
    var pageTopColor: Int? = null

    /** The page's background at its top, or the top's color without one. */
    var pageBackground: Int? = null

    /** The bottom's, or the top's without one. */
    var pageBottomColor: Int? = null
    var pageEdgeSamples = 0
        private set

    private var desktopModePolicy: DesktopModePolicy? = null

    override fun setDesktopModePolicy(policy: DesktopModePolicy?) {
        desktopModePolicy = policy
    }

    /** The engine is about to request [navigation]. */
    private fun request(navigation: EngineNavigation) {
        if (LinkKind.of(navigation.url) != LinkKind.Web) return
        desktopModePolicy?.let { setDesktopMode(it.wantsDesktop(navigation), reload = false) }
    }

    /** Whether [loadUrl] reports its page at once. The engine takes a moment, and some addresses never start. */
    var reportsLoads = true

    override fun loadUrl(url: String) {
        loadedUrls += url
        isLink = false
        linkedFrom = null
        if (!reportsLoads) return
        open(EngineNavigation(url, isDirect = true))
    }

    /** Blank at once, as the engine needs no answer for it. A page still to come leaves nothing in the history. */
    override fun loadBlank() {
        if (state.value.isAwaited) history.removeAt(index--)
        open(EngineNavigation(EngineSessionState.ABOUT_BLANK, isDirect = true))
        mutableState.update { it.copy(isLoading = false, progress = 100) }
    }

    /** The session [loadLink] was last told a link was in, or null after any other load. */
    var linkedFrom: EngineSession? = null
        private set

    override fun loadLink(
        url: String,
        from: EngineSession?,
        sendsReferrer: Boolean,
    ) {
        loadUrl(url)
        isLink = true
        linkedFrom = from
        toldReferrer = from != null && sendsReferrer
    }

    /** Whether the last load was a page's link ([loadLink]) rather than the user's own address ([loadUrl]). */
    var isLink = false
        private set

    /** Whether the last [loadLink] was to say where the link was. */
    var toldReferrer = false
        private set

    /** What [setOpensWindows] last said. */
    var opensWindows = false
        private set

    override fun setOpensWindows(opens: Boolean) {
        opensWindows = opens
    }

    /** What [setOffersLinkPreviews] last said. */
    var offersLinkPreviews = false
        private set

    override fun setOffersLinkPreviews(offers: Boolean) {
        offersLinkPreviews = offers
    }

    /** What [setKeepsTabLinks] last said. */
    var keepsTabLinks = false
        private set

    override fun setKeepsTabLinks(keeps: Boolean) {
        keepsTabLinks = keeps
    }

    /** The user taps a link that the page hands over, as the engine does while links are previewed. */
    fun tapLink(tap: LinkTap) {
        mutableEvents.tryEmit(EngineEvent.LinkTapped(tap))
    }

    /** The user follows a link on the page to [url]. */
    fun followLink(url: String) = open(EngineNavigation(url, hasUserGesture = true))

    /** The page sends the tab on to [url] by itself, or its server does ([isRedirect]). */
    fun sendTo(
        url: String,
        isRedirect: Boolean = false,
    ) = open(EngineNavigation(url, isRedirect = isRedirect))

    /** The user follows a link to [url] that turns out to be a download: the page stays. */
    fun followLinkToDownload(url: String) = request(EngineNavigation(url, hasUserGesture = true))

    private fun open(navigation: EngineNavigation) {
        val url = navigation.url
        request(navigation)
        while (history.size > index + 1) history.removeAt(history.lastIndex)
        history += url
        index = history.lastIndex
        navigate()
    }

    override fun reload(bypassCache: Boolean) {
        reloads++
        if (bypassCache) hardReloads++
        startReload()
    }

    override fun stop() {
        stops++
        mutableState.update { it.copy(isLoading = false, loadingUrl = null) }
    }

    override fun goBack() {
        if (index > 0) {
            index--
            request(EngineNavigation(history[index], isDirect = true))
            navigate()
        }
    }

    override fun goForward() {
        if (index < history.lastIndex) {
            index++
            request(EngineNavigation(history[index], isDirect = true))
            navigate()
        }
    }

    /** The titles that pages in the history have given, and the addresses of those the user never touched. */
    private val historyTitles = mutableMapOf<String, String>()
    val untouchedPages = mutableSetOf<String>()

    override suspend fun historyPages(direction: HistoryDirection): List<EngineHistoryPage> {
        val places =
            when (direction) {
                HistoryDirection.Back -> (0 until index).reversed()
                HistoryDirection.Forward -> index + 1..history.lastIndex
            }
        return places
            .filter { it == 0 || it == history.lastIndex || history[it] !in untouchedPages }
            .map { EngineHistoryPage(it, history[it], historyTitles[history[it]].orEmpty()) }
    }

    override fun goToHistoryPage(page: EngineHistoryPage) {
        if (history.getOrNull(page.index) != page.url) return
        index = page.index
        request(EngineNavigation(page.url, isDirect = true))
        navigate()
    }

    override fun setDesktopMode(
        enabled: Boolean,
        reload: Boolean,
    ) {
        requestedDesktopMode = enabled
        when {
            state.value.isBlank -> {
                mutableState.update { it.copy(desktopMode = enabled) }
            }

            reload -> {
                desktopReloads++
                startReload()
            }
        }
    }

    override fun setDynamicToolbarMaxHeight(heightPx: Int) {
        dynamicToolbarMaxHeight = heightPx.coerceAtLeast(0)
        visibleToolbarHeight = visibleToolbarHeight.coerceAtMost(dynamicToolbarMaxHeight)
    }

    override fun setVisibleToolbarHeight(heightPx: Int) {
        visibleToolbarHeight = heightPx.coerceIn(0, dynamicToolbarMaxHeight)
    }

    /** Whether each [scrollToTop] so far was to be smooth. The page itself goes nowhere until the test [scrollTo]s it. */
    val scrollsToTop = mutableListOf<Boolean>()

    override fun scrollToTop(smooth: Boolean) {
        scrollsToTop += smooth
    }

    override fun exitFullScreen() {
        mutableState.update { it.copy(isFullScreen = false) }
    }

    override fun playMedia() {
        mediaPlays++
        if (state.value.media.isActive) updateMedia { it.playing() }
    }

    override fun pauseMedia() {
        mediaPauses++
        if (state.value.media.isActive) updateMedia { it.paused() }
    }

    override fun stopMedia() {
        mediaStops++
        if (state.value.media.isActive) updateMedia { it.stopped() }
    }

    /** Whether the page is put aside, silent and hidden ([setShelved]). */
    var isShelved = false
        private set

    override fun setShelved(shelved: Boolean) {
        isShelved = shelved
    }

    /** What [setHistoryBefore] last said. */
    var historyBefore: FakeEngineSession? = null
        private set

    override fun setHistoryBefore(session: EngineSession) {
        historyBefore = session as FakeEngineSession
    }

    /** The pages up to the one this session is at, after those of the session before it. */
    private fun historyToHere(): List<String> = historyBefore?.historyToHere().orEmpty() + history.take(index + 1)

    override fun saveState(): String? {
        val here = historyToHere()
        if (isPrivate || here.isEmpty()) return null
        return (listOf(STATE_HEADER, here.lastIndex.toString()) + here + history.drop(index + 1)).joinToString("\n")
    }

    /** How many times [flushState] was asked for. */
    var stateFlushes = 0
        private set

    override fun flushState() {
        stateFlushes++
    }

    override fun restoreState(serialized: String): Boolean {
        val lines = serialized.split("\n")
        val restoredIndex = lines.getOrNull(1)?.toIntOrNull()
        val restoredHistory = lines.drop(2)
        if (lines.first() != STATE_HEADER || restoredIndex == null || restoredIndex !in restoredHistory.indices) {
            return false
        }
        restoredStates += serialized
        show(restoredHistory, restoredIndex)
        return true
    }

    private class Snapshot(
        val history: List<String>,
        val index: Int,
    ) : EngineSessionSnapshot

    /** When set, [snapshot] answers only once this completes, for a test to act meanwhile. */
    var snapshotGate: CompletableDeferred<Unit>? = null

    /** How many times [restore] brought a snapshot back. */
    var snapshotRestores = 0
        private set

    override suspend fun snapshot(): EngineSessionSnapshot? {
        stateFlushes++
        snapshotGate?.await()
        val here = historyToHere()
        if (here.isEmpty()) return null
        return Snapshot(here + history.drop(index + 1), here.lastIndex)
    }

    override fun restore(snapshot: EngineSessionSnapshot): Boolean {
        if (snapshot !is Snapshot) return false
        snapshotRestores++
        show(snapshot.history, snapshot.index)
        return true
    }

    private fun show(
        restoredHistory: List<String>,
        restoredIndex: Int,
    ) {
        history.clear()
        history += restoredHistory
        index = restoredIndex
        navigate(record = false)
    }

    override suspend fun captureThumbnail(maxWidthPx: Int): Bitmap? {
        thumbnailCaptures++
        return thumbnail.takeUnless { isClosed || !state.value.hasPage }
    }

    override suspend fun captureFrame(): Bitmap? = thumbnail.takeUnless { isClosed || !state.value.hasPage }

    override suspend fun samplePageEdgeColors(): PageEdgeColors? {
        pageEdgeSamples++
        val top = pageTopColor.takeUnless { isClosed || !state.value.hasPage } ?: return null
        return PageEdgeColors(top, background = pageBackground ?: top, bottom = pageBottomColor ?: top)
    }

    /** What find in page searches. */
    var pageText: String = ""

    private val mutableFindState = MutableStateFlow(EngineFindState())
    override val findState: StateFlow<EngineFindState> = mutableFindState.asStateFlow()

    /** How many times [clearFind] removed a search that was showing. */
    var findClears = 0
        private set

    override fun findInPage(query: String) {
        if (query.isEmpty()) {
            clearFind()
            return
        }
        val total = countMatches(query)
        mutableFindState.value =
            EngineFindState(
                query = query,
                currentMatch =
                    if (total >
                        0
                    ) {
                        1
                    } else {
                        0
                    },
                totalMatches = total,
                isActive = true,
            )
    }

    override fun findNext() = stepFind(1)

    override fun findPrevious() = stepFind(-1)

    override fun clearFind() {
        if (mutableFindState.value.isActive) findClears++
        mutableFindState.value = EngineFindState()
    }

    private val mutableTranslation = MutableStateFlow(PageTranslation())
    override val translation: StateFlow<PageTranslation> = mutableTranslation.asStateFlow()

    /** Every pair passed to [translate], in order. */
    val translations = mutableListOf<LanguagePair>()

    /** How many times [showOriginal] was called. */
    var originalsShown = 0
        private set

    override fun translate(pair: LanguagePair) {
        translations += pair
        mutableTranslation.update { it.copy(stage = PageTranslation.Stage.Preparing, pair = pair, problem = null) }
    }

    override fun showOriginal() {
        originalsShown++
        mutableTranslation.update { it.copy(stage = PageTranslation.Stage.Original, pair = null, problem = null) }
    }

    /** Plays what the engine tells of the page's language and its translation. */
    fun updateTranslation(change: (PageTranslation) -> PageTranslation) = mutableTranslation.update(change)

    private val mutableSelection = MutableStateFlow<PageSelection?>(null)
    override val selection: StateFlow<PageSelection?> = mutableSelection.asStateFlow()

    /** Whether the app has the actions for selected text, rather than Android's toolbar. */
    var offersSelectionActions = false
        private set

    /** What the user has selected, whoever has the actions for it. */
    var selectedText: String? = null
        private set

    /** Everything [copySelection] copied, in order. */
    val copiedSelections = mutableListOf<String>()

    /** The user selects [text] on the page, or taps it away with null. */
    fun select(text: String?) {
        selectedText = text
        publishSelection()
    }

    private fun publishSelection() {
        mutableSelection.value = selectedText?.takeIf { offersSelectionActions }?.let(::PageSelection)
    }

    override fun setOffersSelectionActions(offers: Boolean) {
        offersSelectionActions = offers
        publishSelection()
    }

    override fun copySelection() {
        mutableSelection.value?.let { copiedSelections += it.text }
    }

    override fun selectAll() {
        if (mutableSelection.value != null) select(pageText)
    }

    /** How often the app gave the page the focus. */
    var keyboardHolds = 0
        private set

    override fun holdKeyboard() {
        keyboardHolds++
    }

    override fun clearSelection() {
        if (mutableSelection.value != null) select(null)
    }

    private fun stepFind(by: Int) {
        val find = mutableFindState.value
        if (!find.isActive || !find.hasMatches) return
        val next = (find.currentMatch - 1 + by).mod(find.totalMatches) + 1
        mutableFindState.value = find.copy(currentMatch = next)
    }

    private fun countMatches(query: String): Int {
        var count = 0
        var from = pageText.indexOf(query, ignoreCase = true)
        while (from >= 0) {
            count++
            from = pageText.indexOf(query, from + query.length, ignoreCase = true)
        }
        return count
    }

    override fun close() {
        if (isClosed) return
        isClosed = true
        prompts.close()
        permissions.close()
        mutableState.update { it.copy(media = it.media.deactivated(), isCapturing = false) }
    }

    /** The page opens [request] (an alert, a `<select>`, a file input), behind any already open. */
    fun <T : EnginePromptRequest> showPrompt(request: T): T = request.also(prompts::add)

    /** A site, or the engine on its behalf, asks for [request]. */
    fun <T : EnginePermissionRequest> requestPermission(request: T): T = request.also(permissions::add)

    /** The page reports [event]: a link for a new tab or another app, or anything else. */
    fun emit(event: EngineEvent) {
        mutableEvents.tryEmit(event)
    }

    /** The page leads to a response the engine would not display. */
    fun requestDownload(request: DownloadRequest) = emit(EngineEvent.DownloadRequested(request))

    /** The icon of the page at [pageUrl] (the one showing by default) arrives. */
    fun showFavicon(
        icon: Bitmap,
        pageUrl: String = state.value.url,
    ) {
        mutableFavicon.value = EngineFavicon(pageUrl, icon)
    }

    /** The page's media session changes: activated, playing, paused, fullscreen. */
    fun updateMedia(transform: (MediaPlaybackState) -> MediaPlaybackState) {
        mutableState.update { it.copy(media = transform(it.media)) }
    }

    /**
     * The user follows a `target="_blank"` link to [url] in the page, or without a [pageUrl] in another site's
     * frame there. The engine loads it itself in [window], if given one.
     */
    fun openInNewTab(
        url: String,
        pageUrl: String? = state.value.url,
        window: FakeEngineSession? = null,
    ) {
        window?.open(EngineNavigation(url, hasUserGesture = true))
        emit(EngineEvent.OpenInNewTab(url, pageUrl, window))
    }

    /** The page closes itself, as far as the engine lets it (`window.close()`). */
    fun requestClose() {
        mutableState.update { it.copy(isCloseRequested = true) }
    }

    /** The user holds a finger on a link, an image or both. */
    fun longPress(hold: PageHold) = emit(EngineEvent.LongPressed(hold))

    /** The user holds a finger on a link. */
    fun longPressLink(link: PageLink) = longPress(PageHold(link = link))

    /** What [loadImage] answers, by address; anything else is unreachable. */
    val images = mutableMapOf<String, PageImageResult>()

    /** Every image [loadImage] was asked for, in order. */
    val loadedImages = mutableListOf<PageImage>()

    /** When set, [loadImage] answers only once this completes. */
    var imageGate: CompletableDeferred<Unit>? = null

    override suspend fun loadImage(image: PageImage): PageImageResult {
        loadedImages += image
        imageGate?.await()
        return images[image.url] ?: PageImageResult.Failed(ImageProblem.Unreachable)
    }

    /** The user follows a link that belongs to another app. */
    fun followExternalLink(
        link: ExternalLink,
        pageUrl: String? = state.value.url,
    ) = emit(EngineEvent.ExternalAppLink(link, pageUrl))

    /** True unless a test empties the surface: most have no use for the engine's delay. */
    private val mutableSurfacePainted = MutableStateFlow(true)
    override val surfacePainted: StateFlow<Boolean> = mutableSurfacePainted.asStateFlow()

    /** The session is given a new surface, which shows nothing until [paintSurface]. */
    fun emptySurface() {
        mutableSurfacePainted.value = false
    }

    /** The page's frame reaches the surface showing it. */
    fun paintSurface() {
        mutableSurfacePainted.value = true
    }

    /** The page drew for the first time, still loading. */
    fun paint() {
        mutableState.update { it.copy(hasPainted = true) }
    }

    /**
     * A load has started over the page, and nothing has come of it yet: the page's own, or of [askedUrl], which
     * the user asked for. [stop], or [finishLoading], ends it with the page still there.
     */
    fun startLoad(askedUrl: String? = null) {
        mutableState.update { it.copy(isLoading = true, progress = 10, loadingUrl = askedUrl) }
    }

    /** The session is on its way to [url], and shows no page: a new window, or an address that failed. */
    fun awaitPage(url: String) {
        mutableState.update {
            it.copy(
                url = url,
                loadingUrl = null,
                isAwaited = true,
                title = "",
                isLoading = true,
                isSecure = false,
                hasPainted = false,
            )
        }
    }

    /** The page finished loading (having drawn), with [title] if given. */
    fun finishLoading(title: String? = null) {
        if (title != null) historyTitles[state.value.url] = title
        mutableState.update {
            it.copy(
                isLoading = false,
                progress = 100,
                loadingUrl = null,
                isAwaited = false,
                title = title ?: it.title,
                hasPainted = true,
            )
        }
    }

    /** The page was put at [scrollY] without scrolling there, as a restored one is. */
    fun placeAt(scrollY: Int) {
        mutableScroll.update { it.placedAt(scrollY) }
    }

    /** The page scrolled to [scrollY], as GeckoView's scroll delegate reports it. */
    fun scrollTo(scrollY: Int) {
        mutableScroll.update { it.scrolledTo(scrollY) }
    }

    /** The page asks for the chrome back. */
    fun requestToolbar() {
        mutableEvents.tryEmit(EngineEvent.ShowToolbarRequested)
    }

    /** Any other change to the page state: security, fullscreen, progress. */
    fun update(transform: (EngineSessionState) -> EngineSessionState) {
        mutableState.update(transform)
    }

    private fun startReload() {
        if (state.value.isBlank) return
        request(EngineNavigation(state.value.url))
        mutableState.update { it.copy(isLoading = true, progress = 0, desktopMode = requestedDesktopMode) }
    }

    private fun navigate(record: Boolean = true) {
        val url = history[index]
        mutableState.update {
            it.copy(
                url = url,
                loadingUrl = null,
                isAwaited = false,
                title = if (url == it.url) it.title else "",
                isLoading = true,
                progress = 10,
                isSecure = url.startsWith("https://"),
                canGoBack = index > 0,
                canGoForward = index < history.lastIndex,
                desktopMode = requestedDesktopMode,
            )
        }
        mutableScroll.update { it.placedAt(0) }
        if (!isPrivate) {
            if (record && LinkKind.of(url) == LinkKind.Web) mutableEvents.tryEmit(EngineEvent.PageVisited(url))
            mutableSavedStateVersion.update { it + 1 }
        }
    }

    private companion object {
        const val STATE_HEADER = "fake-session-state:1"
    }
}
