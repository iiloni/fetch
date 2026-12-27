package org.iloni.fetch.e2e

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.util.Base64
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.iloni.fetch.core.data.settings.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream

/** Icons that are only an SVG, drawn in a process of their own, and files made to do harm there. */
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
    fun aFileThatNeverFinishesEndsWithItsProcessAndHoldsUpNoPage() {
        val layers = (1..12).joinToString("") { "<g id='g$it'>${"<use href='#g${it - 1}'/>".repeat(10)}</g>" }
        val endless = svg("<defs><g id='g0'><rect width='1' height='1'/></g>$layers</defs><use href='#g12'/>")
        site.serve("/tick") { FixtureSite.Response(body = ByteArray(0)) }
        fetch.open(iconPage("/endless", endless, "<script>setInterval(() => fetch('/tick'), 250)</script>"))
        val ticks = site.requestsFor("/tick").size
        var share = 0f
        fetch.await("its process is busy drawing") {
            share = maxOf(share, drawing().maxOfOrNull { it.share } ?: 0f)
            share > BUSY_SHARE
        }
        fetch.await("the page goes on meanwhile", timeoutMs = 5_000) { site.requestsFor("/tick").size > ticks + 4 }
        // Fetch gives it five seconds, and Android a moment to end the process.
        fetch.await("its process is gone", timeoutMs = 12_000) { drawing().isEmpty() }
        assertNull(fetch.session?.favicon?.value)
        fetch.open(iconPage("/next", svg(GREEN_UNLESS_DARK)))
        assertGreen(awaitIcon())
        fetch.await("nor is one left of a file that was drawn", timeoutMs = 5_000) { drawing().isEmpty() }
    }

    @Test
    fun aFileThatTakesTooMuchMemoryEndsItsProcessAndTheNextOneIsDrawn() {
        val picture = Base64.encodeToString(blankPng(20_000), Base64.NO_WRAP)
        val image = "<image width='8' height='8' xlink:href='data:image/png;base64,$picture'/>"
        val names = "xmlns='http://www.w3.org/2000/svg' xmlns:xlink='http://www.w3.org/1999/xlink'"
        val file = "<svg $names viewBox='0 0 8 8'>$image</svg>"
        val before = endedThemselves()
        fetch.open(iconPage("/growing", file))
        fetch.await("the file was asked for") { site.requestsFor("/growing.svg").isNotEmpty() }
        // Well before Fetch would give up on it, which can end it in the same way.
        fetch.await("its process ended itself", timeoutMs = 4_000) { (endedThemselves() - before).isNotEmpty() }
        assertNull(fetch.session?.favicon?.value)
        fetch.open(iconPage("/next", svg(GREEN_UNLESS_DARK)))
        assertGreen(awaitIcon())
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

    /** One bit for each pixel and all the same: a few kilobytes that take four bytes a pixel to show. */
    private fun blankPng(size: Int): ByteArray {
        val rows = ByteArrayOutputStream()
        DeflaterOutputStream(rows).use { packed -> repeat(size) { packed.write(ByteArray(1 + size / 8)) } }
        val file = ByteArrayOutputStream()
        val out = DataOutputStream(file)
        out.write(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10))
        val header =
            ByteBuffer
                .allocate(13)
                .putInt(size)
                .putInt(size)
                .put(1)
                .array()
        for ((type, data) in listOf("IHDR" to header, "IDAT" to rows.toByteArray(), "IEND" to ByteArray(0))) {
            val named = type.toByteArray() + data
            out.writeInt(data.size)
            out.write(named)
            out.writeInt(CRC32().apply { update(named) }.value.toInt())
        }
        return file.toByteArray()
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
        assertEquals("#%08X".format(color), Color.rgb(0, 0xAA, 0), color)
    }

    private class Drawing(
        val share: Float,
        val memory: String,
    )

    /** The processes that draw icons now, each with its share of a processor and its memory. */
    private fun drawing(): List<Drawing> {
        val processes =
            fetch
                .shell("top -b -q -n 2 -d 0.5 -o PID,%CPU,RES,NAME")
                .lines()
                .map { it.trim().split(Regex("\\s+")) }
                .filter { it.size >= 4 && ":svgicons" in it.last() }
                // The first round is of each process's whole life, the second of the last moment.
                .associate { it[0] to Drawing(it[1].toFloat(), it[2]) }
        Log.i(TAG, "drawing: ${processes.map { (pid, it) -> "$pid ${it.share}% ${it.memory}" }}")
        return processes.values.toList()
    }

    /** Those of the processes that drew icons, by their number. Android tells an app nothing of its isolated ones. */
    private fun endedThemselves(): Set<String> {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.packageName
        return fetch
            .shell("dumpsys activity exit-info $app")
            .split("ApplicationExitInfo #")
            .filter { ":svgicons" in it && "(SIGNALED)" in it }
            .mapNotNull { Regex("pid=(\\d+)").find(it)?.groupValues?.get(1) }
            .toSet()
    }

    private companion object {
        const val TAG = "SiteIconTest"
        const val BUSY_SHARE = 50f
        const val GREEN_UNLESS_DARK =
            "<style>rect{fill:#00AA00}@media (prefers-color-scheme:dark){rect{fill:#FF0000}}</style><rect width='8' height='8'/>"
    }
}
