package org.iloni.fetch.core.engine.gecko

import org.iloni.fetch.core.engine.EngineSessionState

/**
 * Keeps the blank document a session opens with from passing for its page. Gecko reports that
 * document (`about:blank`, with no history) after a restore or a first load was already asked
 * for, so passing it on would show the new tab page for a moment and forget the saved address,
 * title and history on the way to the page itself.
 *
 * From [expect] until the page's own address is reported, only that page's callbacks count. A new tab page that is
 * restored never has its address reported, so the history it was saved with stands until another page is there.
 */
internal class FirstPageGate {
    private var expecting = false
    private var started = false
    private var restored = false

    /**
     * The session was asked for [url], which may have [started][hasStarted]; a blank page has nothing to wait for.
     * With [isRestored], it comes with the history it was saved with.
     */
    fun expect(
        url: String,
        hasStarted: Boolean = false,
        isRestored: Boolean = false,
    ) {
        expecting = !isBlank(url)
        started = hasStarted
        restored = isRestored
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
        if (isBlank(url)) return !expecting
        expecting = false
        restored = false
        return true
    }

    /** The current document stopped loading: whether to report it. */
    fun admitsStop(): Boolean {
        if (!expecting) return true
        if (!started) return false
        // A page that never got an address (a download, a failed load) is not coming any more.
        expecting = false
        restored = false
        return true
    }

    /** Whether progress, the title and security belong to the page. */
    val admitsDocument: Boolean get() = !expecting || started

    /** Whether back and forward belong to the page: its history arrives with its address. */
    val admitsHistory: Boolean get() = !expecting && !restored

    /** Whether a restored page is still to come. Until it is there, Gecko may lose a step through its history. */
    val awaitsRestored: Boolean get() = expecting && restored

    private fun isBlank(url: String) = url.isEmpty() || url == EngineSessionState.ABOUT_BLANK
}
