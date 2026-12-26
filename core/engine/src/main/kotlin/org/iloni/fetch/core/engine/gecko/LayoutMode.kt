package org.iloni.fetch.core.engine.gecko

/**
 * Which layout the engine is set to, desktop or mobile, against the one the tab's next page is to have. The engine
 * uses its settings on the page it is showing as well: at the next resize for the width, at once for the user agent
 * its scripts and requests have. So a new choice, as by a fold, is held back until the tab sets off for another page,
 * and taken back if none comes of that (ADR 0003).
 *
 * Both settings go through [apply] together, so a page's layout and its user agent are always of the same kind.
 */
internal class LayoutMode(
    desktopMode: Boolean,
    private val load: PageLoad,
    private val apply: (desktop: Boolean) -> Unit,
) {
    /** For the next page. */
    var wanted = desktopMode
        private set

    /** What the engine is set to now. */
    var applied = desktopMode
        private set

    /** Where Fetch has sent the tab, until that load starts. A page's own loads have started when the engine asks. */
    private var headedFor: String? = null

    private val isOnItsWay: Boolean get() = headedFor != null || load.isUnderWay

    val isHeldBack: Boolean get() = wanted != applied

    /** The next page is to be a [desktop] one. Returns whether that is so at once, as there is no page to keep. */
    fun want(
        desktop: Boolean,
        hasPage: Boolean,
    ): Boolean {
        wanted = desktop
        if (hasPage || isOnItsWay) return false
        set(desktop)
        return true
    }

    /** The tab is about to request a page in this mode; at [url], if Fetch itself sends it there. */
    fun setOff(
        desktop: Boolean,
        url: String? = null,
    ) {
        wanted = desktop
        if (url != null) headedFor = url
        set(desktop)
        load.modeChosen(desktop)
    }

    /** A load has started, in the mode returned. */
    fun started(): Boolean {
        headedFor = null
        return applied
    }

    /** The address changed to [url]: without a load, if that was all Fetch sent the tab there for. */
    fun moved(
        url: String,
        hasPage: Boolean,
    ) {
        if (headedFor?.substringBefore('#') == url.substringBefore('#')) headedFor = null
        settle(hasPage)
    }

    /** What Fetch sent the tab to is not going to load, unless it already does. */
    fun forgotten(hasPage: Boolean) {
        headedFor = null
        settle(hasPage)
    }

    /** With nothing on its way any more, the page on screen has its own mode again. */
    fun settle(hasPage: Boolean) {
        if (hasPage && !isOnItsWay) set(load.pageMode)
    }

    private fun set(desktop: Boolean) {
        if (applied == desktop) return
        applied = desktop
        apply(desktop)
    }
}
