package org.iloni.fetch.browser

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.iloni.fetch.core.engine.AddressResolver
import org.iloni.fetch.core.engine.BrowserEngine
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.RenderBackend
import org.iloni.fetch.tier.LayoutTier
import org.iloni.fetch.tier.TierOverride

/** Where typed searches go, until a setting chooses (spec: Engine and privacy). */
enum class SearchEngine(
    /** The results URL, with `%s` for the encoded query. */
    val template: String,
) {
    DuckDuckGo("https://duckduckgo.com/?q=%s"),
    Google("https://www.google.com/search?q=%s"),
    ;

    companion object {
        val Default = DuckDuckGo
    }
}

/** Milestone 1 knobs for comparing rendering and layouts live on a device. Not persisted. */
data class DebugOptions(
    val renderBackend: RenderBackend = RenderBackend.Default,
    val tierOverride: TierOverride = TierOverride.Auto,
)

/**
 * The browser's state above any activity (ADR 0003): the session and what the chrome asked
 * of it. `AppContainer` holds the one instance, so recreating the activity, folding or
 * resizing the window never reopens or reloads the page.
 *
 * Milestone 1 has a single tab. The session opens on first use (the address bar's first
 * focus or load), which is also when the engine starts.
 */
class BrowserController(
    private val engine: BrowserEngine,
    val searchEngine: SearchEngine = SearchEngine.Default,
) {
    private val mutableSession = MutableStateFlow<EngineSession?>(null)
    val session: StateFlow<EngineSession?> = mutableSession.asStateFlow()

    private val mutableDebug = MutableStateFlow(DebugOptions())
    val debug: StateFlow<DebugOptions> = mutableDebug.asStateFlow()

    private var tierWantsDesktop = false

    /** The menu's choice for this session, which wins over the tier (spec: Responsive tiers). */
    private var desktopOverride: Boolean? = null

    /** The session, opened (and the engine started) if it was not yet. */
    fun openSession(): EngineSession =
        mutableSession.value ?: engine
            .createSession(desktopMode = desktopOverride ?: tierWantsDesktop)
            .also { mutableSession.value = it }

    /** Loads what was typed, an address or a search. False when there was nothing to load. */
    fun submit(input: String): Boolean {
        val url = AddressResolver.resolve(input, searchEngine.template) ?: return false
        openSession().loadUrl(url)
        return true
    }

    fun reload() {
        mutableSession.value?.reload()
    }

    fun stop() {
        mutableSession.value?.stop()
    }

    /** Goes back in the page's history. False when there is nothing to go back to. */
    fun goBack(): Boolean {
        val session = mutableSession.value ?: return false
        if (!session.state.value.canGoBack) return false
        session.goBack()
        return true
    }

    fun goForward() {
        mutableSession.value?.goForward()
    }

    /**
     * The window moved to [tier]. Expanded asks for desktop sites and Compact for mobile ones,
     * from the next navigation, so a fold never reloads the page (ADR 0003).
     */
    fun onTierChanged(tier: LayoutTier) {
        tierWantsDesktop = tier == LayoutTier.Expanded
        if (desktopOverride == null) mutableSession.value?.setDesktopMode(tierWantsDesktop)
    }

    /** The menu's "Desktop site": switches mode and reloads the page in it. */
    fun toggleDesktopMode() {
        val session = mutableSession.value ?: return
        val desktop = !session.state.value.desktopMode
        desktopOverride = desktop
        session.setDesktopMode(desktop, reload = true)
    }

    fun setRenderBackend(backend: RenderBackend) {
        mutableDebug.update { it.copy(renderBackend = backend) }
    }

    fun setTierOverride(override: TierOverride) {
        mutableDebug.update { it.copy(tierOverride = override) }
    }
}
