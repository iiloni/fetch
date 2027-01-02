package org.iloni.fetch.e2e

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.iloni.fetch.R
import org.iloni.fetch.core.data.settings.SwipeDown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/** What a page has at its foot goes along with the bar, and a page built like a chat keeps its place (FET-242). */
@RunWith(AndroidJUnit4::class)
class PageFootTest {
    private val site = FixtureSite()
    private val fetch = FetchDriver()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(site).around(fetch)

    private val menu get() = fetch.described(R.string.bar_menu)

    @Test
    fun whatIsFixedToTheFootFollowsTheBarStepByStep() {
        fetch.open(
            page(
                "/fixed",
                "$LINES<div id='bar'></div>",
                "#bar { position: fixed; bottom: 0; width: 100%; height: 56px; background: #F0F }",
            ),
        )
        fetch.awaitShown(menu)
        val full = footOnGlass()
        val before = said("/fixed").size
        fetch.dragPage(from = 0.55f, to = 0.2f)
        fetch.await("the bar is small") { !fetch.shows(menu) }
        fetch.await("the page's bar is further down") { footOnGlass() > full + fetch.px(100) }
        awaitRest("/fixed")
        assertSteps("/fixed", before)
        val small = said("/fixed").size
        fetch.dragPage(from = 0.2f, to = 0.55f)
        fetch.awaitShown(menu)
        fetch.await("it is back where it was") { kotlin.math.abs(footOnGlass() - full) <= 2 }
        assertSteps("/fixed", small)
    }

    @Test
    fun aChatKeepsItsPlaceWhileTyping() {
        fetch.shell("settings put secure show_ime_with_hard_keyboard 1")
        try {
            fetch.open(chat())
            fetch.awaitShown(menu)
            awaitRest("/chat")
            val before = said("/chat").last()
            assertTrue("it is at its end: $before", before.number("end") - before.number("top") <= 1)
            val box = footOnGlass()

            fetch.tapPage(0.4f, (box - fetch.px(70)) / fetch.height.toFloat())
            fetch.awaitKeyboard()
            fetch.await("the box stands on the keyboard") {
                kotlin.math.abs(fetch.height - fetch.keyboardHeight() - footOnGlass()) <= fetch.px(12)
            }
            fetch.closeKeyboard()
            fetch.awaitShown(menu)
            fetch.await("the box is back where it was") { kotlin.math.abs(footOnGlass() - box) <= 2 }
            awaitRest("/chat")

            val said = said("/chat")
            val after = said.last()
            val all = said.joinToString("\n")
            assertTrue("the page never grew\n$all", said.all { it.number("app") <= before.number("app") + 1 })
            assertTrue("the list is at its end again\n$all", after.number("end") - after.number("top") <= 1)
            assertTrue("the bar stayed\n$all", fetch.shows(menu))
        } finally {
            fetch.shell("settings put secure show_ime_with_hard_keyboard 0")
        }
    }

    /** Gemini took a page that was too short and then grew for the keyboard going, and closed it. */
    @Test
    fun aChatThatAsksForItIsResizedInOneStepEachWay() {
        fetch.shell("settings put secure show_ime_with_hard_keyboard 1")
        try {
            fetch.open(chat(widget = "resizes-content"))
            fetch.awaitShown(menu)
            awaitRest("/chat")
            val before = said("/chat").size
            val box = footOnGlass()

            fetch.tapPage(0.4f, (box - fetch.px(70)) / fetch.height.toFloat())
            fetch.awaitKeyboard()
            fetch.await("the box stands on the keyboard") {
                kotlin.math.abs(fetch.height - fetch.keyboardHeight() - footOnGlass()) <= fetch.px(12)
            }
            awaitRest("/chat")
            fetch.closeKeyboard()
            fetch.await("the box is back where it was") { kotlin.math.abs(footOnGlass() - box) <= 2 }
            awaitRest("/chat")

            val said = said("/chat").drop(before - 1)
            val heights =
                said.map { it.number("app") }.fold(listOf<Int>()) { all, at ->
                    if (all.lastOrNull() ==
                        at
                    ) {
                        all
                    } else {
                        all + at
                    }
                }
            val all = said.joinToString("\n")
            assertEquals("there and back\n$all", 3, heights.size)
            assertEquals("as tall as before\n$all", heights.first(), heights.last())
            assertTrue("the list is at its end again\n$all", said.last().number("end") - said.last().number("top") <= 1)
        } finally {
            fetch.shell("settings put secure show_ime_with_hard_keyboard 0")
        }
    }

    @Test
    fun theMessageBoxOfAChatFollowsABarThatIsPutAway() {
        fetch.open(chat())
        runBlocking { fetch.container.settings.changeGestures { it.copy(swipeDown = SwipeDown.CollapseBar) } }
        fetch.awaitShown(menu)
        awaitRest("/chat")
        val box = footOnGlass()
        val before = said("/chat").size
        fetch.dragDownFrom(fetch.labelled("localhost"), by = 0.05f)
        fetch.await("the bar is small") { !fetch.shows(menu) }
        fetch.await("the box is further down") { footOnGlass() > box + fetch.px(100) }
        awaitRest("/chat")
        assertSteps("/chat", before)
    }

    private fun chat(widget: String = "resizes-visual") =
        page(
            "/chat",
            "<script>document.querySelector('meta[name=viewport]').content += ', interactive-widget=$widget'</script>" +
                "<div id='app'><div id='list'>$LINES</div><div id='bar'><textarea id='box'></textarea></div></div><script>list.scrollTop = 1e6</script>",
            "#app { height: 100dvh; display: flex; flex-direction: column } #list { flex: 1; overflow: auto } " +
                "#bar { padding: 8px; background: #F0F } #box { width: 80%; height: 40px; border: 0 }",
        )

    /** One that says how tall the room in sight is, and a chat its app and where its list is, with every change. */
    private fun page(
        path: String,
        body: String,
        style: String,
    ): String {
        site.serve("$path-said") { FixtureSite.Response() }
        return site.page(
            path,
            path,
            """$body<script>{
              let last = '';
              const say = () => {
                const now = ['visual=' + Math.round(visualViewport.height)].concat(window.app ? ['app=' + app.clientHeight,
                  'top=' + Math.round(list.scrollTop), 'end=' + (list.scrollHeight - list.clientHeight)] : []).join(' ');
                if (now !== last) { last = now; fetch('$path-said', { method: 'POST', body: now }) }
                requestAnimationFrame(say);
              };
              say();
            }</script>""",
            style,
        )
    }

    private fun said(path: String) = site.requestsFor("$path-said").map { it.body }

    private fun String.number(name: String): Int = substringAfter("$name=").substringBefore(' ').toInt()

    private fun awaitRest(path: String) {
        var count = -1
        fetch.await("$path is at rest") {
            val now = said(path).size
            val isStill = now == count && fetch.staysStill { said(path).size == now }
            count = now
            isStill
        }
    }

    private fun FetchDriver.staysStill(check: () -> Boolean) = runCatching { staysTrue("still", 500, check) }.isSuccess

    /** Not in one step, straight to the last: how many there are in between depends on how fast the device draws. */
    private fun assertSteps(
        path: String,
        from: Int,
    ) {
        val heights = said(path).drop(from).map { it.number("visual") }.distinct()
        assertTrue("step by step: $heights", heights.size >= 2)
    }

    /** Where what is magenta ends on the display. */
    private fun footOnGlass(): Int {
        val screen = fetch.screenshot().copy(Bitmap.Config.ARGB_8888, false)
        val x = screen.width - fetch.px(20)
        return (screen.height - 1 downTo 0).firstOrNull { screen.getPixel(x, it) == MAGENTA } ?: 0
    }

    private companion object {
        const val MAGENTA = 0xFFFF00FF.toInt()
        val LINES =
            (1..80).joinToString("") {
                "<p>Message $it, with enough words in it to take up two lines now and then.</p>"
            }
    }
}
