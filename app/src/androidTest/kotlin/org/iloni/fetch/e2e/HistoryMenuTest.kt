package org.iloni.fetch.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.BySelector
import org.iloni.fetch.R
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch

/** Holding Back or Forward: the pages are the engine's own, and so is which of them the user never touched. */
@RunWith(AndroidJUnit4::class)
class HistoryMenuTest {
    private val site = FixtureSite()
    private val fetch = FetchDriver()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(site).around(fetch)

    private val back get() = fetch.described(R.string.bar_back)
    private val forward get() = fetch.described(R.string.bar_forward)

    private fun page(name: String) = site.page("/${name.lowercase()}", name, "<p>Page</p>")

    private fun row(name: String): BySelector = fetch.labelled(name)

    /**
     * Four pages in the tab showing. The second goes on to the third by itself, so that Back passes over it: an address
     * typed on a page counts as having used that page.
     */
    private fun visitFour() {
        val third = page("Third")
        val goesOn = CountDownLatch(1)
        site.serve("/go") {
            goesOn.await()
            FixtureSite.Response()
        }
        val second =
            site.page("/second", "Second", "<p>Page</p><script>fetch('/go').then(() => location = '/third')</script>")
        fetch.goTo(site, page("First"))
        fetch.goTo(site, second)
        goesOn.countDown()
        fetch.awaitPage(third)
        fetch.goTo(site, page("Fourth"))
    }

    private fun goThroughThem() {
        fetch.hold(back, row("Third"))
        assertTrue(fetch.shows(row("First")))
        assertFalse("Back passes over the second", fetch.shows(row("Second")))
        fetch.tap(row("First"))
        fetch.awaitPage(site.url("/first"))

        // Right away: the engine tells of its history only seconds later by itself.
        fetch.hold(forward, row("Third"))
        assertFalse("so does Forward", fetch.shows(row("Second")))
        fetch.tap(row("Fourth"))
        fetch.awaitPage(site.url("/fourth"))
        fetch.await("there is nothing after it") { !fetch.page.canGoForward && fetch.page.canGoBack }
    }

    @Test
    fun aHeldButtonGoesStraightToThePagesThatBackStopsAt() {
        fetch.open(page("Start"))
        visitFour()
        fetch.goBack()
        fetch.awaitPage(site.url("/third"))
        fetch.goBack()
        fetch.awaitPage(site.url("/first"))

        fetch.hold(forward, row("Fourth"))
        assertTrue(fetch.shows(row("Third")))
        assertFalse("Back passed over it", fetch.shows(row("Second")))
        fetch.tap(row("Fourth"))
        fetch.awaitPage(site.url("/fourth"))

        fetch.hold(back, row("Start"))
        assertTrue(fetch.shows(row("Third")) && fetch.shows(row("First")))
        assertFalse("Back passed over it", fetch.shows(row("Second")))
        fetch.tap(row("Start"))
        fetch.awaitPage(site.url("/start"))
    }

    @Test
    fun aPrivateTabHasItsOwn() {
        fetch.open(page("Regular"))
        fetch.openPrivateTab()
        visitFour()
        goThroughThem()
    }

    @Test
    fun aTabThatWasSuspendedStillHasIt() {
        fetch.open(page("Start"))
        visitFour()
        val session = fetch.session
        fetch.open(page("Other"))
        fetch.leave()
        fetch.askForMemory()
        fetch.comeBack()
        fetch.tap(fetch.described(R.string.bar_menu))
        fetch.tap(fetch.described(R.string.menu_close_tab))
        fetch.await("the tab is rebuilt") { fetch.page.canGoBack && fetch.session !== session }
        fetch.await("the menu is gone") { !fetch.shows(fetch.described(R.string.menu_close_tab)) }
        goThroughThem()
    }
}
