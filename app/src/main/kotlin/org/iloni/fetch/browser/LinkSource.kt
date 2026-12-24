package org.iloni.fetch.browser

import org.iloni.fetch.core.data.sites.siteOrigin

/**
 * Where a page's link was when the user chose to open it: in the tab [tabId], in the page at [pageUrl], or null
 * for a page that cannot be named. A tab may load its link only once it is shown, by when that page may be gone.
 *
 * The site a link leads to is told of the page and gives it the cookies due to it, so a link must never pass for
 * one of whatever page its tab shows by then.
 */
data class LinkSource(
    val tabId: String?,
    val pageUrl: String?,
) {
    /**
     * Whether the link to [url] may still be followed as one of the page its tab is [showing]: the same page, or
     * another of the same site if the link stays there too, which learns nothing from it that it does not know.
     */
    fun isStillAt(
        showing: String,
        url: String,
    ): Boolean {
        if (pageUrl == null) return false
        if (showing.substringBefore('#') == pageUrl.substringBefore('#')) return true
        val origin = siteOrigin(pageUrl) ?: return false
        return siteOrigin(showing) == origin && siteOrigin(url) == origin
    }

    companion object {
        /** An address that was not the user's own, or may not have been, with nothing left to say whose. */
        val Unknown = LinkSource(tabId = null, pageUrl = null)
    }
}
