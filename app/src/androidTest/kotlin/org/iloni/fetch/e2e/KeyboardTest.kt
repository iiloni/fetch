package org.iloni.fetch.e2e

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.inspector.WindowInspector
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.iloni.fetch.R
import org.iloni.fetch.browser.SplitSlot
import org.iloni.fetch.core.data.settings.LinkPreviewMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * Every page on screen makes room for the keyboard, which only the real engine and a real keyboard show. The
 * pages tell the site how they are laid out ([layout]), and where the field is, is read from the display.
 */
@RunWith(AndroidJUnit4::class)
class KeyboardTest {
    private val site = FixtureSite()
    private val fetch = FetchDriver()
    private val scrollLog = ScrollLog(site, fetch)
    private val browser get() = fetch.container.browser

    /** Two panes are one above the other. */
    private var isStacked = false

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(site).around(scrollLog).around(fetch)

    /** The emulator has a hardware keyboard, beside which Android shows none on the screen unless told to. */
    @Before
    fun showTheKeyboard() {
        fetch.shell("settings put secure show_ime_with_hard_keyboard 1")
    }

    @After
    fun showItNoMore() {
        fetch.shell("settings put secure show_ime_with_hard_keyboard 0")
    }

    @Test
    fun aFieldAtTheFootOfALongPageIsAboveTheKeyboard() {
        fetch.open(page("/"))
        val before = typeIn("/")
        val typing = layout("/")
        assertEquals("the page keeps its layout: $typing", before.getValue("client"), typing["client"])
        assertTrue(
            "it is not resized all the way: $before, $typing",
            typing.number("resizes") - before.number("resizes") <= 3,
        )

        closeKeyboard("/", before)
    }

    @Test
    fun aTabOpenedAfterAnotherMakesRoomToo() {
        fetch.open(site.page("/other", "Other", "Another tab"))
        fetch.open(page("/"))
        typeIn("/")
    }

    @Test
    fun aPageMakesRoomAfterOthersHaveLeft() {
        val url = page("/", body = LINK)
        fetch.open(url)
        fetch.open(site.page("/other", "Other", "Another tab"))
        val other = activeTab()
        onMain { browser.closeTab(other) }
        fetch.awaitPage(url)
        closeKeyboard("/", typeIn("/"))

        page("/form")
        fetch.previewLinks(site, LinkPreviewMode.AllLinks)
        fieldAtRest()
        fetch.tapPage(0.5f, 0.1f)
        fetch.awaitShown(fetch.described(R.string.peek_close))
        fetch.tap(fetch.described(R.string.peek_close))
        fetch.await("the preview is gone") {
            browser.peek.value == null &&
                !fetch.shows(fetch.described(R.string.peek_close))
        }
        typeIn("/")
    }

    @Test
    fun bothPanesOfASplitViewMakeRoom() {
        fetch.open(page("/left"))
        val left = activeTab()
        fetch.open(page("/right"))
        unfold()
        onMain { check(browser.openInSplit(left, SplitSlot.First)) }
        fetch.await("both panes are there") { browser.pairedSession.value != null }
        for ((path, side) in listOf(
            "/right" to SplitSlot.Second,
            "/left" to SplitSlot.First,
            "/right" to SplitSlot.Second,
        )) {
            closeKeyboard(path, typeIn(path, side), side)
        }
    }

    @Test
    fun theLowerOfTwoPanesRisesForItsFieldAndTheUpperOneStaysAsItIs() {
        fetch.open(page("/lower", staysAtItsFoot = true))
        val lower = activeTab()
        fetch.open(page("/upper", staysAtItsFoot = true))
        val upper = activeTab()
        onMain { check(browser.openPair(upper, lower)) }
        isStacked = true
        val field = fieldAtRest(SplitSlot.First)
        fieldAtRest(SplitSlot.Second)
        val untouched = layout("/upper")

        // Raised, it begins at about 0.35 of the display, a little more or less with the system's navigation inset.
        val before = typeIn("/lower", SplitSlot.Second, top = 0.4f)
        assertEquals("the page above is only covered", untouched, layout("/upper"))
        assertEquals("and its field still in sight", field, find(MAGENTA, SplitSlot.First))
        // Down again, it begins a little above the middle.
        closeKeyboard("/lower", before, SplitSlot.Second, top = 0.5f)

        awaitKeyboard("/upper", SplitSlot.First) { field }
        fetch.await("the upper field has the focus") { layout("/upper")["focus"] == "true" }
        fetch.staysTrue("nothing moves for a field above the keyboard", 2_000) {
            find(MAGENTA, SplitSlot.First) == field
        }
        val size = listOf("client", "visual", "scroll")
        assertEquals(size.map(untouched::get), size.map(layout("/upper")::get))
    }

    /** On a short display, where as tall as it gets the window goes on behind the keyboard. */
    @Test
    fun aFloatingTabMakesRoomAndKeepsItsRowInSight() {
        fetch.open(site.page("/other", "Other", "Another tab"))
        fetch.open(page("/", foot = 60, staysAtItsFoot = true))
        fetch.resizeDisplay(width = 1080, height = 1800, density = DENSITY)
        val floating = activeTab()
        fetch.tap(fetch.described(R.string.bar_menu))
        fetch.tap(fetch.labelled(R.string.floating_window_short))
        fetch.awaitShown(fetch.labelled(R.string.floating_pick_title))
        fetch.tap(fetch.labelled("Other"))
        fetch.await("it floats") {
            browser.tabs.value.floating
                ?.tabId == floating
        }
        val park = fetch.described(R.string.floating_park)
        fetch.awaitShown(park)
        // Its row is named after the site, with the line that resizes it in the middle.
        fetch.dragDownFrom(fetch.described("localhost"), 0.3f)
        val foot = fetch.atRest(park).bottom
        val before = typeIn("/", isHidden = false)
        assertTrue("the keyboard would have hidden the row: $foot", foot > keyboardTop())
        assertEquals(
            "it still floats",
            floating,
            browser.tabs.value.floating
                ?.tabId,
        )
        fetch.await("the row stands on the keyboard") { fetch.atRest(park).bottom <= keyboardTop() }
        closeKeyboard("/", before)
        assertEquals(
            false,
            browser.tabs.value.floating
                ?.isParked,
        )
    }

    @Test
    fun aPreviewMakesRoom() {
        // Nearer to its foot, which nothing covers there.
        page("/form", foot = 100)
        fetch.open(site.page("/", "First", LINK))
        fetch.previewLinks(site, LinkPreviewMode.AllLinks)
        fetch.tapPage(0.5f, 0.1f)
        fetch.awaitShown(fetch.described(R.string.peek_close))
        typeIn("/form", top = 0.3f)
        assertEquals(
            "the preview is still there",
            "/form",
            browser.peek.value
                ?.session
                ?.state
                ?.value
                ?.title,
        )
    }

    @Test
    fun aPreviewParkedWhileTypingTakesTheKeyboardAlongAndComesBackWithItsRoom() {
        page("/form", foot = 100)
        fetch.open(site.page("/", "First", LINK))
        fetch.previewLinks(site, LinkPreviewMode.AllLinks)
        fetch.tapPage(0.5f, 0.1f)
        fetch.awaitShown(fetch.described(R.string.peek_close))
        typeIn("/form", top = 0.3f)
        fetch.tap(fetch.described(R.string.peek_park))
        fetch.await("the keyboard is gone") { keyboardHeight() == 0 }
        val pill = fetch.described(R.string.peek_parked, "localhost")
        fetch.awaitShown(pill)
        fetch.tap(pill)
        fetch.awaitShown(fetch.described(R.string.peek_close))
        // Whether or not the keyboard is back with it.
        awaitRoom("/form", null, top = 0.3f)
    }

    @Test
    fun aPreviewClosedWhileTypingTakesTheKeyboardAlong() {
        page("/form", foot = 100)
        fetch.open(site.page("/", "First", LINK))
        fetch.previewLinks(site, LinkPreviewMode.AllLinks)
        val close = fetch.described(R.string.peek_close)
        val menu = fetch.described(R.string.bar_menu)
        val tab = activeTab()
        val ways =
            listOf<Pair<String, () -> Unit>>(
                "its button" to { fetch.tap(close) },
                "the page under it going" to { onMain { browser.closePeek() } },
            )
        for ((way, end) in ways) {
            fetch.tapPage(0.5f, 0.1f)
            fetch.awaitShown(close)
            typeIn("/form", top = 0.3f)
            end()
            fetch.await("the keyboard is gone with $way") { keyboardHeight() == 0 }
            fetch.await("the preview is gone") { browser.peek.value == null && !fetch.shows(close) }
            fetch.awaitShown(menu)
            fetch.staysTrue("the keyboard stays away", 2_000) { keyboardHeight() == 0 }
            assertEquals(tab, activeTab())
        }
    }

    @Test
    fun aPreviewExpandedWhileTypingKeepsItsKeyboard() {
        page("/form", foot = 100)
        fetch.open(site.page("/", "First", LINK))
        fetch.previewLinks(site, LinkPreviewMode.AllLinks)
        val tab = activeTab()
        fetch.tapPage(0.5f, 0.1f)
        fetch.awaitShown(fetch.described(R.string.peek_close))
        typeIn("/form", top = 0.3f)
        fetch.tap(fetch.described(R.string.peek_new_tab))
        fetch.await("it is a tab") { activeTab() != tab && !fetch.shows(fetch.described(R.string.peek_close)) }
        fetch.staysTrue("the keyboard is still up", 2_000) { keyboardHeight() > 0 }
    }

    @Test
    fun aPageThatAsksForItIsResizedAndItsBarStandsOnTheKeyboard() {
        fetch.open(site.page("/other", "Other", "Another tab"))
        fetch.open(page("/", widget = "resizes-content"))
        val before = typeIn("/")
        telling("/") {
            fetch.await("its bar stands on the keyboard", 15_000) {
                abs((find(CYAN)?.bottom ?: 0) - keyboardTop()) <= fetch.px(6)
            }
        }
        assertTrue("it is laid out anew", layout("/").number("client") < before.number("client"))
    }

    @Test
    fun theKeyboardStaysOutOfTheWayOverAFold() {
        fetch.open(page("/"))
        typeIn("/")
        unfold()
        awaitRoom("/", null)
    }

    @Test
    fun whatIsFoundIsAboveTheKeyboard() {
        fetch.open(page("/", field = "<div id='field' style='margin-top: 2500px'>needle</div>"))
        fetch.tap(fetch.described(R.string.bar_menu))
        fetch.tap(fetch.described(R.string.menu_find))
        // While it still rises, what is found is brought where the keyboard then covers it. The fix for that (FET-206) needs a test without this wait.
        awaitKeyboardAtRest()
        fetch.type(fetch.described(R.string.find_field), "needle")
        awaitInSight(null)
    }

    @Test
    fun editingTheAddressLeavesThePageAsItIs() {
        fetch.open(page("/"))
        val before = layout("/")
        fetch.tap(fetch.labelled("localhost"))
        fetch.await("the keyboard is up") { keyboardHeight() > 0 }
        // The bar takes more or less of the page as it opens, but nothing like the keyboard.
        val keyboard = keyboardHeight() * 160 / fetch.px(DENSITY)
        fetch.staysTrue("the page is as it was: $before", 2_000) {
            layout("/").let {
                it["client"] == before["client"] && it.number("visual") > before.number("visual") - keyboard / 2
            }
        }
    }

    @Test
    fun thePageThatComesUpTakesTheKeys() {
        val first = tall("/first", "First")
        val second = tall("/second", "Second")
        fetch.open(first)
        val one = activeTab()
        awaitKeysScroll("the first page")
        fetch.open(second)
        val two = activeTab()
        awaitKeysScroll("a link from another app")

        fetch.tap(fetch.described(R.string.bar_menu))
        fetch.tap(fetch.described(R.string.menu_find))
        fetch.type(fetch.described(R.string.find_field), "Second")
        val found = fetch.scrollY
        fetch.press(KeyEvent.KEYCODE_PAGE_DOWN)
        fetch.staysTrue("Find in page keeps the keys", 1_000) { fetch.scrollY == found }
        fetch.tap(fetch.described(R.string.find_close))
        fetch.await("the keyboard is gone") { keyboardHeight() == 0 }
        awaitKeysScroll("the end of Find in page")

        fetch.tap(fetch.described(fetch.plural(R.plurals.bar_tab_count, 2)))
        fetch.tap(fetch.labelled("First"))
        fetch.awaitPage(first)
        fetch.await("the switcher is gone") { !fetch.shows(fetch.described(R.string.tabs_done)) }
        awaitKeysScroll("the tab switcher")

        onMain { browser.closeTab(one) }
        fetch.awaitPage(second)
        awaitKeysScroll("the tab beside it closing")

        fetch.open(first)
        val three = activeTab()
        moveFocus { check(browser.openPair(two, three)) }
        assertEquals("the upper pane has the bar", two, activeTab())
        awaitKeysScroll("a split view opening")
        for (pane in listOf(three, two, three)) {
            moveFocus { browser.selectTab(pane) }
            assertEquals("the pane has the bar", pane, activeTab())
            awaitKeysScroll("the focus moving between panes")
        }
    }

    /** The bar's tab changes with [action], some frames ahead of the focus: a key in between is still the last page's. */
    private fun moveFocus(action: () -> Unit) {
        val before = focusedView()
        onMain(action)
        fetch.await("the focus has moved") { focusedView().let { it != null && it !== before } }
    }

    @Test
    fun anExpandedPreviewTakesTheKeys() {
        tall("/form", "Form")
        fetch.open(site.page("/", "First", LINK))
        fetch.previewLinks(site, LinkPreviewMode.AllLinks)
        fetch.tapPage(0.5f, 0.1f)
        fetch.awaitShown(fetch.described(R.string.peek_close))
        fetch.tap(fetch.described(R.string.peek_new_tab))
        fetch.awaitPage(site.url("/form"))
        fetch.await("the preview is gone") { !fetch.shows(fetch.described(R.string.peek_close)) }
        awaitKeysScroll("a preview")
    }

    /** A field that has the focus in its page has it still as the page comes back, which is no reason for a keyboard. */
    @Test
    fun aPageThatComesBackWithTheKeysStaysAsItWas() {
        val url = page("/")
        fetch.open(url)
        val tab = activeTab()
        closeKeyboard("/", typeIn("/"))
        // Out of sight, the field could have the page scroll to it. A slow finger would select text, and take the focus.
        fetch.wheelPage(-10)
        fetch.await("the field is out of sight") { find(MAGENTA) == null }
        val scrolled = scrollAtRest()
        assertEquals("the field has the focus", "true", layout("/")["focus"])
        fetch.open(tall("/other", "Other"))
        val before = activeTab()
        onMain { browser.selectTab(tab) }
        fetch.awaitPage(url)
        fetch.staysTrue("no keyboard comes up", 3_000) { keyboardHeight() == 0 }
        assertEquals("the page stays where it was", scrolled, scrollAtRest())
        fetch.press(KeyEvent.KEYCODE_A)
        fetch.await("the field has what is typed", 10_000) { layout("/")["typed"] == "a" }

        // By keyboard now, when Android has a highlight of its own for what has the focus.
        onMain { browser.selectTab(before) }
        fetch.await("the other page is back, with nothing drawn around it") {
            val screen = fetch.screenshot().copy(Bitmap.Config.ARGB_8888, false)
            (screen.height / 5..screen.height / 2 step 10).all { y ->
                screen.getPixel(0, y) == TALL && screen.getPixel(screen.width - 1, y) == TALL
            }
        }
    }

    /** Page Down moves the page showing, which nobody has touched since [what] brought it up. Home brings the bar back. */
    private fun awaitKeysScroll(what: String) {
        val session = fetch.session
        val from = fetch.scrollY
        fetch.press(KeyEvent.KEYCODE_PAGE_DOWN)
        fetch.await("after $what the page takes Page Down", 10_000) { fetch.scrollY > from }
        assertSame(session, fetch.session)
        fetch.press(KeyEvent.KEYCODE_MOVE_HOME)
        fetch.await("the page is at its top again, with its bar") {
            fetch.scrollY == 0 && fetch.shows(fetch.described(R.string.bar_menu))
        }
    }

    /** Where the page is once it has stayed there for a second: it can go on after a finger or a keyboard has left. */
    private fun scrollAtRest(): Int {
        var at = fetch.scrollY
        var since = SystemClock.uptimeMillis()
        fetch.await("the page is at rest") {
            if (fetch.scrollY != at) {
                at = fetch.scrollY
                since = SystemClock.uptimeMillis()
            }
            SystemClock.uptimeMillis() - since > 1_000
        }
        return at
    }

    /** What has the focus in Fetch's own window. */
    private fun focusedView(): View? {
        var focused: View? = null
        onMain { focused = WindowInspector.getGlobalWindowViews().firstNotNullOfOrNull { it.findFocus() } }
        return focused
    }

    private fun tall(
        path: String,
        title: String,
    ) = site.page(path, title, "<p>$title</p>", style = "body { height: 30000px; background: #1E8C50 }")

    /** Where the field is, once it has been there for a while: a page still being laid out or shown anew misses a tap. */
    private fun fieldAtRest(side: SplitSlot? = null): Rect {
        var field: Rect? = null
        var since = 0L
        fetch.await("the field is drawn, and at rest") {
            val at = find(MAGENTA, side)
            if (at == null || at != field) since = SystemClock.uptimeMillis()
            field = at
            at != null && SystemClock.uptimeMillis() - since > 1_000
        }
        return checkNotNull(field)
    }

    /**
     * Taps the field and waits until it is in sight again, all of it. Says how the page was laid out before. A field that
     * the keyboard by itself would not have hidden shows nothing, unless something else [is to stay above it][isHidden].
     */
    private fun typeIn(
        path: String,
        side: SplitSlot? = null,
        top: Float = 0.1f,
        isHidden: Boolean = true,
    ): Map<String, String> {
        var before = emptyMap<String, String>()
        val at =
            awaitKeyboard(path, side) {
                // A pane may still have been on its way.
                fieldAtRest(side).also { before = layout(path) }
            }
        check(!isHidden || at.bottom > keyboardTop()) { "The keyboard would not have hidden the field: $at" }
        fetch.await("the field has the focus") { layout(path)["focus"] == "true" }
        awaitRoom(path, side, top)
        return before
    }

    private fun awaitRoom(
        path: String,
        side: SplitSlot?,
        top: Float = 0.1f,
    ) = telling(path, side) {
        awaitInSight(side)
        awaitPainted(side, top)
    }

    /** Puts what the page has said of its layout into what a failure of [check] says. */
    private fun telling(
        path: String,
        side: SplitSlot? = null,
        check: () -> Unit,
    ) = try {
        check()
    } catch (e: AssertionError) {
        val said =
            site
                .requestsFor("$path-layout")
                .map { it.body }
                .distinct()
                .takeLast(10)
        throw AssertionError(
            "${e.message}\nKeyboard ${keyboardHeight()} of ${fetch.height}, field ${find(MAGENTA, side)}, " +
                "stripe ${find(GREEN, side)}\n${said.joinToString("\n")}",
            e,
        )
    }

    /**
     * Taps the field that [find] has until the keyboard is up, and says where it was. Now and then the engine gives a
     * field the focus on a page that has just come back without asking for the keyboard. The user would tap again.
     */
    private fun awaitKeyboard(
        path: String,
        side: SplitSlot?,
        find: () -> Rect,
    ): Rect {
        for (tap in 1..TAPS) {
            val at = find()
            fetch.tapPage(at.exactCenterX() / fetch.width, at.exactCenterY() / fetch.height)
            try {
                telling(path, side) {
                    fetch.await("the keyboard is up after a tap on $at", 5_000) { keyboardHeight() > 0 }
                }
                return at
            } catch (e: AssertionError) {
                if (tap == TAPS) throw e
            }
        }
        error("No tap")
    }

    /** The page is drawn from the [top] of its place, as a part of the display, down to the field: nothing is left blank. */
    private fun awaitPainted(
        side: SplitSlot?,
        top: Float = 0.1f,
    ) {
        fetch.await("the page is drawn down to the field", 15_000) {
            val stripe = find(GREEN, side)
            val field = find(MAGENTA, side)
            stripe != null && field != null && stripe.top <= top * fetch.height && stripe.bottom >= field.top - 8
        }
    }

    /** Back takes the keyboard away, and the page has its room again. */
    private fun closeKeyboard(
        path: String,
        before: Map<String, String>,
        side: SplitSlot? = null,
        top: Float = 0.1f,
    ) {
        fetch.closeKeyboard()
        fetch.await("the keyboard is gone") { keyboardHeight() == 0 }
        telling(path, side) {
            fetch.await("the page has its room back: $before", 15_000) {
                // The bar may take more or less of it than before, but nothing like a keyboard.
                val now = layout(path)
                abs(now.number("client") - before.number("client")) < 20 &&
                    now.number("visual") > before.number("visual") - 60
            }
            awaitPainted(side, top)
        }
    }

    private fun awaitInSight(side: SplitSlot?) {
        // As tall as at first, and not only just: it is not cut off by the keyboard, nor covered by the bar.
        // The display's own pixels, whatever its size: a preview draws its page a little smaller, which blurs both edges.
        fetch.await("the field is above the keyboard", 15_000) {
            val field = find(MAGENTA, side)
            field != null && field.height() >= FIELD_HEIGHT * fetch.px(DENSITY) / 160 - 4 &&
                field.bottom <= keyboardTop()
        }
    }

    // The device

    private fun awaitKeyboardAtRest() {
        var height = 0
        var since = SystemClock.uptimeMillis()
        fetch.await("the keyboard is up and at rest") {
            val now = keyboardHeight()
            if (now != height) since = SystemClock.uptimeMillis()
            height = now
            height > 0 && SystemClock.uptimeMillis() - since >= AT_REST_MS
        }
    }

    private fun unfold() {
        fetch.resizeDisplay(width = 1840, height = 2208, density = DENSITY)
        fetch.await("the window is Expanded") { browser.desktopSite.value.effectiveDesktopMode }
    }

    private fun activeTab(): String = checkNotNull(browser.tabs.value.activeTabId)

    private fun onMain(action: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(action)

    private fun keyboardHeight() = fetch.keyboardHeight()

    private fun keyboardTop() = fetch.height - keyboardHeight()

    /** Where the display shows [color], in one pane or anywhere. */
    private fun find(
        color: Int,
        side: SplitSlot? = null,
    ): Rect? {
        val screen = fetch.screenshot().copy(Bitmap.Config.ARGB_8888, false)
        val (middle, foot) = (screen.width / 2) to (screen.height * UPPER_FIELD).toInt()
        val columns =
            when (side.takeUnless { isStacked }) {
                null -> 0 until screen.width
                SplitSlot.First -> 0 until middle
                SplitSlot.Second -> middle until screen.width
            }
        val rows =
            when (side.takeIf { isStacked }) {
                null -> 0 until screen.height
                SplitSlot.First -> 0 until foot
                SplitSlot.Second -> foot until screen.height
            }
        val pixels = IntArray(screen.width * screen.height)
        screen.getPixels(pixels, 0, screen.width, 0, 0, screen.width, screen.height)
        var found: Rect? = null
        for (y in rows step fetch.px(2)) {
            for (x in columns step fetch.px(4)) {
                if (pixels[y * screen.width + x].isCloseTo(color)) {
                    found = found?.apply { union(x, y) } ?: Rect(x, y, x, y)
                }
            }
        }
        return found
    }

    private fun Int.isCloseTo(other: Int): Boolean =
        abs(Color.red(this) - Color.red(other)) < 30 && abs(Color.green(this) - Color.green(other)) < 30 &&
            abs(Color.blue(this) - Color.blue(other)) < 30

    // The page

    /** What the page at [path] last said of itself, in its own pixels. */
    private fun layout(path: String): Map<String, String> {
        fetch.await("$path has said how it is laid out") { site.requestsFor("$path-layout").isNotEmpty() }
        return site
            .requestsFor("$path-layout")
            .last()
            .body
            .split(' ')
            .associate { it.substringBefore('=') to it.substringAfter('=') }
    }

    private fun Map<String, String>.number(name: String): Int = getValue(name).toInt()

    /** A long page scrolled to its foot, where a [field] is that the keyboard would hide, and a bar fixed to its bottom. */
    private fun page(
        path: String,
        widget: String? = null,
        body: String = "",
        field: String = "<input id='field'>",
        foot: Int = 220,
        staysAtItsFoot: Boolean = false,
    ): String {
        val interactive = widget?.let { ", interactive-widget=$it" }.orEmpty()
        val scrolls = if ("<input" in field) "scrollTo(0, 1e6);" else ""
        // In a pane there is less of it: scrolled to its foot again, unless that is for the keyboard.
        val toFoot = "() => { if (document.activeElement !== field) scrollTo(0, 1e6) }"
        val again = if (staysAtItsFoot) "addEventListener('resize', $toFoot);" else ""
        val html =
            """
            <!doctype html><html lang="en"><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1$interactive">
            <style>html, body { margin: 0 } #lines { height: 2000px; overflow: hidden; white-space: pre; border-left: 12px solid #0A0 }
              #field { display: block; box-sizing: border-box; width: 90%; height: ${FIELD_HEIGHT}px; margin: 0 5%; border: 0;
                border-radius: 0; outline: 0; background: #F0F; color: #F0F; caret-color: #F0F }
              ::selection { background: #F0F }
              #bar { position: fixed; bottom: 0; width: 100%; height: 40px; background: #0FF; z-index: -1 }</style></head>
            <body>$body<div id="lines">${(1..120).joinToString("\n") { "Line $it" }}</div>$field
            <div style="height: ${foot}px">The end</div><div id="bar"></div><script>
            ${scrollLog.script(path)}
            const field = document.getElementById('field');
            let resizes = 0;
            visualViewport.addEventListener('resize', () => { resizes++ });
            $again
            const say = () => fetch('$path-layout', { method: 'POST', body: [
              'client=' + document.documentElement.clientHeight, 'inner=' + innerHeight,
              'visual=' + Math.round(visualViewport.height), 'offset=' + Math.round(visualViewport.offsetTop),
              'scroll=' + Math.round(scrollY), 'field=' + Math.round(field.getBoundingClientRect().top),
              'focus=' + (document.activeElement === field), 'typed=' + field.value, 'resizes=' + resizes].join(' ') });
            // Not at once: the engine ignores touches on a page that has only just appeared.
            setTimeout(() => { $scrolls document.title = '$path'; say(); setInterval(say, 200) }, 500);
            </script></body></html>
            """.trimIndent()
        site.serve(path) { FixtureSite.Response(body = html.toByteArray()) }
        site.serve("$path-layout") { FixtureSite.Response() }
        return site.url(path)
    }

    private companion object {
        const val DENSITY = 420
        const val AT_REST_MS = 500L
        const val FIELD_HEIGHT = 48

        /** Below the field of an upper pane, and above the lower one as it rises, as a part of the display. */
        const val UPPER_FIELD = 0.3f
        const val TAPS = 3
        const val MAGENTA = 0xFFFF00FF.toInt()
        const val CYAN = 0xFF00FFFF.toInt()
        const val GREEN = 0xFF00AA00.toInt()
        const val TALL = 0xFF1E8C50.toInt()

        /** Over the top of the page as it is on screen. */
        const val LINK =
            "<a style='position: fixed; inset: 0 0 0 12px; height: 20%; background: #DDD' href='/form'>Form</a>"
    }
}
