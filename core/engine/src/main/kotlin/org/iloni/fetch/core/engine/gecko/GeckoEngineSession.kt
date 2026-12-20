package org.iloni.fetch.core.engine.gecko

import android.os.SystemClock
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.iloni.fetch.core.engine.EngineEvent
import org.iloni.fetch.core.engine.EngineScroll
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.EngineSessionState
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.NavigationDelegate.LoadRequest
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.WebRequestError

/**
 * [EngineSession] over one [GeckoSession]. GeckoView calls its delegates on the main thread;
 * each one maps onto the session's state flows. The session is attached to at most one
 * [GeckoView] at a time ([attach], [detach]), and remembers the toolbar geometry so a new
 * view picks it up.
 */
internal class GeckoEngineSession(
    private val runtime: GeckoRuntime,
    override val isPrivate: Boolean,
    desktopMode: Boolean,
) : EngineSession {
    val session = GeckoSession(sessionSettings(isPrivate, desktopMode))

    private val mutableState = MutableStateFlow(EngineSessionState(isPrivate = isPrivate, desktopMode = desktopMode))
    override val state: StateFlow<EngineSessionState> = mutableState.asStateFlow()

    private val mutableScroll = MutableStateFlow(EngineScroll())
    override val scroll: StateFlow<EngineScroll> = mutableScroll.asStateFlow()

    private val mutableEvents =
        MutableSharedFlow<EngineEvent>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val events: SharedFlow<EngineEvent> = mutableEvents.asSharedFlow()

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

    init {
        session.navigationDelegate = Navigation()
        session.progressDelegate = Progress()
        session.contentDelegate = Content()
        session.scrollDelegate = Scroll()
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

    override fun close() {
        if (closed) return
        closed = true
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
            when (loadDecision(request.target, request.hasUserGesture, request.uri)) {
                LoadDecision.Allow -> {
                    null
                }

                LoadDecision.OpenHere -> {
                    // One tab for now: a link meant for a new window opens in this one.
                    session.loadUri(request.uri)
                    GeckoResult.fromValue(AllowOrDeny.DENY)
                }

                LoadDecision.Deny -> {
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

        override fun onCrash(session: GeckoSession) = onContentProcessGone()

        override fun onKill(session: GeckoSession) = onContentProcessGone()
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

/** What to do with a navigation GeckoView asks about. */
internal enum class LoadDecision { Allow, OpenHere, Deny }

/**
 * Links that target a new window open in the current tab while there is only one; a new
 * window the user did not ask for (a pop-up opened without a gesture) is refused. Only web
 * addresses are reopened: Fetch loads them with its own authority, which must never carry a
 * page into a `file:`, `data:` or other local document that Gecko would refuse it.
 */
internal fun loadDecision(
    target: Int,
    hasUserGesture: Boolean,
    uri: String,
): LoadDecision =
    when {
        target != GeckoSession.NavigationDelegate.TARGET_WINDOW_NEW -> LoadDecision.Allow
        hasUserGesture && uri.isWebUrl() -> LoadDecision.OpenHere
        else -> LoadDecision.Deny
    }

private fun String.isWebUrl(): Boolean =
    startsWith("https://", ignoreCase = true) || startsWith("http://", ignoreCase = true)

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
    )

/** The address changed, including same-document navigations, which keep the title. */
internal fun EngineSessionState.locationChanged(url: String): EngineSessionState = copy(url = url)

internal fun EngineSessionState.pageStopped(): EngineSessionState = copy(isLoading = false, progress = 100)

internal fun EngineSessionState.progressed(progress: Int): EngineSessionState =
    copy(progress = progress.coerceIn(0, 100))
