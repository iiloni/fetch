package org.iloni.fetch.core.engine.gecko

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import org.iloni.fetch.core.engine.EngineEvent
import org.iloni.fetch.core.engine.EngineFindState
import org.iloni.fetch.core.engine.EnginePermissionRequest
import org.iloni.fetch.core.engine.EnginePromptRequest
import org.iloni.fetch.core.engine.EngineRequestQueue
import org.iloni.fetch.core.engine.EngineScroll
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.EngineSessionState
import org.iloni.fetch.core.engine.ExternalApps
import org.iloni.fetch.core.engine.ExternalLink
import org.iloni.fetch.core.engine.LinkKind
import org.iloni.fetch.core.engine.MediaPlaybackState
import org.iloni.fetch.core.engine.downloadRequestOf
import org.iloni.fetch.core.engine.pageBackgroundColor
import org.iloni.fetch.core.engine.webSiteOf
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.NavigationDelegate.LoadRequest
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.MediaSession
import org.mozilla.geckoview.WebRequestError
import org.mozilla.geckoview.WebResponse
import java.io.Closeable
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
 */
internal class GeckoEngineSession(
    context: Context,
    private val runtime: GeckoRuntime,
    override val isPrivate: Boolean,
    desktopMode: Boolean,
    private val externalApps: ExternalApps,
    /** Android permission requests every session shares (see [GeckoPermissionDelegate]). */
    appPermissions: EngineRequestQueue<EnginePermissionRequest>,
) : EngineSession {
    val session = GeckoSession(sessionSettings(isPrivate, desktopMode))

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

    /** Lives until [close]; only derives [permissionRequest]. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // The app's Android permission requests come first: a site of this tab may be waiting on one.
    override val permissionRequest: StateFlow<EnginePermissionRequest?> =
        combine(appPermissions.current, permissions.current) { app, site -> app ?: site }
            .stateIn(scope, SharingStarted.Eagerly, appPermissions.current.value ?: permissions.current.value)

    private var view: GeckoView? = null
    private var toolbarMaxHeight = 0
    private var visibleToolbarHeight = 0

    /** The mode the next document loads in; [state] keeps the current page's until then. */
    private var requestedDesktopMode = desktopMode

    /** The latest history and form state, to rebuild the page after its content process dies. */
    private var savedState: GeckoSession.SessionState? = null

    /** What rebuilds the page after a crash too soon after the last, run by the user's reload. */
    private var pendingRecovery: (() -> Unit)? = null
    private var lastCrashAt = Long.MIN_VALUE / 2
    private var closed = false

    /** The page's active media session, which the media commands control. */
    private var mediaSession: MediaSession? = null

    init {
        session.navigationDelegate = Navigation()
        session.progressDelegate = Progress()
        session.contentDelegate = Content()
        session.scrollDelegate = Scroll()
        session.mediaSessionDelegate = Media()
        // Private sessions record no history at all, so they get no history delegate.
        if (!isPrivate) session.historyDelegate = History()
        session.promptDelegate = GeckoPromptDelegate(context.applicationContext, prompts)
        session.permissionDelegate =
            GeckoPermissionDelegate(
                context.applicationContext,
                isPrivate,
                permissions,
                appPermissions,
            ) { state.value.url }
        session.open(runtime)
    }

    /** Shows this session in [target], taking it from any view that showed it before. */
    fun attach(target: GeckoView) {
        if (closed || view === target) return
        view?.let(::detach)
        target.setSession(session)
        view = target
        target.setDynamicToolbarMaxHeight(toolbarMaxHeight)
        target.setVerticalClipping(visibleToolbarHeight)
    }

    /** Releases the session from [target]; a no-op if another view has taken it since. */
    fun detach(target: GeckoView) {
        if (view !== target) return
        target.releaseSession()
        view = null
    }

    override fun loadUrl(url: String) {
        pendingRecovery = null
        session.loadUri(url)
    }

    override fun reload(bypassCache: Boolean) {
        val recover = pendingRecovery
        if (recover != null) {
            pendingRecovery = null
            recover()
            return
        }
        session.reload(if (bypassCache) GeckoSession.LOAD_FLAGS_BYPASS_CACHE else GeckoSession.LOAD_FLAGS_NONE)
    }

    override fun stop() = session.stop()

    override fun goBack() = session.goBack()

    override fun goForward() = session.goForward()

    override fun setDesktopMode(
        enabled: Boolean,
        reload: Boolean,
    ) {
        if (requestedDesktopMode != enabled) {
            requestedDesktopMode = enabled
            session.settings.userAgentMode = userAgentMode(enabled)
            session.settings.viewportMode = viewportMode(enabled)
        }
        when {
            // Nothing is laid out yet, so the new mode is already the page's.
            state.value.isBlank -> mutableState.update { it.copy(desktopMode = enabled) }

            reload -> reload()
        }
    }

    override fun setDynamicToolbarMaxHeight(heightPx: Int) {
        val height = heightPx.coerceAtLeast(0)
        if (height == toolbarMaxHeight) return
        toolbarMaxHeight = height
        visibleToolbarHeight = visibleToolbarHeight.coerceAtMost(height)
        // GeckoView resets the clipping when the maximum changes, so it is applied again.
        view?.setDynamicToolbarMaxHeight(height)
        view?.setVerticalClipping(visibleToolbarHeight)
    }

    override fun setVisibleToolbarHeight(heightPx: Int) {
        val height = heightPx.coerceIn(0, toolbarMaxHeight)
        if (height == visibleToolbarHeight) return
        visibleToolbarHeight = height
        view?.setVerticalClipping(height)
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

    override fun saveState(): String? = if (isPrivate) null else savedState?.toString()

    override fun restoreState(serialized: String): Boolean {
        if (closed) return false
        val restored = GeckoSession.SessionState.fromString(serialized) ?: return false
        savedState = restored
        pendingRecovery = null
        session.restoreState(restored)
        // The page reports itself as it loads; until then the bar shows where it is going.
        restored.currentPage()?.let { page ->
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
        if (closed || state.value.isBlank) return null
        val pixels =
            try {
                target.capturePixels().await()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // No surface yet, or it went away while the frame was read.
                null
            } ?: return null
        return pixels.scaledToWidth(maxWidthPx)
    }

    override suspend fun samplePageTopColor(): Int? {
        val target = view ?: return null
        if (closed || state.value.isBlank) return null
        val edge =
            try {
                target.readPageTopEdge()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The surface went away while its pixels were read.
                null
            } ?: return null
        return pageBackgroundColor(edge)
    }

    override fun close() {
        if (closed) return
        closed = true
        // Requests Gecko still sends while the session closes are refused at once.
        prompts.close()
        permissions.close()
        scope.cancel()
        // Whatever followed this tab's media (the system controls) lets it go.
        mediaSession = null
        mutableState.update { it.copy(media = it.media.deactivated()) }
        view?.let(::detach)
        if (session.isOpen) session.close()
    }

    /**
     * The content process showing this page crashed or was killed (Android reclaims it under
     * memory pressure while Fetch is in the background); GeckoView has closed the session.
     * Reopen it and rebuild the page from its saved state, unless it crashed again within
     * [CRASH_LOOP_WINDOW_MS]: then wait for the user to reload rather than crash in a loop.
     */
    private fun onContentProcessGone() {
        if (closed) return
        // Whatever the page was asking or playing died with its process.
        dismissRequests()
        mediaSession = null
        if (!session.isOpen) session.open(runtime)
        val now = SystemClock.elapsedRealtime()
        val crashLoop = now - lastCrashAt < CRASH_LOOP_WINDOW_MS
        lastCrashAt = now
        val saved = savedState
        val url = state.value.url.takeUnless { state.value.isBlank }
        val recover: (() -> Unit)? =
            when {
                saved != null -> ({ session.restoreState(saved) })
                url != null -> ({ session.loadUri(url) })
                else -> null
            }
        // The reopened session is empty; rebuilding the page reports its history again.
        mutableState.update { it.contentProcessGone() }
        if (crashLoop) pendingRecovery = recover else recover?.invoke()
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
            mutableState.update { it.locationChanged(url.orEmpty()) }
        }

        override fun onCanGoBack(
            session: GeckoSession,
            canGoBack: Boolean,
        ) {
            mutableState.update { it.copy(canGoBack = canGoBack) }
        }

        override fun onCanGoForward(
            session: GeckoSession,
            canGoForward: Boolean,
        ) {
            mutableState.update { it.copy(canGoForward = canGoForward) }
        }

        override fun onLoadRequest(
            session: GeckoSession,
            request: LoadRequest,
        ): GeckoResult<AllowOrDeny>? =
            when (
                val decision =
                    loadDecision(
                        LinkRequest(
                            uri = request.uri,
                            triggerUri = request.triggerUri,
                            target = request.target,
                            hasUserGesture = request.hasUserGesture,
                            isDirectNavigation = request.isDirectNavigation,
                        ),
                        externalApps,
                    )
            ) {
                LoadDecision.Allow -> {
                    null
                }

                LoadDecision.Deny -> {
                    GeckoResult.fromValue(AllowOrDeny.DENY)
                }

                is LoadDecision.OpenInNewTab -> {
                    mutableEvents.tryEmit(EngineEvent.OpenInNewTab(decision.url))
                    GeckoResult.fromValue(AllowOrDeny.DENY)
                }

                is LoadDecision.OpenApp -> {
                    mutableEvents.tryEmit(EngineEvent.ExternalAppLink(decision.link))
                    GeckoResult.fromValue(AllowOrDeny.DENY)
                }
            }

        override fun onLoadError(
            session: GeckoSession,
            uri: String?,
            error: WebRequestError,
        ): GeckoResult<String>? = null
    }

    private inner class Progress : GeckoSession.ProgressDelegate {
        override fun onPageStart(
            session: GeckoSession,
            url: String,
        ) {
            mutableState.update { it.pageStarted(url, requestedDesktopMode) }
            mutableScroll.value = EngineScroll()
        }

        override fun onPageStop(
            session: GeckoSession,
            success: Boolean,
        ) {
            mutableState.update { it.pageStopped() }
        }

        override fun onProgressChange(
            session: GeckoSession,
            progress: Int,
        ) {
            mutableState.update { it.progressed(progress) }
        }

        override fun onSecurityChange(
            session: GeckoSession,
            securityInfo: GeckoSession.ProgressDelegate.SecurityInformation,
        ) {
            mutableState.update { it.copy(isSecure = securityInfo.isSecure) }
        }

        override fun onSessionStateChange(
            session: GeckoSession,
            sessionState: GeckoSession.SessionState,
        ) {
            savedState = sessionState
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
            mutableState.update { it.copy(title = title.orEmpty()) }
        }

        override fun onFullScreen(
            session: GeckoSession,
            fullScreen: Boolean,
        ) {
            mutableState.update { it.copy(isFullScreen = fullScreen) }
        }

        override fun onShowDynamicToolbar(geckoSession: GeckoSession) {
            mutableEvents.tryEmit(EngineEvent.ShowToolbarRequested)
        }

        override fun onExternalResponse(
            session: GeckoSession,
            response: WebResponse,
        ) {
            closeQuietly(response.body)
            if (closed) return
            val pageUrl = state.value.url
            val emit = { userAgent: String? ->
                if (!closed) {
                    val request =
                        downloadRequestOf(
                            url = response.uri,
                            responseHeaders = response.headers,
                            pageUrl = pageUrl,
                            userAgent = userAgent,
                            isPrivate = isPrivate,
                            skipConfirmation = response.skipConfirmation,
                        )
                    mutableEvents.tryEmit(EngineEvent.DownloadRequested(request))
                }
            }
            // The fetch identifies itself as this tab does, desktop or mobile.
            session.userAgent.accept({ emit(it) }, { emit(null) })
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
            mutableScroll.update { it.scrolledTo(scrollY) }
        }
    }

    // Find in page, through GeckoView's finder. A closed session has no page to search.

    private val finder = PageFinder.of(session.finder)

    override val findState: StateFlow<EngineFindState> get() = finder.state

    override fun findInPage(query: String) {
        if (!closed) finder.find(query)
    }

    override fun findNext() {
        if (!closed) finder.next()
    }

    override fun findPrevious() {
        if (!closed) finder.previous()
    }

    override fun clearFind() {
        if (!closed) finder.clear()
    }

    companion object {
        /** A crash this soon after the previous one leaves the page for the user to reload. */
        const val CRASH_LOOP_WINDOW_MS = 15_000L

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

/** Closes Gecko's body stream of a response the app fetches itself; a failure changes nothing. */
private fun closeQuietly(stream: Closeable?) {
    try {
        stream?.close()
    } catch (_: Exception) {
        // The stream is abandoned either way.
    }
}

/** A top-level navigation GeckoView asks about, without GeckoView's types. */
internal data class LinkRequest(
    val uri: String,
    /** The page the navigation started from, if any. */
    val triggerUri: String? = null,
    val target: Int = GeckoSession.NavigationDelegate.TARGET_WINDOW_CURRENT,
    val hasUserGesture: Boolean = false,
    /** Fetch itself asked for it: a typed address, a restored tab, a link from another app. */
    val isDirectNavigation: Boolean = false,
)

/** What to do with a navigation GeckoView asks about. */
internal sealed interface LoadDecision {
    data object Allow : LoadDecision

    data object Deny : LoadDecision

    data class OpenInNewTab(
        val url: String,
    ) : LoadDecision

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
 * - A web link meant for a new window opens in a new tab; a pop-up without a gesture, or a
 *   new window for a non-web document, is refused. Fetch loads the new tab with its own
 *   authority, which must never carry a page into a local document Gecko would refuse it.
 */
internal fun loadDecision(
    request: LinkRequest,
    apps: ExternalApps,
): LoadDecision {
    val kind = LinkKind.of(request.uri)
    val followed = request.hasUserGesture && !request.isDirectNavigation
    if (kind == LinkKind.External) {
        if (!followed) return LoadDecision.Deny
        return apps.forExternalLink(request.uri)?.let(LoadDecision::OpenApp) ?: LoadDecision.Deny
    }
    if (kind == LinkKind.Web && followed && !request.staysOnSite()) {
        apps.forWebLink(request.uri)?.let { return LoadDecision.OpenApp(it) }
    }
    return when {
        request.target != GeckoSession.NavigationDelegate.TARGET_WINDOW_NEW -> LoadDecision.Allow
        request.hasUserGesture && kind == LinkKind.Web -> LoadDecision.OpenInNewTab(request.uri)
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

private fun Bitmap.scaledToWidth(maxWidthPx: Int): Bitmap {
    if (width <= maxWidthPx || maxWidthPx <= 0) return this
    val height = (height * maxWidthPx / width.toFloat()).roundToInt().coerceAtLeast(1)
    return Bitmap.createScaledBitmap(this, maxWidthPx, height, true).also { if (it !== this) recycle() }
}

// How each GeckoView callback changes the session state. Pure, so tested without the engine.

/** A new document started loading, in [desktopMode]: its title and security are not known yet. */
internal fun EngineSessionState.pageStarted(
    url: String,
    desktopMode: Boolean,
): EngineSessionState =
    copy(url = url, title = "", isLoading = true, progress = 0, isSecure = false, desktopMode = desktopMode)

/** The content process died: the address stays for a reload, nothing else of the page does. */
internal fun EngineSessionState.contentProcessGone(): EngineSessionState =
    copy(
        isLoading = false,
        progress = 0,
        canGoBack = false,
        canGoForward = false,
        isSecure = false,
        isFullScreen = false,
        media = MediaPlaybackState(),
    )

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
        title = title,
        isLoading = url.isNotEmpty(),
        progress = 0,
        canGoBack = canGoBack,
        canGoForward = canGoForward,
        isSecure = false,
    )

/** The address changed, including same-document navigations, which keep the title. */
internal fun EngineSessionState.locationChanged(url: String): EngineSessionState = copy(url = url)

internal fun EngineSessionState.pageStopped(): EngineSessionState = copy(isLoading = false, progress = 100)

internal fun EngineSessionState.progressed(progress: Int): EngineSessionState =
    copy(progress = progress.coerceIn(0, 100))
