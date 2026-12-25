package org.iloni.fetch.e2e

import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.R
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/** The page itself: drawn on the glass, scrolled, pulled and carried across a fold. */
@RunWith(AndroidJUnit4::class)
class PageTest {
    private val site = FixtureSite()
    private val fetch = FetchDriver()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(site).around(fetch)

    @Test
    fun aPageIsDrawnAndStillIsAfterComingBackToTheApp() {
        val url = site.page("/", "Colors", TAP_FOR_BLUE, style = "body { background: #1E8C50 }")

        fetch.open(url)
        fetch.awaitPageShows(GREEN)

        fetch.leave()
        fetch.comeBack()
        fetch.awaitPage(url)
        fetch.awaitPageShows(GREEN)
        // Untouched: a touch makes the engine draw again, which would hide a surface gone black.
        fetch.staysTrue("the page is drawn after coming back", durationMs = 1_500) { fetch.pageShows(GREEN) }

        // The live page rather than a picture of it.
        fetch.tapPage(0.5f, 0.35f)
        fetch.awaitPageShows(BLUE)
        assertEquals("the page never loaded again", 1, site.requestsFor("/").size)
    }

    @Test
    fun scrollingDownCollapsesTheBarAndScrollingUpBringsItBack() {
        fetch.open(site.page("/", "Long", "<p>Top</p>", style = "body { height: 12000px; background: #1E8C50 }"))
        val menu = fetch.described(R.string.bar_menu)
        fetch.awaitShown(menu)

        fetch.dragPage(from = 0.55f, to = 0.2f)
        fetch.await("the bar is collapsed") { !fetch.shows(menu) }
        fetch.awaitPageShows(GREEN)

        fetch.dragPage(from = 0.2f, to = 0.55f)
        fetch.awaitShown(menu)
    }

    @Test
    fun foldingAndUnfoldingKeepsThePage() {
        val url =
            site.page(
                "/",
                "0",
                """<p>Tap</p><script>let taps = 0; onclick = () => { document.title = ++taps }</script>""",
                style = "body { height: 12000px; background: #1E8C50 }",
            )
        fetch.open(url)
        fetch.awaitPageShows(GREEN)
        // Something only this copy of the page knows.
        fetch.tapPage(0.5f, 0.35f)
        fetch.await("the page counted a tap") { fetch.page.title == "1" }
        val session = fetch.session

        fetch.resizeDisplay(width = 1840, height = 2208, density = 420)
        // The tab strip, which only the Expanded tier has.
        fetch.awaitShown(fetch.described(R.string.tab_close, "1"))
        fetch.awaitPageShows(GREEN)
        fetch.tapPage(0.5f, 0.35f)
        fetch.await("the unfolded page counted on") { fetch.page.title == "2" }

        fetch.resizeDisplay(width = 1080, height = 2400, density = 420)
        fetch.await("the bar is Compact again") { !fetch.shows(fetch.described(R.string.tab_close, "2")) }
        fetch.awaitPageShows(GREEN)
        fetch.tapPage(0.5f, 0.35f)
        fetch.await("the folded page counted on") { fetch.page.title == "3" }

        assertEquals("the page never loaded again", 1, site.requestsFor("/").size)
        assertEquals("the tab kept its session", session, fetch.session)
    }

    @Test
    fun aPageGivenMoreRoomNeverShowsWhiteInIt() {
        fetch.open(
            site.page(
                "/",
                "Folded",
                "<p>Text</p><script>onresize = () => requestAnimationFrame(() => requestAnimationFrame(() => {" +
                    "document.title = innerWidth + 'x' + innerHeight }))</script>",
                style = "body { height: 12000px; background: #1E8C50 }",
            ),
        )
        fetch.awaitPageShows(GREEN)

        fetch.neverShowsWhite {
            for ((width, height) in listOf(1840 to 2208, 2208 to 1840)) {
                val before = fetch.page.title
                fetch.resizeDisplay(width, height, density = 420)
                fetch.await("the page is laid out in ${width}x$height") { fetch.page.title != before }
                fetch.awaitPageShows(GREEN)
            }
        }
    }

    @Test
    fun pullingDownAtTheTopRefreshesThePage() {
        var visits = 0
        site.serve("/") {
            val background = if (visits++ == 0) "#1E8C50" else "#2850C8"
            val html = "<!doctype html><title>Visit $visits</title><body style='background: $background'>$visits"
            FixtureSite.Response(body = html.toByteArray())
        }
        fetch.open(site.url("/"))
        fetch.awaitPageShows(GREEN)

        fetch.dragPage(from = 0.2f, to = 0.6f)

        fetch.await("the page loaded again") { fetch.page.title == "Visit 2" }
        fetch.awaitPageShows(BLUE)
        assertEquals("one pull is one refresh", 2, site.requestsFor("/").size)
    }

    private companion object {
        val GREEN = Color.rgb(0x1E, 0x8C, 0x50)
        val BLUE = Color.rgb(0x28, 0x50, 0xC8)

        const val TAP_FOR_BLUE =
            "<p>Text, so the page is not one flat color</p>" +
                "<script>onclick = () => { document.body.style.background = '#2850C8' }</script>"
    }
}
