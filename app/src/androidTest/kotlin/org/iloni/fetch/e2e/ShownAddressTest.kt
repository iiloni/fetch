package org.iloni.fetch.e2e

import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch

/**
 * The address is that of the page on screen, whatever comes of the next one. `localhost` and `127.0.0.1` are the
 * same server and two sites.
 */
@RunWith(AndroidJUnit4::class)
class ShownAddressTest {
    private val site = FixtureSite()
    private val fetch = FetchDriver()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(site).around(fetch)

    private val here get() = fetch.labelled("localhost")
    private val there get() = fetch.labelled("127.0.0.1")

    @Test
    fun aPagesOwnLoadLeavesItsAddressUntilAnotherPageIsThere() {
        val ways =
            mapOf(
                HANG to "location = '${other(HANG)}'",
                // Stopped by the page itself.
                "$HANG/stopped" to "location = '${other("$HANG/stopped")}'; fetch('$ASKED').then(() => stop())",
                NOTHING to "location = '${other(NOTHING)}'",
            )
        for ((path, way) in ways) {
            val url = page(way)
            fetch.open(url)
            leaveFor(path)
            assertStays(url)
        }
    }

    @Test
    fun privateTabsDoTheSame() {
        fetch.open(site.page("/regular", "Regular", "Regular"))
        fetch.openPrivateTab()
        val url = page("location = '${other(HANG)}'")
        fetch.goTo(site, url)
        leaveFor(HANG)
        assertStays(url)
        assertTrue(fetch.page.isPrivate)
    }

    @Test
    fun aDownloadLeavesThePagesAddress() {
        site.serve("/file") {
            FixtureSite.Response(
                type = "application/octet-stream",
                headers = mapOf("Content-Disposition" to "attachment; filename=a.bin"),
                body = ByteArray(10),
            )
        }
        val url = page("location = '${other("/file")}'")
        fetch.open(url)
        fetch.tapPage(0.5f, 0.3f)
        fetch.tap(fetch.labelled(R.string.download_confirm_cancel))
        fetch.awaitShown(here)
        assertStays(url)
    }

    /** Until its page is there, a new window shows where it is going and nothing else. */
    @Test
    fun aNewWindowIsEmptyUntilItsPageIsThere() {
        val fill =
            "setInterval(() => { try { w.document.title = 'Filled'; " +
                "w.document.body.style.background = '#AA0000'; w.document.body.textContent = 'Filled' } catch {} }, 100)"
        val ways =
            mapOf(
                HANG to "const w = window.open('${other(HANG)}'); $fill",
                "$HANG/stopped" to
                    "const w = window.open('${other("$HANG/stopped")}'); $fill; fetch('$ASKED').then(() => w.stop())",
                NOTHING to "const w = window.open('${other(NOTHING)}'); $fill",
                "$HANG/later" to
                    "const w = window.open(''); $fill; setTimeout(() => w.location = '${other("$HANG/later")}', 500)",
            )
        for ((path, way) in ways) {
            fetch.open(page(way))
            val opener = fetch.session
            leaveFor(path)
            fetch.await("the window is a tab: $path") { fetch.session !== opener }
            fetch.awaitShown(there)
            fetch.staysTrue("only the address of the window shows: $path", SOON_MS) {
                fetch.shows(there) && !fetch.pageShows(RED)
            }
            assertEquals(path, other(path), fetch.page.url)
            assertEquals(path, "", fetch.page.title)
        }
    }

    @Test
    fun whereTheUserIsGoingShowsUntilTheyStop() {
        val url = page("")
        fetch.open(url)
        fetch.tap(here)
        fetch.type(fetch.described(R.string.address_field), other(HANG))
        fetch.tap(fetch.described(R.string.address_go))
        fetch.await("it is asked for") { site.requestsFor(HANG).isNotEmpty() }
        fetch.awaitShown(there)
        fetch.staysTrue("it is where they are going", SOON_MS) { fetch.shows(there) }

        fetch.tap(fetch.described(R.string.bar_menu))
        fetch.tap(fetch.described(R.string.menu_stop))
        fetch.awaitShown(here)
        assertStays(url)
    }

    /** The page before it is gone, and the address is there to try again. */
    @Test
    fun aFailedLoadKeepsItsAddress() {
        val refused = "http://127.0.0.1:${ServerSocket(0).use { it.localPort }}/"
        fetch.open(page("location = '$refused'"))
        fetch.tapPage(0.5f, 0.3f)
        fetch.awaitShown(there)
        fetch.await("the page is gone") { !fetch.pageShows(GREEN) }
        assertEquals(refused, fetch.page.url)
        assertFalse(fetch.page.isSecure)
    }

    /** The engine may still have it as it was, and has no need to draw it anew. */
    @Test
    fun aPageBroughtBackAfterAFailedLoadIsShown() {
        val kept = mapOf("Cache-Control" to "max-age=600")
        val refused = "http://127.0.0.1:${ServerSocket(0).use { it.localPort }}/"
        val style = "body { background: #1E8C50; height: 100vh }"
        val second =
            site.page(
                "/second",
                "Second",
                "Second<script>onclick = () => { location = '$refused' }</script>",
                style = "body { background: #AA0000; height: 100vh }",
                headers = kept,
            )
        val first =
            site.page("/first", "First", "First<script>onclick = () => { location = '/second' }</script>", style, kept)
        fetch.open(first)
        fetch.tapPage(0.5f, 0.3f)
        fetch.awaitPage(second)
        fetch.tapPage(0.5f, 0.3f)
        fetch.awaitShown(there)
        fetch.goBack()
        fetch.awaitPage(first)
        fetch.awaitPageShows(GREEN)
        fetch.await("the page counts as drawn") { fetch.page.hasPainted }
    }

    private fun leaveFor(path: String) {
        fetch.tapPage(0.5f, 0.3f)
        fetch.await("$path is asked for") { site.requestsFor(path).isNotEmpty() }
    }

    private fun assertStays(url: String) {
        fetch.staysTrue("the page and its address stay", SOON_MS) { fetch.shows(here) && !fetch.shows(there) }
        fetch.awaitPageShows(GREEN)
        assertEquals(url, fetch.page.url)
        assertEquals("Start", fetch.page.title)
    }

    private fun other(path: String) = site.url(path).replace("localhost", "127.0.0.1")

    /** A page that does [way] once it is tapped. */
    private fun page(way: String): String {
        for (path in listOf(HANG, "$HANG/later")) {
            site.serve(path) {
                never.await()
                FixtureSite.Response()
            }
        }
        // The page stops it no sooner than that, however slow the device.
        site.serve("$HANG/stopped") {
            asked.countDown()
            never.await()
            FixtureSite.Response()
        }
        site.serve(ASKED) {
            asked.await()
            FixtureSite.Response()
        }
        site.serve(NOTHING) { FixtureSite.Response(status = "204 No Content") }
        return site.page(
            "/",
            "Start",
            "Start<script>addEventListener('click', () => { $way }, { once: true })</script>",
            style = "body { background: #1E8C50; height: 100vh }",
        )
    }

    private val never = CountDownLatch(1)

    /** Down once the load that is to be stopped has reached the site. */
    private val asked = CountDownLatch(1)

    private companion object {
        const val HANG = "/hang"
        const val ASKED = "/asked"
        const val NOTHING = "/nothing"
        const val SOON_MS = 2_000L
        val GREEN = Color.rgb(0x1E, 0x8C, 0x50)
        val RED = Color.rgb(0xAA, 0, 0)
    }
}
