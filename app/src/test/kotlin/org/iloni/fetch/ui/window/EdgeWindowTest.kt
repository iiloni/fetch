package org.iloni.fetch.ui.window

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.BackPreview
import org.iloni.fetch.ui.consumeTaps
import org.iloni.fetch.ui.rememberBackPreview
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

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
                    handle = {},
                ) {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .background(Color.Gray)
                            .consumeTaps()
                            .testTag(WINDOW),
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .parksWhenPushed(state.park)
                                .testTag(HEADER),
                        )
                        Box(Modifier.fillMaxWidth().weight(1f))
                        if (state.edge == ScreenEdge.Top) EdgeWindowGrip(state)
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private val window get() = compose.onNodeWithTag(WINDOW)
    private val handle get() = compose.onNodeWithTag(PARK_HANDLE_TAG)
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
        grip.performTouchInput { drag(dy = -310f) }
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
        assertEquals("under the status bar", 0f, tab.top, 1f)
        assertEquals("at the end", 800f - 80f - 8f, tab.right, 1f)

        handle.performClick()
        compose.waitForIdle()
        assertEquals(Rect(80f, 8f, 720f, 328f), window.bounds())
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
    }
}
