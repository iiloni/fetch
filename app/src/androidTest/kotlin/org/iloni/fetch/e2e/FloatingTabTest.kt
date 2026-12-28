package org.iloni.fetch.e2e

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import androidx.compose.ui.geometry.Offset
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.iloni.fetch.R
import org.iloni.fetch.core.data.settings.LinkPreviewMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * A live page in a window over another one (spec: Floating tabs). Each has a color of its own, so where it is on the
 * display is read from there, and counts its taps in its title, which it loses should it ever load again.
 */
@RunWith(AndroidJUnit4::class)
class FloatingTabTest {
    private val site = FixtureSite()
    private val fetch = FetchDriver()
    private val browser get() = fetch.container.browser
    private val tabs get() = browser.tabs.value

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(site).around(fetch)

    @Test
    fun aPageStaysLiveWhereverItsTabGoes() {
        openBlueThenRed()
        val whole = atRest(RED)
        float()
        choose("/blue 0")
        awaitWindowAtTheTop()
        tapIn(RED)
        awaitTaps("/red", 1)
        // Below the window, on the page that fills the screen under it.
        fetch.tapPage(0.5f, 0.75f)
        awaitTaps("/blue", 1)

        fetch.tap(fetch.described(R.string.floating_park))
        fetch.await("only its handle is left") { find(RED) == null }
        bringBack("/red 1")
        awaitWindowAtTheTop()
        tapIn(RED)
        awaitTaps("/red", 2)

        fetch.tap(fetch.described(R.string.floating_split))
        fetch.await("they share the screen") { tabs.split != null && tabs.floating == null }
        awaitBoth("one above the other") { red, blue -> red.bottom < blue.top }
        tapIn(RED)
        awaitTaps("/red", 3)
        tapIn(BLUE)
        awaitTaps("/blue", 2)
        tapIn(RED)
        awaitTaps("/red", 4)
        float()
        fetch.await("the other pane has the screen") { tabs.split == null && tabs.floating != null }
        awaitWindowAtTheTop()

        fetch.resizeDisplay(width = 1840, height = 2208, density = DENSITY)
        awaitBoth("unfolded it is at a side") { red, blue ->
            red.right < fetch.px(1000) && red.height() > fetch.px(1400) && blue.right > fetch.px(1700)
        }
        tapIn(RED)
        awaitTaps("/red", 5)
        fetch.tap(fetch.described(R.string.floating_other_side))
        awaitBoth("and at the other") { red, blue -> red.left > fetch.px(840) && blue.left < fetch.px(100) }
        tapIn(RED)
        awaitTaps("/red", 6)
        fetch.tapPage(0.2f, 0.5f)
        awaitTaps("/blue", 3)
        fetch.resizeDisplay(width = 1080, height = 2400, density = DENSITY)
        awaitWindowAtTheTop()

        fetch.tap(fetch.described(R.string.floating_expand))
        fetch.await("it has the screen") { find(RED)?.let { isAt(whole, it) } == true && find(BLUE) == null }
        assertNull(tabs.floating)
        tapIn(RED)
        awaitTaps("/red", 7)
        assertEquals("nothing loads again", listOf(1, 1), listOf("/red", "/blue").map { site.requestsFor(it).size })
    }

    /** A page that lost its surface on the way would be gone from a screenshot. */
    @Test
    fun aPageIsInSightAllTheWayIntoItsWindowAndOut() {
        openBlueThenRed()
        val whole = atRest(RED)
        fetch.alwaysShows("the page is in sight", {
            float()
            choose("/blue 0")
            awaitWindowAtTheTop()
        }) { it.find(RED) != null }
        fetch.alwaysShows("the page is in sight", {
            fetch.tap(fetch.described(R.string.floating_split))
            awaitBoth("it is in the upper pane") { red, blue -> red.bottom < blue.top }
        }) { it.find(RED) != null }
        fetch.alwaysShows("the page is in sight", {
            float()
            awaitWindowAtTheTop()
        }) { it.find(RED) != null }
        fetch.alwaysShows("the page is in sight", {
            fetch.tap(fetch.described(R.string.floating_expand))
            fetch.await("it has the screen") { find(RED)?.let { isAt(whole, it) } == true }
        }) { it.find(RED) != null }
    }

    /** From the finger's hand to its window it is one page, which neither moves nor loads as another comes up behind it. */
    @Test
    fun aPageDraggedToTheTopFloatsThereOverTheTabChosen() {
        openBlueThenRed()
        val whole = atRest(RED)
        fetch.alwaysShows("the page is in sight", { dragToTheTop(whole) }) { it.find(RED) != null }
        assertNull("nothing is among the tabs yet", tabs.floating)
        fetch.goBack()
        fetch.await("it has the screen again") { find(RED)?.let { isAt(whole, it) } == true }
        tapIn(RED)
        awaitTaps("/red", 1)

        dragToTheTop(whole)
        val window = atRest(RED)
        fetch.alwaysShows("the page stays where it is", {
            choose("/blue 0")
            awaitWindowAtTheTop()
        }) { screen ->
            screen
                .find(
                    RED,
                )?.let { abs(it.top - window.top) <= fetch.px(EDGE) && it.width() > window.width() * 0.9f } ==
                true
        }
        assertEquals("the one chosen has the focus", "/blue 0", fetch.page.title)
        tapIn(RED)
        awaitTaps("/red", 2)
        fetch.tapPage(0.5f, 0.75f)
        awaitTaps("/blue", 1)
        assertEquals("nothing loads again", listOf(1, 1), listOf("/red", "/blue").map { site.requestsFor(it).size })
    }

    @Test
    fun aPageDraggedToASideOfALargeScreenHasAPaneOrAWindowThere() {
        openBlueThenRed()
        fetch.resizeDisplay(width = 1840, height = 2208, density = DENSITY)
        assertGoesToTheRight(toPane = Offset(0.05f, 0.75f), toWindow = Offset(0.18f, 0.5f))
    }

    @Test
    fun soDoesOneOnAPhoneOnItsSide() {
        openBlueThenRed()
        fetch.resizeDisplay(width = 2400, height = 1080, density = DENSITY)
        assertGoesToTheRight(toPane = Offset(0.55f, 0.65f), toWindow = Offset(0.69f, 0.35f))
    }

    /** The finger's ways from the bar are shares of the screen, across and up. */
    private fun assertGoesToTheRight(
        toPane: Offset,
        toWindow: Offset,
    ) {
        val width = fetch.width
        // A window of a large screen begins a little left of the middle.
        val middle = width * 0.4f
        fetch.await("it fills the screen") { (find(RED)?.width() ?: 0) > width * 0.9f }
        val whole = atRest(RED)

        // A pane has half the page's shape. Less than that is a page that lost some of its width on the way, unless
        // the finger has it over the edge.
        fun isWhole(screen: Bitmap) =
            screen.find(RED)?.let {
                it.right >= width - fetch.px(EDGE) || it.width() * whole.height() > it.height() * whole.width() * 0.4f
            } == true

        fun carry(way: Offset) =
            fetch.dragUpFrom(fetch.labelled("localhost"), by = way.y, across = way.x) {
                fetch.await("the page is small in hand") { find(RED)?.let { it.width() < whole.width() / 2 } == true }
            }
        fetch.alwaysShows("the page is in sight, and all of it", {
            carry(toPane)
            fetch.await("it has the right half") {
                find(RED)?.let { it.left > middle && it.height() > whole.height() / 2 } ==
                    true
            }
            fetch.awaitShown(fetch.labelled(R.string.split_pick_title))
            fetch.tap(fetch.labelled("/blue 0"))
            awaitBoth("they share the screen") { red, blue -> blue.right < red.left && red.right > width * 0.9f }
            fetch.await("the switcher is gone") { !fetch.shows(fetch.labelled(R.string.split_pick_title)) }
        }, ::isWhole)
        assertEquals(
            "/red 0",
            tabs.split
                ?.secondId
                ?.let(tabs::find)
                ?.title,
        )
        assertEquals("the one chosen has the focus", "/blue 0", fetch.page.title)
        tapIn(BLUE)
        awaitTaps("/blue", 1)
        tapIn(RED)
        awaitTaps("/red", 1)
        InstrumentationRegistry.getInstrumentation().runOnMainSync { browser.exitSplit() }
        fetch.await("it has the screen again") { find(RED)?.let { isAt(whole, it) } == true }

        fetch.alwaysShows("the page is in sight, and all of it", {
            carry(toWindow)
            fetch.await("it is where its window will be") {
                find(RED)?.let { it.left > middle && it.height() > whole.height() / 2 } == true
            }
            choose("/blue 1")
            awaitBoth("it floats at the right") { red, blue -> red.left > middle && blue.left < width / 10 }
            fetch.await("the switcher is gone") { !fetch.shows(fetch.labelled(R.string.floating_pick_title)) }
        }, ::isWhole)
        assertEquals(
            "/red 1",
            tabs.floating
                ?.tabId
                ?.let(tabs::find)
                ?.title,
        )
        tapIn(RED)
        awaitTaps("/red", 2)
        assertEquals("nothing loads again", listOf(1, 1), listOf("/red", "/blue").map { site.requestsFor(it).size })
    }

    /** The other account's page opens as a tab, and tells the one in the window who the user is. */
    @Test
    fun aSignInFromTheWindowReturnsToIt() {
        val account = site.url("/account").replace("localhost", "127.0.0.1")
        site.page(
            "/account",
            "Account",
            "<button class='all' onclick=\"opener.postMessage('ada', '*'); window.close()\">Go on</button>",
            BUTTON,
        )
        fetch.open(page("/blue", "#0000FF"))
        fetch.open(
            site.page(
                "/",
                "Signed out",
                "<button class='all' onclick=\"window.open('$account')\">Sign in</button>" +
                    "<script>addEventListener('message', ({ data }) => { document.title = 'Hello ' + data })</script>",
                BUTTON,
            ),
        )
        val opener = tabs.activeTabId
        float()
        choose("/blue 0")
        val before = tabs.tabs.map { it.id }
        fetch.awaitShown(fetch.described(R.string.floating_park))
        fetch.tapPage(0.5f, 0.2f)
        fetch.awaitPage(account)
        assertEquals("the page that asks still floats", opener, tabs.floating?.tabId)
        // Below the window, where the account's page is.
        fetch.tapPage(0.5f, 0.7f)
        fetch.await("the page has heard who it is") {
            browser.floatingSession.value
                ?.state
                ?.value
                ?.title == "Hello ada"
        }
        fetch.await("the window that asked has gone") { tabs.tabs.map { it.id } == before }
        assertNotNull(tabs.floating)
        assertEquals("nothing loads again", 1, site.requestsFor("/").size)
    }

    /** Its page has one surface in the preview and another in the window, with a picture over the change. */
    @Test
    fun aPreviewTurnsIntoTheWindowAndBackIntoOneFromItsPill() {
        page("/red", "#FF0000")
        fetch.open(
            site.page(
                "/blue",
                "/blue 0",
                "<a class='all' href='/red'>/red</a>",
                style = "html { background: #0000FF } .all { position: fixed; inset: 0; color: #0000FF }",
            ),
        )
        fetch.previewLinks(site, LinkPreviewMode.AllLinks)
        fetch.tapPage(0.5f, 0.3f)
        fetch.awaitPageShows(RED)
        val preview = checkNotNull(browser.peek.value).session
        fetch.alwaysShows("the page is in sight", {
            fetch.tap(fetch.described(R.string.floating_open))
            awaitWindowAtTheTop()
        }) { it.find(RED) != null }
        assertSame(preview, browser.floatingSession.value)
        tapIn(RED)
        awaitTaps("/red", 1)

        // One opened from the page under the window takes its place, from the pill it waits in.
        fetch.tapPage(0.5f, 0.75f)
        fetch.await("another preview is open") { browser.peek.value != null }
        val second = checkNotNull(browser.peek.value).session
        fetch.tap(fetch.described(R.string.peek_park))
        val pill = fetch.described(R.string.peek_parked, "localhost")
        fetch.awaitShown(pill)
        val float = fetch.labelled(R.string.floating_open)
        fetch.atRest(pill).let {
            fetch.holdPage(it.exactCenterX() / fetch.width, it.exactCenterY() / fetch.height, float)
        }
        fetch.tap(float)
        fetch.await("the parked page floats") { browser.floatingSession.value === second }
        awaitWindowAtTheTop()
        tapIn(RED)
        awaitTaps("/red", 1)
        assertEquals("each loaded once", 2, site.requestsFor("/red").size)
        assertEquals("the first is a tab again", 3, tabs.tabs.size)
    }

    private fun openBlueThenRed() {
        fetch.open(page("/blue", "#0000FF"))
        fetch.open(page("/red", "#FF0000"))
        fetch.await("the page is drawn") { (find(RED)?.height() ?: 0) > fetch.height * 0.7f }
    }

    private fun float() {
        fetch.tap(fetch.described(R.string.bar_menu))
        fetch.tap(fetch.labelled(R.string.floating_window_short))
    }

    /** On a phone the tab behind a page that filled the screen is chosen. */
    private fun choose(title: String) {
        fetch.awaitShown(fetch.labelled(R.string.floating_pick_title))
        fetch.tap(fetch.labelled(title))
        fetch.await("it floats") { tabs.floating != null }
    }

    /** Not before the page is in hand as the window's, which it never is of a finger as fast as this one, before it rests. */
    private fun dragToTheTop(whole: Rect) {
        fetch.dragUpFrom(fetch.labelled("localhost"), by = 0.72f) {
            fetch.await("the page is small in hand") { find(RED)?.let { it.width() < whole.width() * 2 / 5 } == true }
        }
        fetch.awaitShown(fetch.labelled(R.string.floating_pick_title))
    }

    private fun bringBack(title: String) {
        val window = fetch.string(R.string.floating_tab, title)
        fetch.tap(fetch.described(R.string.library_parked, window))
    }

    private fun awaitWindowAtTheTop() =
        awaitBoth("it is in a window at the top") { red, blue ->
            // The other page fills the screen under it, up to the top: in split view it would not.
            red.bottom < fetch.height * 0.6f && blue.top < red.top && blue.bottom > fetch.height * 0.8f
        }

    /** A page all in [color], whose title is its path and how often it was tapped. */
    private fun page(
        path: String,
        color: String,
    ): String =
        site.page(
            path,
            "$path 0",
            // With nothing but its color in sight, the engine never says that it has painted.
            "<p>$path</p><script>let taps = 0; addEventListener('click', () => { document.title = '$path ' + ++taps })</script>",
            style = "html { background: $color; height: 100% }",
        )

    /** Where the page is once it has come to rest. */
    private fun atRest(color: Int): Rect {
        var last: Rect? = null
        fetch.await("the page is in its place") {
            val before = last
            last = find(color)
            last != null && last == before
        }
        return checkNotNull(last)
    }

    private fun isAt(
        place: Rect,
        now: Rect,
    ): Boolean =
        listOf(now.left - place.left, now.top - place.top, now.right - place.right, now.bottom - place.bottom)
            .all { abs(it) <= fetch.px(EDGE) }

    private fun tapIn(color: Int) {
        val at = atRest(color)
        fetch.tapPage(at.exactCenterX() / fetch.width, (at.top + at.height() * 0.4f) / fetch.height)
    }

    private fun awaitTaps(
        path: String,
        count: Int,
    ) = fetch.await("$path was tapped $count times") {
        // The tap gives its page the focus, so it is the active tab's.
        fetch.page.title == "$path $count"
    }

    private fun awaitBoth(
        what: String,
        isSo: (red: Rect, blue: Rect) -> Boolean,
    ) = fetch.await(what) {
        val screen = screen()
        val (red, blue) = screen.find(RED) to screen.find(BLUE)
        red != null && blue != null && isSo(red, blue)
    }

    private fun find(color: Int): Rect? = screen().find(color)

    private fun screen(): Bitmap = fetch.screenshot().copy(Bitmap.Config.ARGB_8888, false)

    /** Where [color] is on the display. */
    private fun Bitmap.find(color: Int): Rect? {
        val row = IntArray(width)
        var found: Rect? = null
        for (y in 0 until height step fetch.px(4)) {
            getPixels(row, 0, width, 0, y, width, 1)
            for (x in 0 until width step fetch.px(8)) {
                if (row[x].isCloseTo(color)) found = found?.apply { union(x, y) } ?: Rect(x, y, x, y)
            }
        }
        return found
    }

    private fun Int.isCloseTo(other: Int): Boolean =
        abs(Color.red(this) - Color.red(other)) < 16 && abs(Color.green(this) - Color.green(other)) < 16 &&
            abs(Color.blue(this) - Color.blue(other)) < 16

    private companion object {
        const val DENSITY = 420

        /** In a phone's pixels, of which only every eighth is looked at. */
        const val EDGE = 16
        const val RED = 0xFFFF0000.toInt()
        const val BLUE = 0xFF0000FF.toInt()
        const val BUTTON = ".all { position: fixed; inset: 0; width: 100%; height: 100%; border: 0; font-size: 32px }"
    }
}
