package org.iloni.fetch.e2e

import android.graphics.Bitmap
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
import java.util.concurrent.CountDownLatch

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

        fetch.openPrivateTab()
        fetch.goTo(site, site.url("/check"))
        assertNull("a private tab has none of theirs", cookiesSentTo("/check"))
        fetch.goTo(site, site.url("/private"))
        fetch.goTo(site, site.url("/check"))
        assertEquals("a private tab has its own", "private=1", cookiesSentTo("/check"))
        assertTrue(fetch.page.isPrivate)

        val visits = site.requestsFor("/check").size
        fetch.open(site.url("/check"))
        // The last visit is this tab's, not the private one's to the same address.
        fetch.await("the regular tab asks for the page") { site.requestsFor("/check").size > visits }
        assertEquals("a regular tab has none of a private one's", "regular=1", cookiesSentTo("/check"))
    }

    /** The engine's own Back passes over a page nobody touched, as the second one here. */
    @Test
    fun homeKeepsThePageAStepBackAlsoInATabThatWasSuspended() {
        val second = site.page("/second", "Second", "Second page", style = "body { background: #1E8C50 }")
        fetch.open(site.page("/first", "First", "First page"))
        fetch.goTo(site, second)

        goHome()
        fetch.goBack()
        fetch.awaitPage(second)
        fetch.awaitPageShows(GREEN)
        // Only then has the engine told that it drew the page again, which its picture waits for.
        fetch.await("the page counts as drawn") { fetch.page.hasPainted }

        goHome()
        val session = fetch.session
        fetch.open(site.page("/other", "Other", "Other page"))
        fetch.leave()
        fetch.askForMemory()
        fetch.comeBack()
        fetch.tap(fetch.described(R.string.bar_menu))
        fetch.tap(fetch.described(R.string.menu_close_tab))
        fetch.await("the tab is back on its new tab page") {
            fetch.page.isBlank && fetch.page.canGoBack && fetch.session !== session
        }
        // A Back that begins on the menu and ends on the page does nothing, on purpose (BackStepHandler).
        fetch.await("the menu is gone") { !fetch.shows(fetch.described(R.string.menu_close_tab)) }
        fetch.goBack()
        fetch.awaitPage(second)
        fetch.awaitPageShows(GREEN)
    }

    /** Nothing was in the tab before it, so the engine has a blank page there already. */
    @Test
    fun homeGivesUpAPageThatDoesNotCome() {
        val never = CountDownLatch(1)
        site.serve("/hang") {
            never.await()
            FixtureSite.Response()
        }
        val first = site.page("/first", "First", "First page", style = "body { background: #1E8C50 }")
        fetch.open(first)
        fetch.openPrivateTab()
        fetch.type(fetch.described(R.string.address_field), site.url("/hang"))
        fetch.tap(fetch.described(R.string.address_go))
        fetch.await("it is asked for") { site.requestsFor("/hang").isNotEmpty() }

        tapHome()
        fetch.awaitShown(fetch.labelled(R.string.new_tab_private_title))
        fetch.staysTrue("nothing of that page is left", durationMs = 1_000) {
            fetch.page.isBlank && !fetch.page.isLoading && !fetch.page.canGoBack
        }
        fetch.goTo(site, first)
        fetch.awaitPageShows(GREEN)
    }

    private fun tapHome() {
        fetch.tap(fetch.described(R.string.bar_menu))
        fetch.tap(fetch.described(R.string.action_home))
    }

    private fun goHome() {
        tapHome()
        fetch.await("the new tab page is there, with a step back") { fetch.page.isBlank && fetch.page.canGoBack }
    }

    /** The engine keeps a blank page of its own under Fetch's, which is white. */
    @Test
    fun aFingerTakesTheNewTabPageIntoTheSwitcherAsItLooks() {
        fetch.open(site.page("/first", "First", "First page"))
        fetch.openPrivateTab()
        // A new tab waits for an address. The page itself is what ends that.
        fetch.tapPage(0.5f, 0.2f)
        fetch.awaitShown(fetch.described(R.string.bar_menu))

        val before = middle()
        assertTrue("the page is no white one", before.none(::isWhite))
        fetch.dragUpFrom(fetch.labelled(R.string.address_placeholder), by = 0.15f) {
            fetch.await("the page is on its way") { middle() != before }
            fetch.staysTrue("the page looks as it did", durationMs = 1_000) { middle().none(::isWhite) }
        }
        fetch.awaitShown(fetch.described(R.string.tabs_done))
    }

    /** No card shows its whole picture there. */
    @Test
    fun onItsSideTooAFingerTakesThePageIntoTheSwitcherAndItComesBackLive() {
        fetch.open(site.page("/first", "First", "First page", style = "html { background: #1E8C50; height: 100% }"))
        fetch.awaitPageShows(GREEN)
        fetch.resizeDisplay(width = 2400, height = 1080, density = 420)
        // All of it: the page is nearly as wide for a moment while the display still turns.
        val whole = fetch.px(2_400)
        fetch.await("the page fills the screen on its side") { widthOf(GREEN) == whole }

        fetch.dragUpFrom(fetch.labelled("localhost"), by = 0.1f) {
            fetch.await("the page follows the finger") { widthOf(GREEN) in whole / 4..whole * 95 / 100 }
        }
        fetch.awaitPageShows(GREEN)
        fetch.await("let go early, it is back in place") { widthOf(GREEN) == whole }

        fetch.dragUpFrom(fetch.labelled("localhost"), by = 0.4f) {
            fetch.await("the page follows the finger further") { widthOf(GREEN) in whole / 4..whole * 80 / 100 }
        }
        fetch.awaitShown(fetch.described(R.string.tabs_done))
        fetch.goBack()
        fetch.await("the page is back in place") { widthOf(GREEN) == whole }
        assertEquals("it never loaded again", 1, site.requestsFor("/first").size)
    }

    /** How much of the display's width shows [color], in any row of a few. */
    private fun widthOf(color: Int): Int {
        val screen = fetch.screenshot().copy(Bitmap.Config.ARGB_8888, false)
        val row = IntArray(screen.width)
        return (screen.height / 5 until screen.height * 4 / 5 step 40).maxOf { y ->
            screen.getPixels(row, 0, screen.width, 0, y, screen.width, 1)
            row.count { it == color }
        }
    }

    /** What the display shows down the middle of the page. */
    private fun middle(): List<Int> {
        val screen = fetch.screenshot().copy(Bitmap.Config.ARGB_8888, false)
        return (screen.height / 5 until screen.height / 2 step 8).map { screen.getPixel(screen.width / 2, it) }
    }

    private fun isWhite(color: Int) = minOf(Color.red(color), Color.green(color), Color.blue(color)) > 0xF8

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

    private companion object {
        const val GREEN = 0xFF1E8C50.toInt()
    }
}
