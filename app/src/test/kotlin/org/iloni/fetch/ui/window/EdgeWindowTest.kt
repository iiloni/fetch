package org.iloni.fetch.ui.window

import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.BackPreview
import org.iloni.fetch.ui.consumeTaps
import org.iloni.fetch.ui.rememberBackPreview
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.roundToInt

/** A window at an edge of the screen: where it stands, how it is resized and parked, and what stays in use around it. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w800dp-h900dp")
class EdgeWindowTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var edge by mutableStateOf(ScreenEdge.Top)
    private var open by mutableStateOf(true)
    private var parked by mutableStateOf(false)
    private var aside by mutableStateOf(false)
    private var closes = 0
    private var pageTaps = 0
    private lateinit var state: EdgeWindowState
    private lateinit var back: BackPreview

    /** How many rows the window's list has, of which it shows about eight. */
    private var rows by mutableIntStateOf(0)
    private val list = LazyListState()

    private fun show(
        edge: ScreenEdge,
        reducedMotion: Boolean = false,
    ) {
        this.edge = edge
        compose.setContent {
            FetchTheme(reducedMotion = reducedMotion) {
                back = rememberBackPreview()
                state = rememberEdgeWindowState(this.edge, open, parked, aside, { parked = it }, back)
                Box(
                    Modifier.fillMaxSize().testTag(PAGE).pointerInput(Unit) { detectTapGestures { pageTaps++ } },
                )
                EdgeWindow(
                    state = state,
                    title = "Notes",
                    sizing = { _, _ -> EdgeWindowSizes(least = 200.dp, first = 320.dp, most = 500.dp) },
                    barRoom = 80.dp,
                    onClose = {
                        closes++
                        open = false
                    },
                    handle = { for (part in PARTS) Box(Modifier.size(20.dp).testTag(part)) },
                ) {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .background(Color.Gray)
                            .parksWhenPushed(state.park)
                            .consumeTaps()
                            .testTag(WINDOW),
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag(HEADER),
                        )
                        LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag(LIST), list) {
                            items(rows) { Box(Modifier.fillMaxWidth().height(32.dp)) }
                        }
                        if (state.edge == ScreenEdge.Top) EdgeWindowGrip(state)
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private val window get() = compose.onNodeWithTag(WINDOW)
    private val handle get() = compose.onNodeWithTag(PARK_HANDLE_TAG)
    private val shelf get() = compose.onNodeWithTag(PARK_SHELF_TAG)
    private val grip get() = compose.onNodeWithTag(WINDOW_GRIP_TAG)

    /** In dp. */
    private fun SemanticsNodeInteraction.bounds(): Rect =
        fetchSemanticsNode().boundsInRoot.run {
            val density = compose.density.density
            Rect(left / density, top / density, right / density, bottom / density)
        }

    private fun TouchInjectionScope.drag(
        dx: Float = 0f,
        dy: Float = 0f,
        steps: Int = 20,
        lift: Boolean = true,
    ) {
        down(center)
        repeat(steps) { moveBy(Offset(dx.dp.toPx(), dy.dp.toPx()) / steps.toFloat()) }
        if (steps > 5) repeat(10) { move(delayMillis = 20) }
        if (lift) up()
    }

    private fun assertParked() {
        compose.waitForIdle()
        assertTrue(parked)
        handle.assertIsDisplayed().assertContentDescriptionEquals("Notes, parked")
        window.assertDoesNotExist()
        assertEquals(0, closes)
    }

    @Test
    fun itStandsAtItsEdgeClearOfTheBar() {
        show(ScreenEdge.Top)
        assertEquals(Rect(80f, 8f, 720f, 328f), window.bounds())
        edge = ScreenEdge.Right
        compose.waitForIdle()
        assertEquals(Rect(464f, 12f, 784f, 820f), window.bounds())
        edge = ScreenEdge.Left
        compose.waitForIdle()
        assertEquals(Rect(16f, 12f, 336f, 820f), window.bounds())
        assertEquals("known without the window", 320f, state.rest.width / compose.density.density, 0.5f)
    }

    @Test
    fun thePageAroundItStaysInUse() {
        show(ScreenEdge.Top)
        compose.onNodeWithTag(PAGE).performTouchInput { click(Offset(400.dp.toPx(), 600.dp.toPx())) }
        assertEquals(1, pageTaps)
        compose.onNodeWithTag(PAGE).performTouchInput { click(Offset(400.dp.toPx(), 200.dp.toPx())) }
        assertEquals("the window keeps its own", 1, pageTaps)
    }

    @Test
    fun itsFootMakesItTallerAndShorter() {
        show(ScreenEdge.Top)
        grip.performTouchInput { drag(dy = 100f) }
        val taller = window.bounds().height
        assertEquals("follows the finger, less the slop", 420f, taller, 20f)
        grip.performTouchInput { drag(dy = 400f) }
        assertEquals("no more than most of the room", 500f, window.bounds().height, 1f)
        grip.performTouchInput { drag(dy = -330f) }
        assertEquals("a little past the least, it stays", 200f, window.bounds().height, 1f)
        assertEquals(8f, window.bounds().top, 1f)
        assertEquals(false, parked)
    }

    @Test
    fun pulledUpPastItsLeastSizeItParksAndComesBackAsItWas() {
        show(ScreenEdge.Top)
        grip.performTouchInput { drag(dy = -240f) }
        assertParked()
        val tab = handle.bounds()
        assertEquals("from the edge", 0f, tab.top, 1f)
        assertEquals("in the middle", 400f, tab.center.x, 1f)
        assertTrue("no harder to hit than any other control", tab.height >= 48f)
        assertTrue(state.isParkedAtTop)

        handle.performClick()
        compose.waitForIdle()
        assertEquals(Rect(80f, 8f, 720f, 328f), window.bounds())
        assertFalse(state.isParkedAtTop)
    }

    @Test
    fun whatItHoldsPushesItOutWhereItHasNothingToScroll() {
        show(ScreenEdge.Top)
        val rest = window.bounds()
        // An empty list, then one that fits, both of which take drags all the same.
        for (few in listOf(0, 3)) {
            rows = few
            compose.waitForIdle()
            compose.onNodeWithTag(LIST).performTouchInput { drag(dy = -40f, lift = false) }
            compose.waitForIdle()
            assertEquals("goes with the finger, less the slop", rest.bottom - 40f, window.bounds().bottom, 20f)
            compose.onNodeWithTag(LIST).performTouchInput { up() }
            compose.waitForIdle()
            assertEquals("not far enough", rest, window.bounds())
            compose.onNodeWithTag(LIST).performTouchInput { drag(dy = -140f) }
            assertParked()
            handle.performClick()
            compose.waitForIdle()
        }
        compose.onNodeWithTag(LIST).performTouchInput { drag(dy = 140f) }
        compose.waitForIdle()
        assertEquals("not the other way", rest, window.bounds())
    }

    @Test
    fun aListKeepsItsScrollingAndPushesItOutOnlyFromItsEnd() {
        show(ScreenEdge.Top)
        rows = 30
        compose.waitForIdle()
        val rest = window.bounds()
        // On past its end in one go, held there.
        compose.onNodeWithTag(LIST).performTouchInput { repeat(4) { drag(dy = -200f) } }
        compose.runOnIdle { runBlocking { list.scrollToItem(12) } }
        compose.onNodeWithTag(LIST).performTouchInput { drag(dy = -600f, steps = 40, lift = false) }
        compose.waitForIdle()
        assertFalse(list.canScrollForward)
        assertEquals("the finger set off with the list", rest, window.bounds())
        compose.onNodeWithTag(LIST).performTouchInput { up() }

        // Flung to its end.
        compose.runOnIdle { runBlocking { list.scrollToItem(12) } }
        compose.onNodeWithTag(LIST).performTouchInput { drag(dy = -100f, steps = 3) }
        compose.waitForIdle()
        assertFalse(list.canScrollForward)
        assertFalse(parked)
        assertEquals(rest, window.bounds())

        // Back up it goes as ever, and then not out.
        compose.onNodeWithTag(LIST).performTouchInput { drag(dy = 60f) }
        compose.waitForIdle()
        assertTrue(list.canScrollForward)
        assertEquals(rest, window.bounds())

        compose.runOnIdle { runBlocking { list.scrollToItem(29) } }
        compose.onNodeWithTag(LIST).performTouchInput { drag(dy = -140f) }
        assertParked()
    }

    @Test
    fun aFlickOnAListAtItsEndParksIt() {
        show(ScreenEdge.Top)
        rows = 30
        compose.runOnIdle { runBlocking { list.scrollToItem(29) } }
        compose.onNodeWithTag(LIST).performTouchInput { drag(dy = -60f, steps = 3) }
        assertParked()
    }

    @Test
    fun atASideAListNeverPushesItOut() {
        show(ScreenEdge.Right)
        val rest = window.bounds()
        compose.onNodeWithTag(LIST).performTouchInput { drag(dy = -200f) }
        compose.waitForIdle()
        assertEquals(rest, window.bounds())
        assertFalse(parked)
    }

    @Test
    fun theGripReachesOntoThePage() {
        show(ScreenEdge.Top)
        val foot = window.bounds().bottom
        compose.onNodeWithTag(PAGE).performTouchInput {
            down(Offset(400.dp.toPx(), (foot + 16f).dp.toPx()))
            repeat(20) { moveBy(Offset(0f, 5.dp.toPx())) }
            repeat(10) { move(delayMillis = 20) }
            up()
        }
        assertEquals(420f, window.bounds().height, 20f)
    }

    /** The status bar's icons stay, so its own signs are below them, and a finger there has the bar. */
    @Test
    fun theHandleHangsFromTheTopOfTheScreenWithItsSignsBelowTheStatusBar() {
        fun part(name: String) = compose.onNodeWithTag(name, useUnmergedTree = true).bounds()
        show(ScreenEdge.Top)
        giveTheWindowAStatusBar()
        assertEquals("the window stands clear of it", STATUS_BAR + 8f, window.bounds().top, 1f)
        parked = true
        assertParked()
        val tab = handle.bounds()
        assertEquals(0f, tab.top, 1f)
        assertEquals("a target of its own below the bar", STATUS_BAR + 48f, tab.bottom, 1f)
        assertEquals("in the middle", 400f, tab.center.x, 1f)
        val (icon, count) = PARTS.map(::part)
        assertEquals("beside each other", 6f, count.left - icon.right, 1f)
        assertEquals("in its middle", 400f, (icon.left + count.right) / 2, 1f)
        for (sign in listOf(icon, count)) {
            assertEquals("in the middle of what shows below the bar", STATUS_BAR + 16f, sign.center.y, 1f)
        }
        edge = ScreenEdge.Right
        compose.waitForIdle()
        assertEquals("one below the other at a side", 6f, part(PARTS[1]).top - part(PARTS[0]).bottom, 1f)
        assertEquals(part(PARTS[0]).center.x, part(PARTS[1]).center.x, 1f)
    }

    /** The two are one piece of glass: a line down through both, beside the signs, finds one color. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun parkedTheStatusBarHasTheWindowsGlassAllAcrossAndTheHandleIsOfOnePieceWithIt() {
        show(ScreenEdge.Top)
        giveTheWindowAStatusBar()
        shelf.assertDoesNotExist()
        parked = true
        assertParked()
        val density = compose.density.density
        val glass = shelf.bounds()
        assertTrue("$glass", glass.left <= 0f && glass.right >= 800f && glass.top <= 0f)
        assertEquals("with the handle", STATUS_BAR + 32f, glass.bottom, 1f)
        assertTrue(state.isUnderStatusBar)

        val pixels = compose.onRoot().captureToImage().toPixelMap()

        fun at(
            x: Float,
            y: Float,
        ) = pixels[(x * density).toInt(), (y * density).toInt()]
        val color = at(4f, 4f)

        // But for a step of rounding.
        fun isGlass(
            x: Float,
            y: Float,
        ) = at(x, y).let { maxOf(abs(it.red - color.red), abs(it.green - color.green), abs(it.blue - color.blue)) } <
            0.006f
        assertFalse("the glass ends at its foot, in a line", isGlass(4f, STATUS_BAR - 0.5f))
        for (x in listOf(4f, 200f, 796f)) {
            for (y in 4..STATUS_BAR.toInt() - 4) assertTrue("at $x, $y: ${at(x, y.toFloat())}", isGlass(x, y.toFloat()))
        }
        for (y in 4..STATUS_BAR.toInt() + 28) {
            assertTrue("at $y in the handle: ${at(368f, y.toFloat())}", isGlass(368f, y.toFloat()))
        }

        edge = ScreenEdge.Right
        compose.waitForIdle()
        shelf.assertDoesNotExist()
        assertFalse(state.isUnderStatusBar)
    }

    /** Its glass is never suddenly there: it is the window's foot, which stays behind over the bar as the window goes on. */
    @Test
    fun theWindowsFootBecomesTheStatusBarsGlassAndTheWindowsAgain() {
        show(ScreenEdge.Top)
        giveTheWindowAStatusBar()
        val header = compose.onNodeWithTag(HEADER)

        /** The share of the way to the bar's glass, and how much of the bar that covers, for every step of a finger. */
        fun drag(by: Float): List<Pair<Float, Float>> =
            List(80) {
                header.performTouchInput { moveBy(Offset(0f, by.dp.toPx())) }
                compose.waitForIdle()
                val (morph, covered) = compose.runOnIdle { state.morph to state.shelf }
                if (morph > 0f) {
                    val reach = compose.runOnIdle { state.park.reach } / compose.density.density
                    val foot = minOf(reach + STATUS_BAR + 32f, 900f)
                    assertEquals("goes with the window", foot, shelf.bounds().bottom, 1.5f)
                } else {
                    shelf.assertDoesNotExist()
                    assertEquals(0f, covered, 0f)
                }
                morph to covered
            }
        header.performTouchInput { down(center) }
        val out = drag(-5f)
        assertEquals("the window's own at first", 0f to 0f, out[10])
        assertEquals("all of it as the window is up there", 1f to 1f, out.last())
        assertTrue("$out", out.count { it.first in 0.05f..0.95f } > 20)
        for ((one, next) in out.zipWithNext()) {
            assertTrue("$out", next.first >= one.first && next.first - one.first < 0.05f)
            assertTrue("$out", next.second >= one.second && next.second - one.second < 0.3f)
        }
        assertTrue("it is on its way before it covers any of the bar", out.first { it.second > 0f }.first > 0.4f)
        assertTrue(state.isUnderStatusBar)

        val back = drag(5f)
        assertTrue("$back", back.zipWithNext().all { (one, next) -> next.first <= one.first })
        header.performTouchInput { up() }
        compose.waitForIdle()
        shelf.assertDoesNotExist()
        assertFalse(state.isUnderStatusBar)
    }

    @Test
    fun itCrossesTheScreenToTheOtherSide() {
        show(ScreenEdge.Left)
        compose.mainClock.autoAdvance = false
        val from = window.bounds()

        fun crossTo(side: ScreenEdge): List<Float> {
            edge = side
            compose.mainClock.advanceTimeByFrame()
            return List(80) {
                compose.mainClock.advanceTimeByFrame()
                window.bounds().left
            }
        }
        val over = crossTo(ScreenEdge.Right)
        assertTrue("sets off from where it was: $over", over.first() < 200f)
        assertTrue("$over", over.zipWithNext().all { (one, next) -> next >= one - 1f && next - one < 150f })
        assertEquals(464f, over.last(), 1f)
        assertEquals("as large as before", from.width, window.bounds().width, 1f)
        val back = crossTo(ScreenEdge.Left)
        assertTrue("$back", back.first() > 264f && back.count { it in 100f..400f } > 2)
        assertEquals(from, window.bounds())
        compose.onNodeWithTag(WINDOW_LINE_TAG, useUnmergedTree = true).assertIsDisplayed()
    }

    /** Far fewer than any move takes. The paused clock leaves it to the test to have changes noticed. */
    private fun frames(count: Int) =
        repeat(count) {
            compose.waitForIdle()
            compose.mainClock.advanceTimeByFrame()
        }

    @Test
    fun aFoldAndReducedMotionHaveItThereAtOnce() {
        show(ScreenEdge.Left, reducedMotion = true)
        compose.mainClock.autoAdvance = false
        edge = ScreenEdge.Right
        frames(4)
        assertEquals(464f, window.bounds().left, 1f)
        edge = ScreenEdge.Top
        frames(4)
        assertEquals(80f, window.bounds().left, 1f)
    }

    /** A page takes several frames to lay itself out, so it does that once, as the finger lets go. */
    @Test
    fun whatIsSlowToLayOutKeepsItsSizeWhileAFingerResizesTheWindow() {
        fun settled() = state.settledSize(Rect(0f, 0f, 9000f, 9000f)).height / compose.density.density
        show(ScreenEdge.Top)
        assertEquals(320f, settled(), 0.5f)
        grip.performTouchInput { drag(dy = 100f, lift = false) }
        compose.waitForIdle()
        assertTrue(state.isResizing)
        assertEquals("the window is with the finger", 420f, window.bounds().height, 20f)
        assertEquals("what is in it waits", 320f, settled(), 0.5f)
        grip.performTouchInput { up() }
        compose.waitForIdle()
        assertFalse(state.isResizing)
        assertEquals(window.bounds().height, settled(), 0.5f)

        grip.performTouchInput { drag(dy = -330f) }
        assertParked()
        assertEquals("as large as it comes back", 420f, settled(), 20f)
    }

    @Test
    fun twoParkedAtTheTopHangFromOneShelf() {
        lateinit var first: EdgeWindowState
        lateinit var second: EdgeWindowState
        var secondParked by mutableStateOf(true)
        compose.setContent {
            FetchTheme {
                first = rememberEdgeWindowState(ScreenEdge.Top, open, true, false, {}, rememberBackPreview())
                second =
                    rememberEdgeWindowState(
                        ScreenEdge.Top,
                        true,
                        secondParked,
                        false,
                        { secondParked = it },
                        rememberBackPreview(),
                    )
                first.hasShelf = true
                Box(Modifier.fillMaxSize().testTag(PAGE))
                for ((state, other) in listOf(first to second, second to first)) {
                    EdgeWindow(
                        state = state,
                        title = if (state === first) "Notes" else "Log",
                        sizing = { _, _ -> EdgeWindowSizes(least = 200.dp, first = 320.dp, most = 500.dp) },
                        barRoom = 80.dp,
                        onClose = { if (state === first) open = false },
                        handle = { Box(Modifier.size(20.dp)) },
                        handleShift = if (state === first) 50.dp else (-50).dp,
                        beside = other,
                    ) { Box(Modifier.fillMaxSize()) }
                }
            }
        }
        giveTheWindowAStatusBar()

        fun handleOf(name: String) = compose.onNodeWithContentDescription("$name, parked")
        assertTrue(second.isOnShelfOf(first))
        assertFalse("only one has it", first.isOnShelfOf(second))
        shelf.assertIsDisplayed()
        assertEquals(450f, handleOf("Notes").bounds().center.x, 1f)
        assertEquals(350f, handleOf("Log").bounds().center.x, 1f)
        assertTrue("apart", handleOf("Log").bounds().right <= handleOf("Notes").bounds().left)

        // The one with the shelf goes: the other's handle is not left without glass.
        open = false
        compose.waitForIdle()
        assertFalse(second.isOnShelfOf(first))
        shelf.assertIsDisplayed()
        handleOf("Notes").assertDoesNotExist()
        handleOf("Log").performClick()
        compose.waitForIdle()
        assertFalse(secondParked)
        shelf.assertDoesNotExist()
    }

    private fun giveTheWindowAStatusBar() {
        compose.runOnUiThread {
            val bar = Insets.of(0, (STATUS_BAR * compose.density.density).roundToInt(), 0, 0)
            val type = WindowInsetsCompat.Type.statusBars()
            val insets =
                WindowInsetsCompat
                    .Builder()
                    .setInsets(type, bar)
                    .setInsetsIgnoringVisibility(type, bar)
                    .setVisible(type, true)
                    .build()
            val content = compose.activity.findViewById<ViewGroup>(android.R.id.content)
            ViewCompat.dispatchApplyWindowInsets(content.getChildAt(0), insets)
        }
        compose.waitForIdle()
    }

    @Test
    fun aFlickUpParksItFromAnySize() {
        show(ScreenEdge.Top)
        grip.performTouchInput { drag(dy = -60f, steps = 3) }
        assertParked()
        handle.performTouchInput { drag(dy = 120f) }
        compose.waitForIdle()
        assertEquals(false, parked)
        assertEquals("as large as before the flick", 320f, window.bounds().height, 1f)
    }

    @Test
    fun itsHeaderPushesItOutOverEachEdge() {
        show(ScreenEdge.Top)
        for ((at, dx, dy) in listOf(
            Triple(ScreenEdge.Top, 0f, -160f),
            Triple(ScreenEdge.Left, -200f, 0f),
            Triple(ScreenEdge.Right, 200f, 0f),
        )) {
            edge = at
            compose.waitForIdle()
            val rest = window.bounds()
            compose.onNodeWithTag(HEADER).performTouchInput { drag(-dx / 2, -dy / 2) }
            compose.waitForIdle()
            assertEquals("not the other way", rest, window.bounds())
            compose.onNodeWithTag(HEADER).performTouchInput { drag(dx, dy) }
            assertParked()
            handle.performClick()
            compose.waitForIdle()
            assertEquals(rest, window.bounds())
        }
    }

    @Test
    fun atASideItsInnerEdgeResizesIt() {
        show(ScreenEdge.Right)
        grip.performTouchInput { drag(dx = -100f) }
        assertEquals(420f, window.bounds().width, 20f)
        assertEquals("its outer edge stays", 784f, window.bounds().right, 1f)
        grip.performTouchInput { drag(dx = 420f) }
        assertParked()
    }

    @Test
    fun itGoesOverToAnotherEdgeParkedOrNot() {
        show(ScreenEdge.Top)
        parked = true
        assertParked()
        edge = ScreenEdge.Right
        assertParked()
        assertEquals("at the side", 800f, handle.bounds().right, 1f)
        handle.performClick()
        compose.waitForIdle()
        assertEquals(784f, window.bounds().right, 1f)
    }

    @Test
    fun aSwipeAlongTheEdgeClosesAParkedOne() {
        show(ScreenEdge.Top)
        for ((at, dx, dy) in listOf(Triple(ScreenEdge.Top, 90f, 0f), Triple(ScreenEdge.Right, 0f, -90f))) {
            closes = 0
            edge = at
            open = true
            parked = true
            assertParked()
            handle.performTouchInput { drag(dx / 4, dy / 4) }
            assertParked()
            handle.performTouchInput { drag(dx, dy) }
            compose.waitForIdle()
            assertEquals(1, closes)
            handle.assertDoesNotExist()
            parked = false
        }
        open = true
        compose.waitForIdle()
        window.assertIsDisplayed()
    }

    @Test
    fun asideItIsGoneWithItsHandleAndComesBackByItself() {
        show(ScreenEdge.Top)
        for (each in listOf(false, true)) {
            parked = each
            aside = true
            compose.waitForIdle()
            window.assertDoesNotExist()
            handle.assertDoesNotExist()
            assertFalse(state.isParkedAtTop)
            assertFalse(state.isUnderStatusBar)
            aside = false
            compose.waitForIdle()
            if (each) handle.assertIsDisplayed() else window.assertIsDisplayed()
        }
    }

    @Test
    fun aBackGestureTakesItPartOfTheWayAndParksItFromThere() {
        show(ScreenEdge.Top)
        val rest = window.bounds()
        compose.runOnIdle { back.follow(0.5f, 0f) }
        compose.waitForIdle()
        assertTrue("leans out", window.bounds().bottom < rest.bottom - 40f)
        compose.runOnIdle { back.settle() }
        compose.waitForIdle()
        assertEquals(rest, window.bounds())

        compose.runOnIdle {
            back.follow(1f, 0f)
            back.commit()
            state.parkFrom(back)
        }
        assertParked()
    }

    @Test
    fun assistiveTechnologyResizesItAndClosesItParked() {
        fun SemanticsNodeInteraction.act(label: String) {
            val action = fetchSemanticsNode().config[SemanticsActions.CustomActions].single { it.label == label }
            compose.runOnIdle { action.action() }
            compose.waitForIdle()
        }
        show(ScreenEdge.Top)
        grip.act("Make taller")
        assertTrue(window.bounds().height > 400f)
        grip.act("Make shorter")
        grip.act("Make shorter")
        assertEquals(200f, window.bounds().height, 1f)
        parked = true
        compose.waitForIdle()
        handle.act("Close")
        assertEquals(1, closes)
    }

    @Test
    fun withReducedMotionItIsParkedAtOnce() {
        show(ScreenEdge.Top, reducedMotion = true)
        parked = true
        assertParked()
        parked = false
        compose.waitForIdle()
        window.assertIsDisplayed()
    }

    @Test
    fun aRoomSmallerThanItsLeastSizeIsAllIts() {
        val room = Rect(8f, 8f, 308f, 128f)
        assertEquals(room, edgeWindowRest(ScreenEdge.Top, room, size = 180f, breadth = 640f))
        assertEquals(room, edgeWindowRest(ScreenEdge.Right, room, size = 320f, breadth = Float.MAX_VALUE))
    }

    private companion object {
        const val PAGE = "page"
        const val WINDOW = "window"
        const val HEADER = "header"
        const val LIST = "list"
        val PARTS = listOf("icon", "count")

        /** In dp. */
        const val STATUS_BAR = 36f
    }
}
