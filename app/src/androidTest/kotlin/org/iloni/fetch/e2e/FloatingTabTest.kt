package org.iloni.fetch.e2e

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.iloni.fetch.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
            red.right < 1000 && red.height() > 1400 &&
                blue.right > 1700
        }
        tapIn(RED)
        awaitTaps("/red", 5)
        fetch.tap(fetch.described(R.string.floating_other_side))
        awaitBoth("and at the other") { red, blue -> red.left > 840 && blue.left < 100 }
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
            screen.find(RED)?.let { abs(it.top - window.top) <= EDGE && it.width() > window.width() * 0.9f } ==
                true
        }
        assertEquals("the one chosen has the focus", "/blue 0", fetch.page.title)
        tapIn(RED)
        awaitTaps("/red", 2)
        fetch.tapPage(0.5f, 0.75f)
        awaitTaps("/blue", 1)
        assertEquals("nothing loads again", listOf(1, 1), listOf("/red", "/blue").map { site.requestsFor(it).size })
    }

    /** Unfolded it goes to a side, where the tab shown last comes up beside or behind it by itself. */
    @Test
    fun aPageDraggedToASideOfALargeScreenHasAPaneOrAWindowThere() {
        openBlueThenRed()
        fetch.resizeDisplay(width = 1840, height = 2208, density = DENSITY)
        fetch.await("it fills the larger screen") { (find(RED)?.width() ?: 0) > 1700 }
        val whole = atRest(RED)

        fun carry(
            up: Float,
            across: Float,
        ) = fetch.dragUpFrom(fetch.labelled("localhost"), by = up, across = across) {
            fetch.await("the page is small in hand") { find(RED)?.let { it.width() < whole.width() / 2 } == true }
        }
        fetch.alwaysShows("the page is in sight", {
            carry(up = 0.75f, across = 0.05f)
            awaitBoth("it has the right pane") { red, blue -> blue.right < red.left && red.right > 1700 }
        }) { it.find(RED) != null }
        assertEquals(
            "/red 0",
            tabs.split
                ?.secondId
                ?.let(tabs::find)
                ?.title,
        )
        tapIn(BLUE)
        awaitTaps("/blue", 1)
        tapIn(RED)
        awaitTaps("/red", 1)
        InstrumentationRegistry.getInstrumentation().runOnMainSync { browser.exitSplit() }
        fetch.await("it has the screen again") { find(RED)?.let { isAt(whole, it) } == true }

        fetch.alwaysShows("the page is in sight", {
            carry(up = 0.5f, across = 0.18f)
            awaitBoth("it floats at the right") { red, blue -> red.left > 840 && blue.left < 100 }
        }) { it.find(RED) != null }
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
            .all { abs(it) <= EDGE }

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
        for (y in 0 until height step 4) {
            getPixels(row, 0, width, 0, y, width, 1)
            for (x in 0 until width step 8) {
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

        /** In pixels, of which only every eighth is looked at. */
        const val EDGE = 16
        const val RED = 0xFFFF0000.toInt()
        const val BLUE = 0xFF0000FF.toInt()
        const val BUTTON = ".all { position: fixed; inset: 0; width: 100%; height: 100%; border: 0; font-size: 32px }"
    }
}
