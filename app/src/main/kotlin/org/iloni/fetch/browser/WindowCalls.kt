package org.iloni.fetch.browser

import org.iloni.fetch.core.data.sites.siteOrigin
import org.iloni.fetch.core.engine.EngineSession
import java.util.Collections
import java.util.WeakHashMap

/** The page in the tab [openerId] wants the window it opened, in the tab [windowId], back in front. */
data class WindowCall(
    val windowId: String,
    val openerId: String,
)

/**
 * Tells whether it is its opener that calls a window to the front, right after the user's tap. The engine reports a
 * window that calls itself just the same, at any time and without a tap (ADR 0001), and that must not count. When
 * in doubt, it was not the opener.
 */
internal class WindowCalls(
    /** Milliseconds that only ever go up. */
    private val uptime: () -> Long,
) {
    private var shownTab: String? = null

    /** The last tap on the page showing, since it is. */
    private var tappedAt: Long? = null

    /** The user's last input on each page, tap or not. */
    private val inputAt = WeakHashMap<EngineSession, Long>()

    /** Windows that have called themselves. */
    private val selfish: MutableSet<EngineSession> = Collections.newSetFromMap(WeakHashMap())

    /** [tabId] is the active tab now. */
    fun onShown(tabId: String?) {
        if (tabId == shownTab) return
        shownTab = tabId
        tappedAt = null
    }

    /** The user did something to [page], in the tab [tabId]. */
    fun onInput(
        page: EngineSession,
        tabId: String,
        isTap: Boolean,
    ) {
        inputAt[page] = uptime()
        if (isTap && tabId == shownTab) tappedAt = uptime()
    }

    /** [opener] has opened a window, which takes the user's input too. */
    fun onOpened(opener: EngineSession) {
        inputAt[opener] = uptime()
    }

    /**
     * Whether [opener], the page in the tab [openerId], called [window]. [sentFrom] is the page that has just sent the window
     * to an address at the user's touch, if one did.
     */
    fun isFromOpener(
        window: EngineSession,
        opener: EngineSession,
        openerId: String,
        sentFrom: String?,
    ): Boolean {
        val isShown = openerId == shownTab
        if (sentFrom != null && isPageOf(sentFrom, opener, window)) return isShown
        val now = uptime()
        // The engine lets no other page call it so long after the user's input there.
        if (inputAt[opener].let { it == null || now - it > ENGINE_ALLOWS_MS }) selfish += window
        return isShown && window !in selfish && tappedAt.let { it != null && now - it <= RIGHT_AFTER_MS }
    }

    /**
     * Whether [url] is the page in [opener]. The engine may still name the address that page had before it changed it by
     * itself, so any of the same site will do, unless [window] is there as well.
     */
    private fun isPageOf(
        url: String,
        opener: EngineSession,
        window: EngineSession,
    ): Boolean {
        val showing = opener.state.value.url
        if (url.substringBefore('#') == showing.substringBefore('#')) return true
        val origin = siteOrigin(url) ?: return false
        return origin == siteOrigin(showing) && origin != siteOrigin(window.state.value.url)
    }

    private companion object {
        const val RIGHT_AFTER_MS = 2_000L

        /** Gecko's own five seconds (`dom.user_activation.transient.timeout`), and one for what is on its way. */
        const val ENGINE_ALLOWS_MS = 6_000L
    }
}
