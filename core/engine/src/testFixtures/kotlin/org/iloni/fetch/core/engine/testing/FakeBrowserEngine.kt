package org.iloni.fetch.core.engine.testing

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.iloni.fetch.core.engine.BrowserEngine
import org.iloni.fetch.core.engine.EngineEvent
import org.iloni.fetch.core.engine.EngineInfo
import org.iloni.fetch.core.engine.EngineScroll
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.EngineSessionState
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
    ): FakeEngineSession = FakeEngineSession(isPrivate, desktopMode).also(sessions::add)

    /** The level [setTrackingProtection] last applied. */
    var trackingProtection: TrackingProtection = TrackingProtection.Standard
        private set

    /** Every level passed to [setTrackingProtection], in order. */
    val trackingProtectionChanges = mutableListOf<TrackingProtection>()

    override fun setTrackingProtection(level: TrackingProtection) {
        trackingProtection = level
        trackingProtectionChanges += level
    }
}

/**
 * An [EngineSession] with an in-memory history. [loadUrl] starts a load that stays in
 * progress until [finishLoading]; navigation updates `canGoBack` and `canGoForward` as the
 * engine would.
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

    private val history = mutableListOf<String>()
    private var index = -1

    /** Every URL passed to [loadUrl], in order. */
    val loadedUrls = mutableListOf<String>()
    var reloads = 0
        private set
    var stops = 0
        private set
    var desktopReloads = 0
        private set
    var dynamicToolbarMaxHeight = 0
        private set
    var visibleToolbarHeight = 0
        private set
    var isClosed = false
        private set

    /** The mode the next navigation loads in, as [setDesktopMode] last asked. */
    var requestedDesktopMode = desktopMode
        private set

    override fun loadUrl(url: String) {
        loadedUrls += url
        while (history.size > index + 1) history.removeAt(history.lastIndex)
        history += url
        index = history.lastIndex
        navigate()
    }

    override fun reload(bypassCache: Boolean) {
        reloads++
        startReload()
    }

    override fun stop() {
        stops++
        mutableState.update { it.copy(isLoading = false) }
    }

    override fun goBack() {
        if (index > 0) {
            index--
            navigate()
        }
    }

    override fun goForward() {
        if (index < history.lastIndex) {
            index++
            navigate()
        }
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

    override fun exitFullScreen() {
        mutableState.update { it.copy(isFullScreen = false) }
    }

    override fun close() {
        isClosed = true
    }

    /** The page finished loading, with [title] if given. */
    fun finishLoading(title: String? = null) {
        mutableState.update { it.copy(isLoading = false, progress = 100, title = title ?: it.title) }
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
        mutableState.update { it.copy(isLoading = true, progress = 0, desktopMode = requestedDesktopMode) }
    }

    private fun navigate() {
        val url = history[index]
        mutableState.update {
            it.copy(
                url = url,
                title = "",
                isLoading = true,
                progress = 10,
                isSecure = url.startsWith("https://"),
                canGoBack = index > 0,
                canGoForward = index < history.lastIndex,
                desktopMode = requestedDesktopMode,
            )
        }
        mutableScroll.value = EngineScroll()
    }
}
