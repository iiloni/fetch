package org.iloni.fetch.e2e

import android.graphics.Color
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.R
import org.iloni.fetch.core.data.settings.LinkPreviewMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/** A preview put aside in the pill over the bar, whose page only the engine can keep as it was. */
@RunWith(AndroidJUnit4::class)
class ParkedPreviewTest {
    private val site = FixtureSite()
    private val fetch = FetchDriver()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(site).around(fetch)

    private val browser get() = fetch.container.browser
    private val pill get() = fetch.described(R.string.peek_parked, "localhost")
    private val close get() = fetch.described(R.string.peek_close)

    private fun preview(
        body: String,
        style: String = "",
    ) {
        site.page("/next", "Next", body, style = "body { margin: 0; background: #1E8C50 } $style")
        fetch.open(site.page("/", "First", LINK, style = "body { background: #C03A2B }"))
        fetch.previewLinks(site, LinkPreviewMode.AllLinks)
        fetch.tapPage(0.5f, 0.3f)
        fetch.awaitPageShows(GREEN)
    }

    private fun awaitParked() =
        fetch.await("the preview is parked") {
            browser.parkedPeek.value != null && fetch.shows(pill) && !fetch.shows(close)
        }

    @Test
    fun itComesBackLiveScrolledAndFilledIn() {
        preview(
            body =
                "<input aria-label='Word'><button onclick=\"fetch('/state?' + document.querySelector('input').value " +
                    "+ '&' + Math.round(scrollY))\"></button>",
            style =
                "body { height: 9000px } input, button { position: fixed; left: 0; width: 100%; border: 0; " +
                    "outline: 0; background: transparent; appearance: none } " +
                    "input { top: 0; height: 40% } button { top: 50%; height: 40% }",
        )
        val first = fetch.session
        val session = checkNotNull(browser.peek.value).session
        fetch.tapPage(0.5f, 0.3f)
        fetch.awaitKeyboard()
        fetch.shell("input text kept")
        fetch.goBack()
        fetch.dragPage(from = 0.7f, to = 0.5f)
        val at = state("first").also { assertTrue("scrolled and filled in: $it", it.startsWith("kept&")) }
        assertTrue(at.substringAfter('&').toInt() > 0)

        fetch.tap(fetch.described(R.string.peek_park))
        awaitParked()
        fetch.awaitPageShows(RED)
        assertSame("the page under it is as it was", first, fetch.session)

        fetch.tap(pill)
        fetch.awaitPageShows(GREEN)
        assertSame(session, browser.peek.value?.session)
        assertEquals(at, state("again"))
        assertEquals("nothing loads again", 1, site.requestsFor("/next").size)
    }

    /** What the page itself says it holds, once it is at rest. */
    private fun state(which: String): String {
        var last = ""
        fetch.await("the page answers and is at rest, $which") {
            val before = site.requests.count { it.path.startsWith("/state") }
            fetch.tapPage(0.5f, 0.6f)
            fetch.await("the page answers") { site.requests.count { it.path.startsWith("/state") } > before }
            val now =
                site.requests
                    .last { it.path.startsWith("/state") }
                    .path
                    .substringAfter('?')
            (now == last).also { last = now }
        }
        return last
    }

    /** Only the engine knows where a page can still scroll. */
    @Test
    fun aPullParksItOnlyWhereThePageScrollsNoFurther() {
        preview(body = "", style = "body { height: 160vh }")
        val scroll = {
            browser.peek.value
                ?.session
                ?.scroll
                ?.value
                ?.scrollY ?: -1
        }
        fetch.dragPage(from = 0.6f, to = 0.5f)
        fetch.await("the page has scrolled") { scroll() > 0 }
        fetch.staysTrue("a scroll parks nothing", 1_000) { browser.peek.value != null }

        // Up at its end.
        var last = -1
        fetch.await("the page is at its end") {
            fetch.dragPage(from = 0.7f, to = 0.3f, steps = 10)
            SystemClock.sleep(REST_MS)
            (browser.peek.value == null || scroll() == last).also { last = scroll() }
        }
        if (browser.peek.value != null) fetch.dragPage(from = 0.7f, to = 0.4f)
        awaitParked()

        // Back at its end, where a pull down scrolls first.
        fetch.tap(pill)
        fetch.awaitPageShows(GREEN)
        SystemClock.sleep(REST_MS)
        fetch.dragPage(from = 0.4f, to = 0.5f)
        fetch.staysTrue("it scrolls up instead", 1_000) { browser.peek.value != null }

        // Down at its top.
        fetch.await("the page is at its top") {
            if (scroll() > 0) fetch.dragPage(from = 0.3f, to = 0.6f, steps = 10)
            SystemClock.sleep(REST_MS)
            scroll() <= 0
        }
        if (browser.peek.value != null) fetch.dragPage(from = 0.3f, to = 0.6f)
        awaitParked()
        assertEquals(1, site.requestsFor("/next").size)
    }

    @Test
    fun whatItsPageDoesWhileParkedStaysOutOfSight() {
        preview(body = "<script>setTimeout(() => { alert('Still here?'); fetch('/answered') }, 4000)</script>")
        val tabs =
            browser.tabs.value.tabs
                .map { it.id }
        fetch.tap(fetch.described(R.string.peek_park))
        awaitParked()
        val session = checkNotNull(browser.parkedPeek.value).session
        fetch.await("the page has a question") { session.prompt.value != null }
        fetch.staysTrue("nobody is asked", 1_000) { !fetch.shows(fetch.labelled("Still here?")) }
        assertEquals(
            tabs,
            browser.tabs.value.tabs
                .map { it.id },
        )
        fetch.tap(pill)
        fetch.awaitShown(fetch.labelled("Still here?"))
        fetch.goBack()
        fetch.await("the page has its answer") { site.requestsFor("/answered").isNotEmpty() }
        fetch.tap(close)
        fetch.await("the preview is gone") { browser.peek.value == null && !fetch.shows(close) }
        assertNull(browser.parkedPeek.value)
    }

    private companion object {
        val GREEN = Color.rgb(0x1E, 0x8C, 0x50)
        val RED = Color.rgb(0xC0, 0x3A, 0x2B)
        const val LINK = "<a style='position: fixed; inset: 0; height: 60%' href='/next'></a>"

        /** Longer than a swipe right after a scroll counts as part of it. */
        const val REST_MS = 700L
    }
}
