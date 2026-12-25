package org.iloni.fetch.core.engine.gecko

import org.iloni.fetch.core.engine.EngineSessionState

/**
 * Keeps the blank document a session opens with from passing for its page. Gecko reports that
 * document (`about:blank`, with no history) after a restore or a first load was already asked
 * for, so passing it on would show the new tab page for a moment and forget the saved address,
 * title and history on the way to the page itself.
 *
 * From [expect] until the page's own address is reported, only that page's callbacks count.
 */
internal class FirstPageGate {
    private var expecting = false
    private var started = false

    /** The session was asked for [url], which may have [started][hasStarted]; a blank page has nothing to wait for. */
    fun expect(
        url: String,
        hasStarted: Boolean = false,
    ) {
        expecting = !isBlank(url)
        started = hasStarted
    }

    /** A document started loading at [url]: whether to report it. */
    fun admitsStart(url: String): Boolean {
        if (!expecting) return true
        if (isBlank(url)) return false
        started = true
        return true
    }

    /** The session moved to [url]: whether to report it. */
    fun admitsLocation(url: String): Boolean {
        if (!expecting) return true
        if (isBlank(url)) return false
        expecting = false
        return true
    }

    /** The current document stopped loading: whether to report it. */
    fun admitsStop(): Boolean {
        if (!expecting) return true
        if (!started) return false
        // A page that never got an address (a download, a failed load) is not coming any more.
        expecting = false
        return true
    }

    /** Whether progress, the title and security belong to the page. */
    val admitsDocument: Boolean get() = !expecting || started

    /** Whether back and forward belong to the page: its history arrives with its address. */
    val admitsHistory: Boolean get() = !expecting

    private fun isBlank(url: String) = url.isEmpty() || url == EngineSessionState.ABOUT_BLANK
}
