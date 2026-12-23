package org.iloni.fetch.e2e

import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.BySelector
import org.iloni.fetch.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/** Several tabs, each with a session of its own, and private ones kept apart from regular ones. */
@RunWith(AndroidJUnit4::class)
class TabsTest {
    private val site = FixtureSite()
    private val fetch = FetchDriver()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(site).around(fetch)

    @Test
    fun tabsKeepTheirPagesWhileAnotherIsShown() {
        val first = site.page("/first", "First", "First page", style = "body { background: #1E8C50 }")
        val second = site.page("/second", "Second", "Second page", style = "body { background: #2850C8 }")
        fetch.open(first)
        fetch.open(second)

        fetch.tap(tabCount(2))
        fetch.tap(fetch.labelled("First"))
        fetch.awaitPage(first)
        fetch.awaitPageShows(Color.rgb(0x1E, 0x8C, 0x50))

        fetch.tap(tabCount(2))
        fetch.tap(fetch.labelled("Second"))
        fetch.awaitPage(second)
        fetch.awaitPageShows(Color.rgb(0x28, 0x50, 0xC8))

        assertEquals("the first page never loaded again", 1, site.requestsFor("/first").size)
        assertEquals("the second page never loaded again", 1, site.requestsFor("/second").size)
    }

    @Test
    fun privateTabsAndRegularTabsDoNotShareCookies() {
        site.serve("/regular") { cookiePage("Regular", "regular=1") }
        site.serve("/private") { cookiePage("Private", "private=1") }
        site.serve("/check") { cookiePage("Check") }

        fetch.open(site.url("/regular"))
        fetch.open(site.url("/check"))
        assertEquals("regular tabs share theirs", "regular=1", cookiesSentTo("/check"))

        openPrivateTab()
        goTo(site.url("/check"))
        assertNull("a private tab has none of theirs", cookiesSentTo("/check"))
        goTo(site.url("/private"))
        goTo(site.url("/check"))
        assertEquals("a private tab has its own", "private=1", cookiesSentTo("/check"))
        assertTrue(fetch.page.isPrivate)

        val visits = site.requestsFor("/check").size
        fetch.open(site.url("/check"))
        // The last visit is this tab's, not the private one's to the same address.
        fetch.await("the regular tab asks for the page") { site.requestsFor("/check").size > visits }
        assertEquals("a regular tab has none of a private one's", "regular=1", cookiesSentTo("/check"))
    }

    private fun openPrivateTab() {
        fetch.tap(fetch.described(R.string.bar_menu))
        fetch.tap(fetch.labelled(R.string.menu_new_private_tab))
        fetch.awaitShown(fetch.labelled(R.string.new_tab_private_title))
    }

    /** Types [url] into the address bar of the tab showing. */
    private fun goTo(url: String) {
        val visits = site.requests.size
        fetch.tap(addressPill())
        fetch.type(fetch.described(R.string.address_field), url)
        fetch.tap(fetch.described(R.string.address_go))
        fetch.await("$url is asked for") { site.requests.size > visits }
        fetch.awaitPage(url)
    }

    private fun addressPill(): BySelector =
        if (fetch.page.isBlank) fetch.labelled(R.string.address_placeholder) else fetch.labelled("localhost")

    private fun tabCount(count: Int): BySelector = fetch.described(fetch.plural(R.plurals.bar_tab_count, count))

    /** The cookies of the last visit to [path], or null if it had none. */
    private fun cookiesSentTo(path: String): String? = site.requestsFor(path).last().headers["cookie"]

    private fun cookiePage(
        title: String,
        cookie: String? = null,
    ) = FixtureSite.Response(
        headers = cookie?.let { mapOf("Set-Cookie" to "$it; Path=/") }.orEmpty(),
        body = "<!doctype html><title>$title</title><body style=\"background: #1E8C50\">$title".toByteArray(),
    )
}
