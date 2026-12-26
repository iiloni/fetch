package org.iloni.fetch.browser

import org.iloni.fetch.core.data.sites.siteOrigin

/** The page in the tab [openerId] wants the window it opened, in the tab [windowId], back in front. */
data class WindowCall(
    val windowId: String,
    val openerId: String,
)

/**
 * Tells whether it is its opener that calls a window to the front, right after the user's tap. The engine reports a
 * window that calls itself just the same (ADR 0001), and that must not count. When in doubt, it was not the opener.
 */
internal class WindowCalls(
    /** Milliseconds that only ever go up. */
    private val uptime: () -> Long,
) {
    private var shownTab: String? = null

    /** The last tap on the page showing, since it is. */
    private var tappedAt: Long? = null

    /** [tabId] is the active tab now. */
    fun onShown(tabId: String?) {
        if (tabId == shownTab) return
        shownTab = tabId
        tappedAt = null
    }

    fun onTap(tabId: String) {
        if (tabId == shownTab) tappedAt = uptime()
    }

    /**
     * Whether the page at [openerUrl], in the tab [openerId], called the window at [windowUrl]. [sentFrom] is the page or
     * frame that has just sent the window to an address at the user's touch, if one did.
     */
    fun isFromOpener(
        openerId: String,
        openerUrl: String,
        windowUrl: String,
        sentFrom: String?,
    ): Boolean {
        if (openerId != shownTab) return false
        val site = siteOrigin(openerUrl) ?: return false
        val isJustTapped = tappedAt.let { it != null && uptime() - it <= RIGHT_AFTER_MS }
        return when {
            // By site: the engine may still name the address the page had before it changed it by itself.
            sentFrom != null && siteOrigin(sentFrom) == site -> true

            // A frame in the page, as sign-in buttons are, unless it is the window going on by itself.
            sentFrom != null -> isJustTapped && sentFrom.substringBefore('#') != windowUrl.substringBefore('#')

            // Nothing says who called. Within one site it makes no difference.
            else -> isJustTapped && siteOrigin(windowUrl) == site
        }
    }

    private companion object {
        /** For as long as Gecko lets a page act on a tap (`dom.user_activation.transient.timeout`). */
        const val RIGHT_AFTER_MS = 5_000L
    }
}
