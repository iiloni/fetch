package org.iloni.fetch.core.engine.gecko

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mozilla.geckoview.PanZoomController.INPUT_RESULT_HANDLED
import org.mozilla.geckoview.PanZoomController.INPUT_RESULT_HANDLED_CONTENT
import org.mozilla.geckoview.PanZoomController.INPUT_RESULT_UNHANDLED
import org.mozilla.geckoview.PanZoomController.OVERSCROLL_FLAG_HORIZONTAL
import org.mozilla.geckoview.PanZoomController.OVERSCROLL_FLAG_NONE
import org.mozilla.geckoview.PanZoomController.OVERSCROLL_FLAG_VERTICAL
import org.mozilla.geckoview.PanZoomController.SCROLLABLE_FLAG_BOTTOM
import org.mozilla.geckoview.PanZoomController.SCROLLABLE_FLAG_TOP

class PullGestureTrackerTest {
    private val slop = 10f

    @Test
    fun theEngineDecidesWhetherAPageCanBePulled() {
        val vertical = OVERSCROLL_FLAG_VERTICAL or OVERSCROLL_FLAG_HORIZONTAL
        assertTrue(canPullToRefresh(INPUT_RESULT_HANDLED, SCROLLABLE_FLAG_BOTTOM, vertical, atTop = false))
        assertTrue(canPullToRefresh(INPUT_RESULT_UNHANDLED, 0, OVERSCROLL_FLAG_VERTICAL, atTop = false))
        // Scrolled down a little: the drag scrolls up first.
        assertFalse(canPullToRefresh(INPUT_RESULT_HANDLED, SCROLLABLE_FLAG_TOP, vertical, atTop = false))
        // The page's script takes the touch (a map, a carousel).
        assertFalse(canPullToRefresh(INPUT_RESULT_HANDLED_CONTENT, 0, vertical, atTop = false))
        // overscroll-behavior-y: none or contain.
        assertFalse(canPullToRefresh(INPUT_RESULT_HANDLED, 0, OVERSCROLL_FLAG_NONE, atTop = false))
    }

    @Test
    fun aPageAtItsTopCanBePulledWhateverTheBarShows() {
        // The engine's "can scroll up" also stands for a toolbar that is partly out of view.
        val directions = SCROLLABLE_FLAG_TOP or SCROLLABLE_FLAG_BOTTOM
        assertTrue(canPullToRefresh(INPUT_RESULT_HANDLED, directions, OVERSCROLL_FLAG_VERTICAL, atTop = true))
        assertFalse(canPullToRefresh(INPUT_RESULT_HANDLED, directions, OVERSCROLL_FLAG_VERTICAL, atTop = false))
        // A scrolled list inside a page that is itself at the top.
        assertFalse(
            canPullToRefresh(INPUT_RESULT_HANDLED_CONTENT, directions, OVERSCROLL_FLAG_VERTICAL, atTop = true),
        )
        assertFalse(canPullToRefresh(INPUT_RESULT_HANDLED, directions, OVERSCROLL_FLAG_NONE, atTop = true))
    }

    @Test
    fun aLateAnswerFindsAFingerAlreadyAtRest() {
        val tracker = PullGestureTracker(slop)
        val gesture = tracker.down(0f, 0f)
        assertNull(tracker.move(0f, 90f))
        assertEquals("no more moves are coming", 80f, tracker.allow(gesture, true))
        assertTrue(tracker.up())
    }

    @Test
    fun anAnswerThatPullsNothingYetReturnsNothing() {
        val tracker = PullGestureTracker(slop)
        assertNull(tracker.allow(tracker.down(0f, 0f), true))
        val refused = tracker.down(0f, 0f)
        tracker.move(0f, 90f)
        assertNull(tracker.allow(refused, false))
    }

    @Test
    fun anAnswerAfterTheFingerLiftedStartsNothing() {
        val tracker = PullGestureTracker(slop)
        val gesture = tracker.down(0f, 0f)
        tracker.move(0f, 90f)
        assertFalse(tracker.up())
        assertNull(tracker.allow(gesture, true))
        assertFalse(tracker.up())
    }

    @Test
    fun aDownwardDragPastTheSlopIsAPull() {
        val tracker = PullGestureTracker(slop)
        val gesture = tracker.down(100f, 200f)
        tracker.allow(gesture, true)

        assertNull(tracker.move(100f, 205f))
        assertEquals(30f, tracker.move(102f, 240f))
        // Once pulling, going back above the start clamps at zero rather than ending the pull.
        assertEquals(0f, tracker.move(102f, 150f))
        assertTrue(tracker.up())
        assertFalse("the gesture is over", tracker.up())
    }

    @Test
    fun nothingIsPulledUntilTheEngineAllowsIt() {
        val tracker = PullGestureTracker(slop)
        val gesture = tracker.down(0f, 0f)

        assertNull(tracker.move(0f, 50f))
        tracker.allow(gesture, true)
        assertEquals(60f, tracker.move(0f, 70f))
    }

    @Test
    fun aRefusedOrStaleAnswerNeverStartsAPull() {
        val tracker = PullGestureTracker(slop)
        val first = tracker.down(0f, 0f)
        tracker.allow(first, false)
        assertNull(tracker.move(0f, 80f))
        assertFalse(tracker.up())

        tracker.down(0f, 0f)
        tracker.allow(first, true)
        assertNull("an answer for an earlier gesture is ignored", tracker.move(0f, 80f))
    }

    @Test
    fun sidewaysAndUpwardDragsAreNotPulls() {
        val tracker = PullGestureTracker(slop)
        tracker.allow(tracker.down(0f, 0f), true)
        assertNull(tracker.move(60f, 40f))
        assertNull(tracker.move(0f, -40f))
        assertFalse(tracker.up())
    }

    @Test
    fun cancellingAPullReportsIt() {
        val tracker = PullGestureTracker(slop)
        tracker.allow(tracker.down(0f, 0f), true)
        tracker.move(0f, 50f)

        assertTrue(tracker.cancel())
        assertNull(tracker.move(0f, 90f))
    }
}
