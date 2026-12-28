package org.iloni.fetch.e2e

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.iloni.fetch.R
import org.iloni.fetch.browser.SplitPair
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * Two live pages on a phone, one above the other (spec: Split view). Each has a color of its own, so where it is on the
 * display is read from there, and counts its taps in its title, which it loses should it ever load again.
 */
@RunWith(AndroidJUnit4::class)
class SplitViewTest {
    private val site = FixtureSite()
    private val fetch = FetchDriver()
    private val browser get() = fetch.container.browser

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(site).around(fetch)

    @Test
    fun twoPagesStayLiveWhileTheyAreSwappedResizedFoldedAndLeft() {
        openLinkBelow()
        val (upper, lower) = checkNotNull(pair())
        awaitOrder("the link's page is below", RED, BLUE) { a, b -> a.bottom < b.top }
        val even = checkNotNull(find(RED))
        tapIn(BLUE)
        awaitTaps("/blue", 1)
        tapIn(RED)
        awaitTaps("/red", 1)

        fetch.tap(divider)
        fetch.tap(fetch.described(R.string.split_swap_down))
        awaitOrder("they changed places", BLUE, RED) { a, b -> a.bottom < b.top }
        assertEquals(SplitPair(lower, upper), pair())

        val lowerHeight = height(RED)
        fetch.dragDownFrom(divider, 0.12f)
        fetch.await("the upper page has more room") { height(BLUE) > even.height() + fetch.height * 0.08f }
        fetch.await("and the lower one less") { height(RED) < lowerHeight - fetch.height * 0.08f }
        // Laid out anew at that size, each page has its taps where they are seen.
        tapIn(BLUE)
        awaitTaps("/blue", 2)

        fetch.resizeDisplay(width = 1840, height = 2208, density = DENSITY)
        awaitOrder("unfolded, they are side by side", BLUE, RED) { a, b -> a.right < b.left }
        tapIn(RED)
        awaitTaps("/red", 2)
        fetch.resizeDisplay(width = 1080, height = 2400, density = DENSITY)
        awaitOrder("and folded, above each other again", BLUE, RED) { a, b -> a.bottom < b.top }
        tapIn(RED)
        awaitTaps("/red", 3)

        fetch.tap(divider)
        fetch.tap(fetch.described(R.string.split_exit))
        fetch.await("the focused page has the screen") { find(BLUE) == null && height(RED) > fetch.height * 0.7f }
        tapIn(RED)
        awaitTaps("/red", 4)
        assertNothingLoadedAgain()
    }

    @Test
    fun aDividerPushedDownBehindTheBarLeavesTheUpperPage() {
        openLinkBelow()
        awaitOrder("the link's page is below", RED, BLUE) { a, b -> a.bottom < b.top }
        fetch.dragDownFrom(divider, 0.44f)
        fetch.await("the upper page has the screen") { find(BLUE) == null && height(RED) > fetch.height * 0.7f }
        assertEquals(null, pair())
        tapIn(RED)
        awaitTaps("/red", 1)
        assertNothingLoadedAgain()
    }

    /**
     * The engine frees the memory of a page ten seconds after it went out of sight. Another that was on screen and had not
     * changed since lost what it had drawn as well, and was black from its new size until it was laid out again (FET-186).
     */
    @Test
    fun aPageThatWasStillForAWhileIsNotBlackAsTheSplitViewOpens() {
        fun open(url: String): String {
            fetch.open(url)
            return checkNotNull(browser.tabs.value.activeTabId)
        }
        val below = open(page("/blue", "#0000FF"))
        // One after the other, as the pages that shared their drawing with a third were every other one.
        val green = open(page("/green", "#00FF00"))
        val yellow = open(page("/yellow", "#FFFF00"))
        // Slow to lay out, so that no screenshot can miss what is there until then.
        val slow =
            "<script>addEventListener('resize', () => { const end = Date.now() + 1500; while (Date.now() < end); })</script>"
        val still = open(page("/red", "#FF0000", slow))
        for ((id, color) in listOf(green to GREEN, yellow to YELLOW, still to RED)) {
            onMain { browser.selectTab(id) }
            fetch.awaitPageShows(color)
        }
        fetch.staysTrue("the page is still", HIDDEN_PAGE_KEEPS_MEMORY_MS) { fetch.pageShows(RED) }

        fetch.alwaysShows("the page is in sight", { split(still, below) }) { it.find(RED) != null }
    }

    /** Both are live all the way: a page that lost its surface, or its picture, would be gone from a screenshot. */
    @Test
    fun aSwipeUpTakesBothPagesIntoTheSwitcherAndTheyComeBackLive() {
        openLinkBelow()
        awaitOrder("the link's page is below", RED, BLUE) { a, b -> a.bottom < b.top }
        tapIn(BLUE)
        awaitTaps("/blue", 1)
        tapIn(RED)
        awaitTaps("/red", 1)
        val (upper, lower) = atRest(RED) to atRest(BLUE)
        // Until its first picture is taken, at the latest here, a tab's card has a stand-in.
        fetch.tap(fetch.described(fetch.plural(R.plurals.bar_tab_count, 2)))
        fetch.awaitShown(fetch.described(R.string.tabs_done))
        fetch.await("both cards have a picture") { find(RED) != null && find(BLUE) != null }
        fetch.goBack()
        fetch.await("both are in place") {
            !fetch.shows(fetch.described(R.string.tabs_done)) && isAt(upper, RED) && isAt(lower, BLUE)
        }

        bothInSight {
            fetch.dragUpFrom(fetch.labelled("localhost"), by = 0.06f) {
                awaitOrder("both follow the finger", RED, BLUE) { a, b ->
                    a.width() < upper.width() * 0.95f && b.width() < lower.width() * 0.95f && a.bottom < b.top
                }
            }
            fetch.await("let go early, both are back in place") { isAt(upper, RED) && isAt(lower, BLUE) }
        }
        tapIn(RED)
        awaitTaps("/red", 2)

        bothInSight {
            fetch.dragUpFrom(fetch.labelled("localhost"), by = 0.2f) {
                fetch.await("both follow the finger") { height(BLUE) in 1 until lower.height() * 8 / 10 }
            }
            fetch.awaitShown(fetch.described(R.string.tabs_done))
            fetch.tap(fetch.labelled("/blue 1"))
            fetch.await("one picked, both are back in place") { isAt(upper, RED) && isAt(lower, BLUE) }
        }
        tapIn(BLUE)
        awaitTaps("/blue", 2)

        fetch.resizeDisplay(width = 1840, height = 2208, density = DENSITY)
        awaitOrder("unfolded, they are side by side", RED, BLUE) { a, b -> a.right < b.left }
        val width = atRest(RED).width()
        bothInSight {
            fetch.dragUpFrom(fetch.labelled("localhost"), by = 0.2f) {
                awaitOrder("side by side in hand, too", RED, BLUE) { a, b ->
                    a.right < b.left &&
                        a.width() < width * 0.9f
                }
            }
            fetch.awaitShown(fetch.described(R.string.tabs_done))
            fetch.goBack()
            fetch.await("back from the switcher") { !fetch.shows(fetch.described(R.string.tabs_done)) }
        }
        tapIn(RED)
        awaitTaps("/red", 3)

        // No card shows all of its picture there.
        fetch.resizeDisplay(width = 2400, height = 1080, density = DENSITY)
        // As they were unfolded, too, so not before they fill the wider screen.
        awaitOrder("on its side, they are side by side", RED, BLUE) { a, b ->
            a.right < b.left &&
                b.right > fetch.px(2300)
        }
        val (left, right) = atRest(RED) to atRest(BLUE)
        bothInSight {
            fetch.dragUpFrom(fetch.labelled("localhost"), by = 0.3f) {
                awaitOrder("in hand on its side, too", RED, BLUE) { a, b ->
                    a.right < b.left && a.width() < left.width() * 0.9f && b.width() < right.width() * 0.9f
                }
            }
            fetch.awaitShown(fetch.described(R.string.tabs_done))
            fetch.goBack()
            fetch.await("both are back in place on its side") { isAt(left, RED) && isAt(right, BLUE) }
        }
        tapIn(BLUE)
        awaitTaps("/blue", 3)
        assertNothingLoadedAgain()
    }

    /** The page stays live on its way: cut off, with the cards beside it, and with another page under it. */
    @Test
    fun aPageDraggedIntoTheUpperHalfStaysThereForAnotherToBeChosen() {
        openBlueThenRed()
        val whole = atRest(RED)
        fetch.alwaysShows("the page is in sight", {
            dragIntoTheUpperHalf(whole)
            fetch.awaitShown(fetch.labelled(R.string.split_pick_title))
            fetch.await("it has the upper half") { isUpperHalf(find(RED), whole) }
        }) { it.find(RED) != null }
        assertEquals("nothing is among the tabs yet", null, pair())

        fetch.goBack()
        fetch.await("it has the screen again") { isAt(whole, RED) }
        tapIn(RED)
        awaitTaps("/red", 1)

        dragIntoTheUpperHalf(whole)
        fetch.awaitShown(fetch.labelled(R.string.split_pick_title))
        val upper = atRest(RED)
        fetch.alwaysShows("the page above stays", {
            fetch.tap(fetch.labelled("/blue 0"))
            awaitOrder("the one chosen is below", RED, BLUE) { a, b ->
                a.bottom < b.top &&
                    b.width() > whole.width() * 0.9f
            }
        }) { screen -> screen.find(RED)?.let { it.height() > upper.height() * 0.9f } == true }
        tapIn(BLUE)
        awaitTaps("/blue", 1)
        tapIn(RED)
        awaitTaps("/red", 2)
        assertNothingLoadedAgain()
    }

    @Test
    fun theMenuOpensAndEndsASplitView() {
        openBlueThenRed()
        val whole = atRest(RED)
        fetch.tap(fetch.described(R.string.bar_menu))
        fetch.tap(fetch.labelled(R.string.split_menu))
        fetch.awaitShown(fetch.labelled(R.string.split_pick_title))
        fetch.await("the page has the upper half") { isUpperHalf(find(RED), whole) }
        fetch.tap(fetch.described(R.string.split_pick_page))
        fetch.await("a tap on it brings it back") { isAt(whole, RED) }

        fetch.tap(fetch.described(R.string.bar_menu))
        fetch.tap(fetch.labelled(R.string.split_menu))
        fetch.awaitShown(fetch.labelled(R.string.split_pick_title))
        // Only the two halves change places, and a page is laid out for its own.
        fetch.resizeDisplay(width = 2400, height = 1080, density = DENSITY)
        fetch.await("on its side it has the left half") {
            find(RED)?.let { it.right < fetch.px(1300) && it.height() > fetch.px(700) } == true
        }
        fetch.tap(fetch.labelled("/blue 0"))
        awaitOrder("the one chosen is beside it", RED, BLUE) { a, b -> a.right < b.left && b.right > fetch.px(2300) }
        tapIn(RED)
        awaitTaps("/red", 1)
        tapIn(BLUE)
        awaitTaps("/blue", 1)
        fetch.resizeDisplay(width = 1080, height = 2400, density = DENSITY)
        awaitOrder("upright again", RED, BLUE) { a, b -> a.bottom < b.top }

        fetch.tap(fetch.described(R.string.bar_menu))
        fetch.tap(fetch.labelled(R.string.split_exit_short))
        fetch.await("the focused page has the screen") { find(RED) == null && height(BLUE) > fetch.height * 0.7f }
        assertNothingLoadedAgain()
    }

    /** Not before the half has the page, which it never has of a finger as fast as this one, before it rests. */
    private fun dragIntoTheUpperHalf(whole: Rect) =
        fetch.dragUpFrom(fetch.labelled("localhost"), by = 0.5f) {
            fetch.await("the page is small in hand") { find(RED)?.let { it.width() < whole.width() * 2 / 5 } == true }
        }

    private fun openBlueThenRed() {
        fetch.open(page("/blue", "#0000FF"))
        fetch.open(page("/red", "#FF0000"))
        val banner = fetch.described(R.string.adblock_dismiss)
        if (fetch.shows(banner)) fetch.tap(banner)
        fetch.await("the banner is gone") { !fetch.shows(banner) }
        fetch.await("the page is drawn") { height(RED) > fetch.height * 0.7f }
    }

    private fun isUpperHalf(
        now: Rect?,
        whole: Rect,
    ): Boolean =
        now != null && now.top < whole.top + fetch.height * 0.05f &&
            now.height() in whole.height() * 3 / 10..whole.height() * 6 / 10

    private fun split(
        first: String,
        second: String,
    ) {
        onMain { browser.openPair(first, second) }
        awaitOrder("the pages are one above the other", RED, BLUE) { a, b -> a.bottom < b.top }
    }

    private fun onMain(action: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(action)

    private fun bothInSight(action: () -> Unit) =
        fetch.alwaysShows("both pages are in sight", action) { it.find(RED) != null && it.find(BLUE) != null }

    /** Holds the link on a page and opens it in split view, as on any phone. A tap on the link goes nowhere. */
    private fun openLinkBelow() {
        page("/blue", "#0000FF")
        fetch.open(page("/red", "#FF0000", "<a href='/blue' onclick='event.preventDefault()'>Blue</a>"))
        val split = fetch.labelled(R.string.link_open_split)
        fetch.holdPage(0.5f, 0.35f, split)
        fetch.tap(split)
        fetch.await("both pages are drawn") {
            pair() != null && browser.pairedSession.value
                ?.surfacePainted
                ?.value == true
        }
    }

    private val divider get() = fetch.described(R.string.split_divider)

    private fun pair(): SplitPair? = browser.tabs.value.split

    /** A page all in [color], whose title is its path and how often it was tapped. */
    private fun page(
        path: String,
        color: String,
        body: String = "",
    ): String =
        site.page(
            path,
            "$path 0",
            // With nothing but its color in sight, the engine never says that it has painted.
            "<p>$path</p>$body<script>let taps = 0; addEventListener('click', () => { document.title = '$path ' + ++taps })</script>",
            style = "html { background: $color; height: 100% } a { position: fixed; inset: 0; opacity: 0 }",
        )

    /** Where the page is once it has come to rest: a pane on its way is not where it was seen. */
    private fun atRest(color: Int): Rect {
        var last: Rect? = null
        fetch.await("the page is in its place") {
            val before = last
            last = find(color)
            last != null && last == before
        }
        return checkNotNull(last)
    }

    /** Within what the ring of a pane that gains or loses the focus covers of its edge. */
    private fun isAt(
        place: Rect,
        color: Int,
    ): Boolean {
        val now = find(color) ?: return false
        return listOf(now.left - place.left, now.top - place.top, now.right - place.right, now.bottom - place.bottom)
            .all { abs(it) <= fetch.px(EDGE) }
    }

    private fun tapIn(color: Int) {
        val at = atRest(color)
        fetch.tapPage(at.exactCenterX() / fetch.width, (at.top + at.height() * 0.4f) / fetch.height)
    }

    private fun awaitTaps(
        path: String,
        count: Int,
    ) = fetch.await("$path was tapped $count times") {
        // The tap gives its pane the focus, so the page is the active tab's.
        fetch.page.title == "$path $count"
    }

    private fun assertNothingLoadedAgain() =
        assertEquals(listOf(1, 1), listOf("/red", "/blue").map { site.requestsFor(it).size })

    private fun awaitOrder(
        what: String,
        first: Int,
        second: Int,
        isSo: (Rect, Rect) -> Boolean,
    ) = fetch.await(what) {
        val screen = screen()
        val (a, b) = screen.find(first) to screen.find(second)
        a != null && b != null && isSo(a, b)
    }

    private fun height(color: Int): Int = find(color)?.height() ?: 0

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
        // A card under a finger is a shade darker for a moment, by 23.
        abs(Color.red(this) - Color.red(other)) < 32 && abs(Color.green(this) - Color.green(other)) < 32 &&
            abs(Color.blue(this) - Color.blue(other)) < 32

    private companion object {
        const val DENSITY = 420

        /** In a phone's pixels, of which only every eighth is looked at. */
        const val EDGE = 16
        const val RED = 0xFFFF0000.toInt()
        const val BLUE = 0xFF0000FF.toInt()
        const val GREEN = 0xFF00FF00.toInt()
        const val YELLOW = 0xFFFFFF00.toInt()

        /** Ten seconds in GeckoView (`NOTIFY_MEMORY_PRESSURE_DELAY_MS`), and some for the engine to do it. */
        const val HIDDEN_PAGE_KEEPS_MEMORY_MS = 12_000L
    }
}
