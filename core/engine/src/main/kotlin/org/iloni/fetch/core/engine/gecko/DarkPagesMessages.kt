package org.iloni.fetch.core.engine.gecko

import org.json.JSONObject

/**
 * Which pages to darken: every site or none ([enabled]), and the origins that differ. While
 * [isPaused], none at all: what was chosen is only kept.
 */
internal data class DarkPages(
    val enabled: Boolean = false,
    val sites: Map<String, Boolean> = emptyMap(),
    val privateSites: Map<String, Boolean> = emptyMap(),
    val isPaused: Boolean = false,
) {
    /** What applies now: nothing while paused. One value, so no page is caught between two changes. */
    val effective: DarkPages get() = if (isPaused) DarkPages() else this

    /** Whether any page may be darkened, which takes the helper. */
    val isNeeded: Boolean get() = enabled || true in sites.values || true in privateSites.values

    /**
     * What `background.js` in the helper is told: a whole set for each kind of tab, so that a
     * regular page's process is never given a private tab's sites.
     */
    fun toMessage(): JSONObject =
        JSONObject()
            .put("regular", choices(sites))
            .put("private", choices(privateSites))

    private fun choices(sites: Map<String, Boolean>): JSONObject =
        JSONObject().put("enabled", enabled).put("sites", JSONObject(sites))
}

/**
 * The [DarkPages] asked for, which may change before and after the runtime starts. Until
 * [attach] they are only remembered; from then on they go to the runtime, at once and with each
 * change. Used on the main thread.
 */
internal class LiveDarkPages {
    private var current = DarkPages()
    private var apply: ((DarkPages) -> Unit)? = null

    fun update(change: (DarkPages) -> DarkPages) {
        val next = change(current)
        if (next == current) return
        current = next
        apply?.invoke(next)
    }

    fun attach(apply: (DarkPages) -> Unit) {
        this.apply = apply
        apply(current)
    }
}
