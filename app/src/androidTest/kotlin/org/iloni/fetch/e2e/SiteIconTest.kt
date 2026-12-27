package org.iloni.fetch.e2e

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.iloni.fetch.core.data.settings.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/** Icons that are only an SVG, which the real engine draws, and files made to do harm there. */
@RunWith(AndroidJUnit4::class)
class SiteIconTest {
    private val site = FixtureSite()
    private val fetch = FetchDriver()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(site).around(fetch)

    @Test
    fun aSiteWithOnlyAnSvgShowsItAsInALightThemeAndLoadsNothingItNames() {
        val named =
            "<style>@import url(${site.url(
                "/leak.css",
            )});</style><image href='${site.url("/leak.png")}' width='4' height='4'/>" +
                "<use href='${site.url("/leak.svg")}#a'/><script>fetch('${site.url("/leak.js")}')</script>"
        fetch.open(iconPage("/first", svg(GREEN_UNLESS_DARK)))
        runBlocking { fetch.container.settings.setThemeMode(ThemeMode.Dark) }
        fetch.open(iconPage("/icon", svg(named + GREEN_UNLESS_DARK)))
        assertGreen(awaitIcon())
        assertTrue("the usual place comes first", site.requestsFor("/favicon.ico").isNotEmpty())
        assertEquals(emptyList<String>(), site.requests.map { it.path }.filter { it.startsWith("/leak") })
    }

    @Test
    fun anSvgInThePageItselfIsShownInAPrivateTabToo() {
        val inline = "data:image/svg+xml," + Uri.encode(svg(GREEN_UNLESS_DARK))
        val page = site.page("/inline", "Inline", "<link rel='icon' href=\"$inline\"><p>Hello")
        fetch.open(page)
        assertGreen(awaitIcon())
        fetch.openPrivateTab()
        fetch.goTo(site, page)
        assertGreen(awaitIcon())
    }

    @Test
    fun anSvgOfAnAbsurdSizeIsDrawnAtTheSizeShown() {
        val huge =
            "<svg xmlns='http://www.w3.org/2000/svg' width='30000' height='30000'>" +
                "<rect width='100%' height='100%' fill='#00AA00'/></svg>"
        fetch.open(iconPage("/huge", huge))
        assertGreen(awaitIcon())
    }

    @Test
    fun aFileThatNeverFinishesIsGivenUpWithItsProcessAndHoldsUpNoPage() {
        val layers = (1..12).joinToString("") { "<g id='g$it'>${"<use href='#g${it - 1}'/>".repeat(10)}</g>" }
        val endless = svg("<defs><g id='g0'><rect width='1' height='1'/></g>$layers</defs><use href='#g12'/>")
        site.serve("/tick") { FixtureSite.Response(body = ByteArray(0)) }
        fetch.open(iconPage("/endless", endless, "<script>setInterval(() => fetch('/tick'), 250)</script>"))
        fetch.await("a process is busy drawing", timeoutMs = 30_000) { busiest() > BUSY_SHARE }

        val ticks = site.requestsFor("/tick").size
        fetch.await("the page goes on meanwhile", timeoutMs = 5_000) { site.requestsFor("/tick").size > ticks + 4 }
        // The next icon waits for its turn, which comes once the file before is given up.
        fetch.open(iconPage("/next", svg(GREEN_UNLESS_DARK)))
        assertGreen(awaitIcon())
        // Gecko gives a process some time to end by itself first.
        fetch.await("no process is busy with it any more", timeoutMs = 90_000) { busiest() < BUSY_SHARE }
    }

    @Test
    fun brokenAndDeeplyNestedFilesGiveNoIconAndTheNextOneIsDrawn() {
        val depth = 100_000
        val entities = (1..12).joinToString("") { "<!ENTITY a$it '${"&a${it - 1};".repeat(10)}'>" }
        val files =
            mapOf(
                "/cut" to "<svg xmlns='http://www.w3.org/2000/svg'><rect",
                "/nested" to svg("<g>".repeat(depth) + GREEN_UNLESS_DARK + "</g>".repeat(depth)),
                "/entities" to "<!DOCTYPE svg [<!ENTITY a0 'aaaaaaaaaa'>$entities]>" + svg("<text>&a12;</text>"),
            )
        val sessions =
            files.map { (path, file) ->
                fetch.open(iconPage(path, file))
                fetch.await("$path was asked for") { site.requestsFor("$path.svg").isNotEmpty() }
                path to checkNotNull(fetch.session)
            }
        fetch.open(iconPage("/good", svg(GREEN_UNLESS_DARK)))
        // One at a time, in order: the others are done with.
        assertGreen(awaitIcon())
        for ((path, session) in sessions) assertNull(path, session.favicon.value)
    }

    private fun svg(content: String) = "<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 8 8'>$content</svg>"

    private fun iconPage(
        path: String,
        file: String,
        script: String = "",
    ): String {
        site.serve("$path.svg") { FixtureSite.Response(type = "image/svg+xml", body = file.toByteArray()) }
        return site.page(path, "Icon", "<link rel='icon' href='$path.svg'><p>Hello$script")
    }

    private fun awaitIcon(): Bitmap {
        fetch.await("the page has its icon", timeoutMs = 30_000) {
            fetch.session
                ?.favicon
                ?.value
                ?.pageUrl == fetch.page.url
        }
        return checkNotNull(fetch.session?.favicon?.value).icon
    }

    private fun assertGreen(icon: Bitmap) {
        assertEquals(96, icon.width)
        val color = icon.getPixel(icon.width / 2, icon.height / 2)
        // Private tabs' canvases are read back with a little noise.
        val isGreen = Color.red(color) < 8 && Color.green(color) in 162..178 && Color.blue(color) < 8
        assertTrue("#%08X".format(color), isGreen)
    }

    /** The share of a processor that the busiest of the engine's page processes has now. */
    private fun busiest(): Float {
        val shares =
            fetch
                .shell("top -b -q -n 2 -d 1 -o PID,%CPU,NAME")
                .lines()
                .map { it.trim().split(Regex("\\s+")) }
                .filter { it.size >= 3 && ":sandboxed_tab" in it.last() }
                // The first round is of each process's whole life, the second of the last second.
                .associate { it[0] to it[1].toFloat() }
        Log.i(TAG, "busy: $shares")
        check(shares.isNotEmpty()) { "top names no page process" }
        return shares.values.max()
    }

    private companion object {
        const val TAG = "SiteIconTest"
        const val BUSY_SHARE = 50f
        const val GREEN_UNLESS_DARK =
            "<style>rect{fill:#00AA00}@media (prefers-color-scheme:dark){rect{fill:#FF0000}}</style><rect width='8' height='8'/>"
    }
}
