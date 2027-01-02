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

    /** Four pages in the tab showing, the second of which is never touched. */
    private fun visitFour() {
        fetch.goTo(site, page("First"))
        fetch.tapPage(0.5f, 0.35f)
        fetch.goTo(site, page("Second"))
        fetch.goTo(site, page("Third"))
        fetch.tapPage(0.5f, 0.35f)
        fetch.goTo(site, page("Fourth"))
    }

    private fun goThroughThem() {
        fetch.hold(back, row("Third"))
        assertTrue("the first page is always there", fetch.shows(row("First")))
        assertFalse("Back passes over the second", fetch.shows(row("Second")))
        fetch.tap(row("First"))
        fetch.awaitPage(site.url("/first"))
        fetch.await("there is nothing before it") { !fetch.page.canGoBack }

        // Right away: the engine tells of its history only seconds later by itself.
        fetch.hold(forward, row("Third"))
        assertFalse("so does Forward", fetch.shows(row("Second")))
        fetch.tap(row("Fourth"))
        fetch.awaitPage(site.url("/fourth"))
        fetch.await("there is nothing after it") { !fetch.page.canGoForward && fetch.page.canGoBack }
    }

    @Test
    fun aHeldButtonGoesStraightToAPage() {
        fetch.open(page("Start"))
        visitFour()
        // Nobody touched it either, but Back never passes over the first.
        fetch.hold(back, row("Start"))
        fetch.tap(row("Start"))
        fetch.awaitPage(site.url("/start"))
        fetch.hold(forward, row("Fourth"))
        fetch.tap(row("Third"))
        fetch.awaitPage(site.url("/third"))
    }

    @Test
    fun aPrivateTabHasItsOwn() {
        fetch.openPrivateTab()
        visitFour()
        goThroughThem()
    }

    @Test
    fun aTabThatWasSuspendedStillHasIt() {
        fetch.open(page("First"))
        fetch.tapPage(0.5f, 0.35f)
        fetch.goTo(site, page("Second"))
        fetch.goTo(site, page("Third"))
        fetch.tapPage(0.5f, 0.35f)
        fetch.goTo(site, page("Fourth"))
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
