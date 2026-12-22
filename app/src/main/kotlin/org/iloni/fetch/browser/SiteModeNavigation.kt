package org.iloni.fetch.browser

import org.iloni.fetch.core.data.sites.siteOrigin
import org.iloni.fetch.core.engine.EngineNavigation

/**
 * Chooses desktop or mobile for each page one tab is about to request (ADR 0003): the site's own
 * choice, else the tier's.
 *
 * Sites that send mobile and desktop visitors to different hosts (`m.` and `www.`) need care, as
 * only one of the two may have a choice: following each host's would send the tab back and forth
 * without end. So once the user has set off for an address, being sent on from it, by the server
 * or the page:
 * - keeps the layout on another host of the same site, unless that host has a choice of its own;
 * - changes the layout within a site at most once.
 *
 * Being sent to another site and back, as a checkout does, gives each its own layout, but only so
 * many times: two sites could bounce a tab just as well.
 */
internal class SiteModeNavigation {
    private var last: String? = null
    private var desktop = false
    private var changedWithinSite = false
    private var changesBetweenSites = 0

    /** [choice] is the site's own, and [tier] what one without a choice gets. */
    fun decide(
        navigation: EngineNavigation,
        choice: Boolean?,
        tier: Boolean,
    ): Boolean {
        val from = last
        last = navigation.url
        if (from == null || navigation.isUserStarted) {
            startOver()
            desktop = choice ?: tier
            return desktop
        }
        val staysOnSite = sameSite(from, navigation.url)
        val wanted = choice ?: if (staysOnSite) desktop else tier
        if (wanted == desktop) return desktop
        if (staysOnSite) {
            if (changedWithinSite) return desktop
            changedWithinSite = true
        } else {
            if (changesBetweenSites == MAX_CHANGES_BETWEEN_SITES) return desktop
            changesBetweenSites++
        }
        desktop = wanted
        return desktop
    }

    /** The user chose [desktop] for the page at [url], and for wherever loading it leads. */
    fun hold(
        url: String,
        desktop: Boolean,
    ): Boolean {
        last = url
        startOver()
        this.desktop = desktop
        return desktop
    }

    /**
     * The mode decided for the page at [origin], if it is the last one decided for. It stays the
     * tab's while that page shows: its scripts may read the user agent and send the tab on by it.
     */
    fun modeFor(origin: String?): Boolean? = desktop.takeIf { origin != null && last?.let(::siteOrigin) == origin }

    /** The user acted, or a choice or the tier changed: the next page is decided afresh. */
    fun reset() {
        last = null
    }

    private fun startOver() {
        changedWithinSite = false
        changesBetweenSites = 0
    }
}

/** Enough for a checkout and its bank, there and back. */
private const val MAX_CHANGES_BETWEEN_SITES = 4

/**
 * Whether two addresses share their last two labels (`en.m.example.org` and `example.org`). Without
 * the Public Suffix List this also takes two sites under `co.uk` for one, which only leaves a page
 * that was redirected between them in the layout it set off in.
 */
private fun sameSite(
    first: String,
    second: String,
): Boolean = siteLabels(first).let { it != null && it == siteLabels(second) }

private fun siteLabels(url: String): List<String>? = siteOrigin(url)?.substringAfter("://")?.split('.')?.takeLast(2)
