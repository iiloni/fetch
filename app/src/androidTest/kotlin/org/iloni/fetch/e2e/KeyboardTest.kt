package org.iloni.fetch.e2e

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.SystemClock
import android.view.WindowInsets
import android.view.inspector.WindowInspector
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.iloni.fetch.R
import org.iloni.fetch.browser.SplitSide
import org.iloni.fetch.core.data.settings.LinkPreviewMode
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.KeyboardProbe
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/** A probe, not a test yet: every case fails with what it saw. */
@RunWith(AndroidJUnit4::class)
class KeyboardTest {
    private val site = FixtureSite()
    private val fetch = FetchDriver()
    private val browser get() = fetch.container.browser
    private val report = StringBuilder("\n")

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(site).around(fetch)

    @Test
    fun first0() = probing(0) { alone(foot = true) }

    @Test
    fun first1() = probing(1) { alone(foot = true) }

    @Test
    fun first2() = probing(2) { alone(foot = true) }

    @Test
    fun mid0() = probing(0) { alone(foot = false) }

    @Test
    fun mid1() = probing(1) { alone(foot = false) }

    @Test
    fun mid2() = probing(2) { alone(foot = false) }

    @Test
    fun firstResizes0() = probing(0) { alone(foot = true, widget = "resizes-content") }

    @Test
    fun firstResizes1() = probing(1) { alone(foot = true, widget = "resizes-content") }

    @Test
    fun firstResizes2() = probing(2) { alone(foot = true, widget = "resizes-content") }

    @Test
    fun second0() =
        probing(0) {
            other()
            alone(foot = true)
        }

    @Test
    fun second1() =
        probing(1) {
            other()
            alone(foot = true)
        }

    @Test
    fun second2() =
        probing(2) {
            other()
            alone(foot = true)
        }

    @Test
    fun secondResizes0() =
        probing(0) {
            other()
            alone(foot = true, widget = "resizes-content")
        }

    @Test
    fun secondResizes1() =
        probing(1) {
            other()
            alone(foot = true, widget = "resizes-content")
        }

    @Test
    fun secondResizes2() =
        probing(2) {
            other()
            alone(foot = true, widget = "resizes-content")
        }

    @Test
    fun afterOther0() = probing(0) { afterOther() }

    @Test
    fun afterOther1() = probing(1) { afterOther() }

    @Test
    fun afterOther2() = probing(2) { afterOther() }

    @Test
    fun leftPane0() = probing(0) { split(field = SplitSide.Left) }

    @Test
    fun leftPane1() = probing(1) { split(field = SplitSide.Left) }

    @Test
    fun leftPane2() = probing(2) { split(field = SplitSide.Left) }

    @Test
    fun rightPane0() = probing(0) { split(field = SplitSide.Right) }

    @Test
    fun rightPane1() = probing(1) { split(field = SplitSide.Right) }

    @Test
    fun rightPane2() = probing(2) { split(field = SplitSide.Right) }

    @Test
    fun preview0() = probing(0) { preview() }

    @Test
    fun preview1() = probing(1) { preview() }

    @Test
    fun preview2() = probing(2) { preview() }

    @Test
    fun find0() = probing(0) { find() }

    @Test
    fun find1() = probing(1) { find() }

    @Test
    fun find2() = probing(2) { find() }

    private fun other() = fetch.open(site.page("/first", "First", "First"))

    private fun afterOther() {
        val url = page("/", foot = true)
        fetch.open(url)
        fetch.open(site.page("/other", "Other", "Other"))
        val other = checkNotNull(browser.tabs.value.activeTabId)
        onMain { browser.closeTab(other) }
        fetch.awaitPage(url)
        type("/", fetch.session)
    }

    private fun preview() {
        page("/form", foot = true)
        fetch.open(site.page("/", "First", LINK))
        fetch.previewLinks(site, LinkPreviewMode.AllLinks)
        fetch.tapPage(0.5f, 0.3f)
        fetch.awaitShown(fetch.described(R.string.peek_close))
        val session = checkNotNull(browser.peek.value).session
        fetch.await("the preview is there") { session.state.value.title == "/form" }
        type("/form", session)
    }

    /** What is found is at the foot of the page's view, where the keyboard for the search comes. */
    private fun find() {
        fetch.open(page("/", foot = false))
        dismissBanner()
        fetch.tap(fetch.described(R.string.bar_menu))
        fetch.tap(fetch.described(R.string.menu_find))
        fetch.type(fetch.described(R.string.find_field), "needle")
        watch("/", fetch.session, null)
    }

    private fun dismissBanner() {
        val close = fetch.described(R.string.adblock_dismiss)
        runCatching { fetch.await("the banner is there", 5_000) { fetch.shows(close) } }
        if (fetch.shows(close)) fetch.tap(close)
        SystemClock.sleep(1_000)
    }

    private fun alone(
        foot: Boolean,
        widget: String? = null,
    ) {
        fetch.open(page("/", foot, widget))
        type("/", fetch.session)
    }

    private fun split(field: SplitSide) {
        fetch.open(page("/left", foot = true))
        dismissBanner()
        val left = checkNotNull(browser.tabs.value.activeTabId)
        fetch.open(page("/right", foot = true))
        fetch.resizeDisplay(width = 1840, height = 2208, density = 420)
        fetch.await("the window is Expanded") { browser.desktopSite.value.effectiveDesktopMode }
        onMain { check(browser.openInSplit(left, SplitSide.Left)) }
        fetch.await("both panes are there") { browser.pairedSession.value != null }
        SystemClock.sleep(3_000)
        val active = fetch.session
        val paired = browser.pairedSession.value
        note("active is ${active?.state?.value?.title}, beside it ${paired?.state?.value?.title}")
        val path = if (field == SplitSide.Left) "/left" else "/right"
        type(path, listOf(active, paired).first { it?.state?.value?.title == path }, side = field)
        note("the other: ${state(if (field == SplitSide.Left) "/right" else "/left")}")
        note("heard by active ${heard(active)}, by the other ${heard(paired)}")
    }

    private fun type(
        path: String,
        session: EngineSession?,
        side: SplitSide? = null,
    ) {
        if (browser.peek.value == null) dismissBanner()
        SystemClock.sleep(1_500)
        note("before: ${state(path)}")
        val field = checkNotNull(find(side)) { "No field in sight" }
        note("field at $field of ${fetch.width}x${fetch.height}")
        fetch.tapPage(field.exactCenterX() / fetch.width, field.exactCenterY() / fetch.height)
        watch(path, session, side)
        val from = SystemClock.uptimeMillis()
        fetch.goBack()
        film("closing", from, 1_500)
        SystemClock.sleep(1_000)
        note("closed: keyboard ${keyboard()}, field ${find(side)}, heard ${heard(session)}, ${state(path)}")
    }

    private fun watch(
        path: String,
        session: EngineSession?,
        side: SplitSide?,
    ) {
        film("opening", SystemClock.uptimeMillis(), 2_500)
        repeat(3) {
            SystemClock.sleep(700)
            note(
                "$it: keyboard ${keyboard()}, field ${find(
                    side,
                )}, bar ${find(side, CYAN)}, heard ${heard(session)}, ${state(path)}",
            )
        }
        note(
            fetch
                .shell(
                    "dumpsys input_method",
                ).lines()
                .filter { "mInputShown" in it || "mIsInputViewShown" in it }
                .toString(),
        )
    }

    /** Small pictures of the screen, as fast as they come. */
    private fun film(
        name: String,
        from: Long,
        durationMs: Long,
    ) {
        val directory =
            checkNotNull(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir("e2e"))
        directory.mkdirs()
        while (SystemClock.uptimeMillis() < from + durationMs) {
            val at = SystemClock.uptimeMillis() - from
            val shot = fetch.screenshot().copy(Bitmap.Config.ARGB_8888, false)
            val small = Bitmap.createScaledBitmap(shot, shot.width / 4, shot.height / 4, true)
            File(directory, "$name-%05d.jpg".format(at)).outputStream().use {
                small.compress(Bitmap.CompressFormat.JPEG, 80, it)
            }
        }
    }

    private fun probing(
        mode: Int,
        probe: () -> Unit,
    ) {
        KeyboardProbe.mode = mode
        fetch.shell("settings put secure show_ime_with_hard_keyboard 1")
        try {
            probe()
        } catch (e: Throwable) {
            note("ended by $e")
        } finally {
            fetch.shell("settings put secure show_ime_with_hard_keyboard 0")
        }
        throw AssertionError(report.toString())
    }

    private fun note(what: String) {
        report.append("PROBE ").append(what).append('\n')
    }

    private fun onMain(action: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(action)

    /** How much of the window the keyboard takes, and where that leaves its top. */
    private fun keyboard(): String {
        var found = "none"
        onMain {
            found =
                WindowInspector.getGlobalWindowViews().joinToString { root ->
                    val insets = root.rootWindowInsets
                    "${root.height} less ${insets?.getInsets(WindowInsets.Type.ime())?.bottom}" +
                        " (nav ${insets?.getInsets(WindowInsets.Type.navigationBars())?.bottom})"
                }
        }
        return found
    }

    /** What GeckoView last told the engine of the keyboard's height for this session. */
    private fun heard(session: EngineSession?): Any? =
        runCatching {
            val gecko =
                generateSequence<Class<*>>(checkNotNull(session).javaClass) { it.superclass }
                    .flatMap { it.declaredFields.asSequence() }
                    .first { it.type.name == "org.mozilla.geckoview.GeckoSession" }
                    .apply { isAccessible = true }
                    .get(session)
            checkNotNull(gecko)
                .javaClass
                .getDeclaredField("mKeyboardHeight")
                .apply { isAccessible = true }
                .get(gecko)
        }.getOrElse { it.toString() }

    private fun find(
        side: SplitSide?,
        color: Int = MAGENTA,
    ): Rect? {
        val screen = fetch.screenshot().copy(Bitmap.Config.ARGB_8888, false)
        val columns =
            when (side) {
                null -> 0 until screen.width
                SplitSide.Left -> 0 until screen.width / 2
                SplitSide.Right -> screen.width / 2 until screen.width
            }
        val pixels = IntArray(screen.width * screen.height)
        screen.getPixels(pixels, 0, screen.width, 0, 0, screen.width, screen.height)
        var found: Rect? = null
        for (y in 0 until screen.height step 2) {
            for (x in columns step 2) {
                val pixel = pixels[y * screen.width + x]
                if (abs(
                        Color.red(pixel) - Color.red(color),
                    ) < 50 && abs(Color.green(pixel) - Color.green(color)) < 50 &&
                    abs(Color.blue(pixel) - Color.blue(color)) < 50
                ) {
                    found = (found ?: Rect(x, y, x + 1, y + 1)).apply { union(x, y) }
                }
            }
        }
        return found
    }

    private fun state(path: String): String = site.requestsFor("$path-state").lastOrNull()?.body ?: "nothing"

    private fun page(
        path: String,
        foot: Boolean,
        widget: String? = null,
    ): String {
        val after =
            "<div style='height: 220px'>Under the needle</div>" + if (foot) "" else "<div style='height: 1500px'></div>"
        val scroll = if (foot) "1e6" else "2000 + field.offsetHeight + 220 - innerHeight"
        val html =
            """
            <!doctype html><html lang="en"><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1${widget?.let {
                ", interactive-widget=$it"
            }.orEmpty()}">
            <style>html, body { margin: 0 } #field { display: block; width: 90%; height: 48px; margin: 0 5%; border: 0;
              border-radius: 0; background: #F0F; color: #F0F; caret-color: #F0F; font-size: 20px; outline: 0 }
              #bar { position: fixed; bottom: 0; left: 0; width: 100%; height: 40px; background: #0FF; z-index: -1 }
              #dvh { position: absolute; top: 0; width: 1px; height: 100dvh; visibility: hidden }</style></head>
            <body><div style="height: 2000px; white-space: pre; overflow: hidden">${(1..120).joinToString(
                "\n",
            ) { "Line $it of the page" }}</div><input id="field">$after<div id="bar"></div><div id="dvh"></div><script>
            const field = document.getElementById('field');
            const say = () => {
              const v = visualViewport, r = field.getBoundingClientRect();
              fetch('$path-state', { method: 'POST', body: [
                'inner', innerWidth, innerHeight, 'client', document.documentElement.clientHeight,
                'visual', v.width | 0, v.height | 0, 'x' + v.scale, 'offset', v.offsetTop | 0, 'scroll', scrollY | 0,
                'dvh', document.getElementById('dvh').offsetHeight,
                'bar', document.getElementById('bar').getBoundingClientRect().bottom | 0,
                'field', r.top | 0, r.bottom | 0, 'focus', document.activeElement === field, 'resizes', resizes, 'heights', [...heights].join()].join(' ') });
            };
            let resizes = 0; const heights = new Set();
            visualViewport.addEventListener('resize', () => resizes++);
            addEventListener('resize', () => heights.add(innerHeight + '/' + document.documentElement.clientHeight));
            setTimeout(() => { scrollTo(0, $scroll); document.title = '$path'; say(); setInterval(say, 200) }, 500);
            </script></body></html>
            """.trimIndent()
        site.serve(path) { FixtureSite.Response(body = html.toByteArray()) }
        site.serve("$path-state") { FixtureSite.Response(body = ByteArray(0)) }
        return site.url(path)
    }

    private companion object {
        const val MAGENTA = 0xFFFF00FF.toInt()
        const val CYAN = 0xFF00FFFF.toInt()
        const val LINK = "<a style='position: fixed; inset: 0; height: 60%; background: #DDD' href='/form'>Form</a>"
    }
}
