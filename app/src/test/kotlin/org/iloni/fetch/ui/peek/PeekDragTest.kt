package org.iloni.fetch.ui.peek

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.core.design.FetchHaptics
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.PagePull
import org.iloni.fetch.ui.window.DragAway
import org.iloni.fetch.ui.window.FloatingWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** A drag on the preview's controls that something else puts an end to. */
@RunWith(AndroidJUnit4::class)
class PeekDragTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun aDragCutShortLetsTheWindowGoBackToItsPlace() {
        lateinit var window: FloatingWindow
        var drag by mutableStateOf<PeekDrag?>(null)
        compose.setContent {
            val scope = rememberCoroutineScope()
            window = remember { FloatingWindow(scope, { 0f }, startsOpen = true).also { it.rest = REST } }
            val haptics = FetchTheme.haptics
            val first = remember { PeekDrag(window, { haptics }) {} }
            Box(Modifier.size(200.dp).testTag("controls").dragsAway(drag ?: first) { Offset.Zero })
        }
        compose.onNodeWithTag("controls").performTouchInput {
            down(center)
            repeat(4) { moveBy(Offset(0f, 20f)) }
        }
        compose.runOnIdle { assertNotEquals(REST, window.pose.bounds) }
        // Starts the gesture over, without a word to the one under way.
        drag = PeekDrag(window, { FetchHaptics(feedback) }) {}
        compose.waitForIdle()
        assertEquals(REST, window.pose.bounds)
    }

    private val felt = mutableListOf<HapticFeedbackType>()
    private val feedback =
        object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                felt += hapticFeedbackType
            }
        }
    private val ways = mutableListOf<DragAway>()

    private fun window(): FloatingWindow {
        lateinit var window: FloatingWindow
        compose.setContent {
            val scope = rememberCoroutineScope()
            window = remember { FloatingWindow(scope, { 0f }, startsOpen = true).also { it.rest = REST } }
        }
        compose.waitForIdle()
        return window
    }

    private fun drag(
        window: FloatingWindow,
        knowsSideways: Boolean = true,
    ) = PeekDrag(window, { FetchHaptics(feedback) }, knowsSideways) { ways += it }

    @Test
    fun touchTellsWhatLettingGoWillDo() {
        val drag = drag(window())
        drag.start(Offset.Zero)
        drag.move(Offset(0f, 40f), DENSITY)
        assertEquals(0, felt.size)
        drag.move(Offset(0f, 400f), DENSITY)
        drag.move(Offset(0f, 500f), DENSITY)
        assertEquals("once, as it would be parked", 1, felt.size)
        drag.move(Offset(900f, 0f), DENSITY)
        assertEquals("and again as it would be closed", 2, felt.size)
        drag.end(Offset.Zero, DENSITY)
        assertEquals(2, felt.size)
        assertEquals(listOf(DragAway.Sideways), ways)

        drag.cancel()
        compose.waitForIdle()
        drag.start(Offset.Zero)
        drag.move(Offset(0f, -40f), DENSITY)
        drag.end(Offset(0f, -9_000f), DENSITY)
        assertEquals("a flick is felt as it is let go", 3, felt.size)
        assertEquals(DragAway.UpOrDown, ways.last())
    }

    @Test
    fun aPageIsPulledUpOrDownHoweverAskew() {
        val window = window()
        val pull = PeekPull(drag(window, knowsSideways = false))
        assertTrue(pull.onPull(PagePull(down = 10f, timeMillis = 1_000, downMillis = 990), REST.topLeft, DENSITY))
        pull.onPull(PagePull(down = 200f, across = 700f, timeMillis = 1_400, downMillis = 990), REST.topLeft, DENSITY)
        pull.onPull(PagePull(down = 200f, across = 700f, timeMillis = 1_800, downMillis = 990), REST.topLeft, DENSITY)
        pull.onEnd(released = true, DENSITY)
        assertEquals(listOf(DragAway.UpOrDown), ways)

        pull.onPull(PagePull(down = -400f, timeMillis = 3_000, downMillis = 2_990), REST.topLeft, DENSITY)
        assertTrue("it follows up as well", window.pose.bounds.top < REST.top)
        pull.onEnd(released = false, DENSITY)
        assertEquals("called off", 1, ways.size)
    }

    @Test
    fun aSwipeThatBelongsToTheScrollIsLeftToThePage() {
        val pull = PeekPull(drag(window(), knowsSideways = false))
        pull.onScrolled(1_000)
        assertFalse(pull.onPull(PagePull(down = -60f, timeMillis = 1_200, downMillis = 1_100), REST.topLeft, DENSITY))
        assertFalse(
            "for all of the gesture",
            pull.onPull(PagePull(down = -600f, timeMillis = 1_900, downMillis = 1_100), REST.topLeft, DENSITY),
        )
        pull.onEnd(released = true, DENSITY)
        assertEquals(0, ways.size)
        assertTrue(pull.onPull(PagePull(down = -60f, timeMillis = 2_000, downMillis = 1_950), REST.topLeft, DENSITY))
    }

    private companion object {
        val DENSITY = Density(2.6f)
        val REST = Rect(24f, 80f, 1_056f, 2_080f)
    }
}
