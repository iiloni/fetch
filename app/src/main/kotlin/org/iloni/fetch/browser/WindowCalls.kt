package org.iloni.fetch.browser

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

    /** The last tap on any page. */
    private var lastTapAt: Long? = null

    /** Windows that have called themselves. */
    private val selfish: MutableSet<EngineSession> = Collections.newSetFromMap(WeakHashMap())

    /** [tabId] is the active tab now. */
    fun onShown(tabId: String?) {
        if (tabId == shownTab) return
        shownTab = tabId
        tappedAt = null
    }

    fun onTap(tabId: String) {
        lastTapAt = uptime()
        if (tabId == shownTab) tappedAt = lastTapAt
    }

    /**
     * Whether the page at [openerUrl], in the tab [openerId], called [window]. [sentFrom] is the page that has just sent the
     * window to an address at the user's touch, if one did.
     */
    fun isFromOpener(
        window: EngineSession,
        openerId: String,
        openerUrl: String,
        sentFrom: String?,
    ): Boolean {
        val isShown = openerId == shownTab
        if (sentFrom != null && sentFrom.substringBefore('#') == openerUrl.substringBefore('#')) return isShown
        val now = uptime()
        // The engine lets no other page call it so long after a tap.
        if (lastTapAt.let { it == null || now - it > ENGINE_ALLOWS_MS }) selfish += window
        return isShown && window !in selfish && tappedAt.let { it != null && now - it <= RIGHT_AFTER_MS }
    }

    private companion object {
        const val RIGHT_AFTER_MS = 2_000L

        /** Gecko's own five seconds (`dom.user_activation.transient.timeout`), and one for what is on its way. */
        const val ENGINE_ALLOWS_MS = 6_000L
    }
}
