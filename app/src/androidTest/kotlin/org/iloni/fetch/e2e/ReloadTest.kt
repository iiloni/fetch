package org.iloni.fetch.e2e

import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.iloni.fetch.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch

/**
 * A page that never answered is reloaded past the cache, which has the engine open a new connection: the one it
 * waits on may be dead. This site closes each connection itself, so what tells is what the engine asks for.
 */
@RunWith(AndroidJUnit4::class)
class ReloadTest {
    private val site = FixtureSite()
    private val fetch = FetchDriver()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(site).around(fetch)

    private val never = CountDownLatch(1)

    @Test
    fun aPageThatAnsweredReloadsAsUsual() {
        val url = answer()
        fetch.open(url)
        reload()
        fetch.await("it is asked for again") { site.requestsFor(PAGE).size == 2 }
        assertFalse(asksPastTheCache())
        fetch.awaitPage(url)

        hang()
        reload()
        fetch.await("and again") { site.requestsFor(PAGE).size == 3 }
        assertFalse("nothing was wrong until now", asksPastTheCache())
        answer()
        reload()
        fetch.await("and once more") { site.requestsFor(PAGE).size == 4 }
        assertTrue("the one before had no answer", asksPastTheCache())
        fetch.awaitPage(url)
    }

    @Test
    fun aFirstPageThatWasStoppedLoads() {
        fetch.open(site.page(FIRST, "First", "First"))
        hang()
        val url = site.url(PAGE)
        val before = fetch.session
        onMain { fetch.container.browser.openFromApp(url) }
        fetch.await("a new tab asks for it") { fetch.session !== before && site.requestsFor(PAGE).isNotEmpty() }
        fetch.tap(fetch.described(R.string.bar_menu))
        fetch.tap(fetch.described(R.string.menu_stop))
        fetch.await("it is stopped") { !fetch.page.isLoading }

        answer()
        fetch.tap(fetch.described(R.string.bar_menu))
        fetch.tap(fetch.described(R.string.menu_reload))
        assertLoaded(url)
        assertTrue(asksPastTheCache())
    }

    /** Rebuilt from its state, as after a restart, it has a history to keep. */
    @Test
    fun aRestoredPageThatHangsLoadsWithItsHistory() {
        fetch.open(site.page("/other", "Other", "Other"))
        fetch.open(site.page(FIRST, "First", "First"))
        val url = answer()
        fetch.goTo(site, url)
        onMain { fetch.container.browser.run { closeTab(checkNotNull(tabs.value.activeTabId)) } }
        fetch.await("the other tab is showing") { fetch.page.title == "Other" }
        fetch.leave()
        fetch.await("only its state is kept") { fetch.container.browser.reopenOffer.value == null }
        fetch.comeBack()
        hang()
        fetch.tap(fetch.described(R.string.bar_menu))
        fetch.tap(fetch.describedFrom(R.string.menu_reopen_tab))
        fetch.await("it is asked for") { site.requestsFor(PAGE).size == 2 }

        answer()
        reload()
        assertLoaded(url)
        assertTrue(asksPastTheCache())
        fetch.goBack()
        fetch.await("its history is there") { fetch.page.title == "First" }
    }

    /** Opened at its address, and empty and then sent there, when all there is to reload is the empty document. */
    @Test
    fun aWindowThatHangsLoads() {
        val ways =
            listOf(
                "window.open('$PAGE')",
                "const w = window.open(''); setTimeout(() => w.location = '$PAGE', 500)",
                "const w = window.open('about:blank'); setTimeout(() => w.location = '$PAGE', 500)",
            )
        for (way in ways) {
            hang()
            val opener =
                site.page(
                    "/opener",
                    "Opener",
                    "Opener<script>addEventListener('click', () => { $way }, { once: true })</script>",
                    style = "body { background: #2850C8; height: 100vh }",
                )
            fetch.open(opener)
            val session = fetch.session
            val tries = site.requestsFor(PAGE).size
            fetch.tapPage(0.5f, 0.3f)
            fetch.await("asked for by $way") { site.requestsFor(PAGE).size > tries && fetch.session !== session }
            reload()
            fetch.await("asked for again after $way") { site.requestsFor(PAGE).size > tries + 1 }
            val url = answer()
            reload()
            fetch.await("it loads after $way") { fetch.page.url == url && fetch.page.title == "Page" }
        }
    }

    @Test
    fun aWindowSentElsewhereByTheUserReloadsThat() {
        hang()
        site.serve(FIRST) {
            never.await()
            FixtureSite.Response()
        }
        val way = "const w = window.open(''); setTimeout(() => w.location = '$PAGE', 500)"
        fetch.open(
            site.page(
                "/opener",
                "Opener",
                "Opener<script>addEventListener('click', () => { $way }, { once: true })</script>",
                style = "body { background: #2850C8; height: 100vh }",
            ),
        )
        val opener = fetch.session
        fetch.tapPage(0.5f, 0.3f)
        fetch.await("the window is on its way") { site.requestsFor(PAGE).size == 1 && fetch.session !== opener }
        onMain { fetch.container.browser.submit(site.url(FIRST), "https://localhost/?q=%s") }
        fetch.await("the user's address is asked for") { site.requestsFor(FIRST).size == 1 }

        val url = site.page(FIRST, "First", "First")
        reload()
        fetch.await("it loads") { fetch.page.url == url && fetch.page.title == "First" }
        assertEquals("the page's own is not", 1, site.requestsFor(PAGE).size)
    }

    /** As a hard refresh does, of the last request for the page. */
    private fun asksPastTheCache() = site.requestsFor(PAGE).last().headers["cache-control"] == "no-cache"

    private fun hang() =
        site.serve(PAGE) {
            never.await()
            FixtureSite.Response()
        }

    private fun answer() = site.page(PAGE, "Page", "Page", style = "body { background: #1E8C50; height: 100vh }")

    private fun reload() = onMain { fetch.container.browser.reload() }

    private fun onMain(action: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(action)

    private fun assertLoaded(url: String) {
        fetch.awaitPage(url)
        fetch.awaitPageShows(GREEN)
        assertEquals("Page", fetch.page.title)
    }

    private companion object {
        const val FIRST = "/first"
        const val PAGE = "/page"
        val GREEN = Color.rgb(0x1E, 0x8C, 0x50)
    }
}
