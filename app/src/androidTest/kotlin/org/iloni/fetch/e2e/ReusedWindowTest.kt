package org.iloni.fetch.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * A page that uses the window it opened again, as sites do when "Sign in" is tapped a second time. What GeckoView
 * reports of it, and who asked, is only seen on the real engine (ADR 0001). `localhost` and `127.0.0.1` are the same
 * server and two sites.
 */
@RunWith(AndroidJUnit4::class)
class ReusedWindowTest {
    private val site = FixtureSite()
    private val fetch = FetchDriver()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(site).around(fetch)

    private val browser get() = fetch.container.browser
    private val tabs get() = browser.tabs.value.tabs

    private val first get() = there(site.page("/first", "First window", "First"))
    private val second get() = there(site.page("/second", "Second window", "Second"))

    @Test
    fun aSecondTapBringsTheWindowUp() {
        val ways =
            listOf(
                "window.open('$second', 'sign-in')" to second,
                "window.open('$first', 'sign-in')" to first,
                "window.open('$second', 'sign-in', 'width=500').focus()" to second,
                "setTimeout(() => window.open('$second', 'sign-in'), 1000)" to second,
            )
        for ((again, shown) in ways) {
            val page = openWindow(again)
            val open = tabs.map { it.id }
            returnTo(page)
            fetch.tapPage(0.5f, 0.3f)
            fetch.awaitPage(shown)
            assertEquals("the same window: $again", open, tabs.map { it.id })
            fetch.closeOtherTabs()
        }
    }

    /** Nothing else tells Fetch who asked, which only within one site makes no difference. */
    @Test
    fun aPageMayJustAskForItsOwnSitesWindow() {
        val own = site.page("/own", "Own window", "Own")
        val page = openWindow("w.focus()", first = own)
        returnTo(page)
        fetch.tapPage(0.5f, 0.3f)
        fetch.awaitPage(own)
    }

    /** As the sign-in buttons that other sites put in a page. */
    @Test
    fun aButtonInAFrameDoesTheSame() {
        val button = there(page("window.open('$second', 'sign-in')", path = "/button"))
        val page =
            site.page("/", "The page", "<iframe class='all' src='$button'></iframe>", ALL)
        fetch.open(page)
        fetch.tapPage(0.5f, 0.3f)
        fetch.awaitPage(first)
        returnTo(page)
        fetch.tapPage(0.5f, 0.3f)
        fetch.awaitPage(second)
    }

    @Test
    fun privateTabsDoTheSame() {
        fetch.open(site.page("/regular", "Regular", "Regular"))
        fetch.openPrivateTab()
        val page = page("window.open('$second', 'sign-in')")
        fetch.goTo(site, page)
        fetch.tapPage(0.5f, 0.3f)
        fetch.awaitPage(first)
        returnTo(page)
        fetch.tapPage(0.5f, 0.3f)
        fetch.awaitPage(second)
        assertTrue(fetch.page.isPrivate)
    }

    @Test
    fun aPageThatAsksWithoutATapStaysInFront() {
        val page = openWindow("", always = "setInterval(() => { if (w) { w.focus(); fetch('/asked') } }, 500)")
        returnTo(page)
        assertStays(page, asks = "/asked")
    }

    /**
     * The tap was real, but by the time the page asks the user is elsewhere: at another window of the page, as the engine
     * may put a page to sleep that has nothing on screen.
     */
    @Test
    fun aPageBehindAnotherTabBringsNothingUp() {
        val other = there(site.page("/other", "Other window", "Other"))
        val use = "try { window.open('$second', 'sign-in'); w.focus() } finally { fetch('/used') }"
        val page =
            openWindow(
                "if (!window.other) { window.other = window.open('$other', 'other') } " +
                    "else { fetch('/tapped'); setTimeout(() => { $use }, 4000) }",
            )
        returnTo(page)
        fetch.tapPage(0.5f, 0.3f)
        fetch.awaitPage(other)
        returnTo(page)
        fetch.tapPage(0.5f, 0.3f)
        fetch.await("the page has the tap") { site.requestsFor("/tapped").isNotEmpty() }
        returnTo(other)
        fetch.await("the page has used its window again") { site.requestsFor("/used").isNotEmpty() }
        fetch.staysTrue("the user stays where they went", 2_000) { fetch.page.url == other }
    }

    /** The engine reports it, once the user has tapped the page, as if that had asked. */
    @Test
    fun aWindowThatAsksForItselfStaysBehind() {
        site.page(
            "/first",
            "First window",
            "First<script>setInterval(() => { window.focus(); fetch('/asked') }, 500)</script>",
        )
        val page = openWindow("fetch('/tapped')", first = there(site.url("/first")))
        returnTo(page)
        fetch.tapPage(0.5f, 0.3f)
        fetch.await("the page has the tap") { site.requestsFor("/tapped").isNotEmpty() }
        assertStays(page, asks = "/asked")
    }

    /** Opens a page, whose window opens at the first tap and is used [again] at later ones, and taps it. */
    private fun openWindow(
        again: String,
        always: String = "",
        first: String = this.first,
    ): String {
        val page = page(again, always, first)
        fetch.open(page)
        fetch.tapPage(0.5f, 0.3f)
        fetch.awaitPage(first)
        return page
    }

    private fun page(
        again: String,
        always: String = "",
        first: String = this.first,
        path: String = "/",
    ): String =
        site.page(
            path,
            "The page",
            "<button class='all' id='button'>Sign in</button><script>let w; $always;" +
                "document.getElementById('button').onclick = () => {" +
                "if (w) { $again } else { w = window.open('$first', 'sign-in') } }</script>",
            ALL,
        )

    /** Goes to the tab at [url] through the switcher, whatever the window is called there. */
    private fun returnTo(url: String) {
        val title = tabs.single { it.url == url }.title
        val count = if (browser.tabs.value.isPrivate) R.plurals.bar_private_tab_count else R.plurals.bar_tab_count
        fetch.tap(fetch.described(fetch.plural(count, tabs.size)))
        fetch.tap(fetch.labelled(title))
        fetch.awaitPage(url)
    }

    private fun assertStays(
        page: String,
        asks: String,
    ) {
        val asked = site.requestsFor(asks).size
        fetch.staysTrue("the page stays in front", 3_000) { fetch.page.url == page }
        assertTrue("it was asked for meanwhile", site.requestsFor(asks).size > asked)
    }

    private fun there(url: String) = url.replace("localhost", "127.0.0.1")

    private companion object {
        const val ALL = ".all { position: fixed; inset: 0; width: 100%; height: 60%; border: 0; background: #DDD }"
    }
}
