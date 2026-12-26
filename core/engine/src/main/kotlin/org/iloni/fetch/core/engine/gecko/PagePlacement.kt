package org.iloni.fetch.core.engine.gecko

import org.iloni.fetch.core.engine.EngineScroll

/**
 * Tells a page that moves by itself from one the user scrolls, as the engine reports both alike.
 *
 * Until the user first does something to a page, it is not them who moves it: Gecko puts it where it was left (a reopened tab,
 * Back, a reload), or it goes somewhere itself, at any time after it has loaded, as a chat does to its newest entry. After that
 * there is no telling, and every move counts as theirs.
 */
internal class PagePlacement {
    private var isUntouched = true

    /** Another page is there, or on its way. */
    fun onNewPage() {
        isUntouched = true
    }

    /** The user did something that can scroll the page, by whatever means. */
    fun onUserInput() {
        isUntouched = false
    }

    /** What becomes of [scroll] now that the page is at [scrollY]. */
    fun moved(
        scroll: EngineScroll,
        scrollY: Int,
    ): EngineScroll =
        when {
            !isUntouched -> scroll.scrolledTo(scrollY)

            // Said again of a page that is there already: nothing was put anywhere.
            scrollY == scroll.scrollY -> scroll

            else -> scroll.placedAt(scrollY)
        }
}
