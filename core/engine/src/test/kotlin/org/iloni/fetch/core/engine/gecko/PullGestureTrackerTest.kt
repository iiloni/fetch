package org.iloni.fetch.core.engine.gecko

import org.iloni.fetch.core.engine.PagePull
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
        assertEquals("no more moves are coming", 80f, tracker.allow(gesture, true)?.down)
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
        assertEquals(30f, tracker.move(102f, 240f)?.down)
        // Once pulling, going back above the start clamps at zero rather than ending the pull.
        assertEquals(0f, tracker.move(102f, 150f)?.down)
        assertTrue(tracker.up())
        assertFalse("the gesture is over", tracker.up())
    }

    @Test
    fun nothingIsPulledUntilTheEngineAllowsIt() {
        val tracker = PullGestureTracker(slop)
        val gesture = tracker.down(0f, 0f)

        assertNull(tracker.move(0f, 50f))
        tracker.allow(gesture, true)
        assertEquals(60f, tracker.move(0f, 70f)?.down)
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
    fun aPageAtItsEndCanBePulledUp() {
        val vertical = OVERSCROLL_FLAG_VERTICAL or OVERSCROLL_FLAG_HORIZONTAL
        assertTrue(canPullUp(INPUT_RESULT_HANDLED, SCROLLABLE_FLAG_TOP, vertical))
        assertTrue("one that does not scroll", canPullUp(INPUT_RESULT_UNHANDLED, 0, vertical))
        assertFalse(canPullUp(INPUT_RESULT_HANDLED, SCROLLABLE_FLAG_TOP or SCROLLABLE_FLAG_BOTTOM, vertical))
        assertFalse(canPullUp(INPUT_RESULT_HANDLED_CONTENT, SCROLLABLE_FLAG_TOP, vertical))
        assertFalse(canPullUp(INPUT_RESULT_HANDLED, SCROLLABLE_FLAG_TOP, OVERSCROLL_FLAG_NONE))
    }

    @Test
    fun aPullUpIsAllAboveWhereItStarted() {
        val tracker = PullGestureTracker(slop)
        tracker.allow(tracker.down(100f, 300f, pageY = 200f, time = 8L), down = false, up = true)
        assertNull(tracker.move(100f, 295f, 12L))
        assertNull("sideways", tracker.move(160f, 260f, 12L))
        assertEquals(
            PagePull(down = -30f, across = 0f, grabX = 102f, grabY = 190f, timeMillis = 16L, downMillis = 8L),
            tracker.move(102f, 260f, 16L),
        )
        assertEquals("taken back down it rests", 0f, tracker.move(102f, 400f, 24L)?.down)
        assertTrue(tracker.up())
    }

    @Test
    fun aPageThatDoesNotScrollGoesTheWayItIsPulledFirst() {
        val tracker = PullGestureTracker(slop)
        tracker.allow(tracker.down(0f, 0f), down = true, up = true)
        assertEquals(20f, tracker.move(0f, 30f)?.down)
        assertEquals(0f, tracker.move(0f, -80f)?.down)
        assertTrue(tracker.up())
        tracker.allow(tracker.down(0f, 0f), down = true, up = true)
        assertEquals(-70f, tracker.move(0f, -80f)?.down)
    }

    @Test
    fun cancellingAPullReportsIt() {
        val tracker = PullGestureTracker(slop)
        tracker.allow(tracker.down(0f, 0f), true)
        tracker.move(0f, 50f)

        assertTrue(tracker.cancel())
        assertNull(tracker.move(0f, 90f))
    }

    @Test
    fun aPullSaysWhereItTookThePageAndHowFarSidewaysItWent() {
        val tracker = PullGestureTracker(slop)
        // The page's surface starts 100 below the screen's top and 30 in from its side.
        tracker.allow(tracker.down(130f, 300f, pageX = 100f, pageY = 200f, time = 8L), true)
        assertEquals(
            PagePull(down = 10f, across = 0f, grabX = 104f, grabY = 210f, timeMillis = 16L, downMillis = 8L),
            tracker.move(134f, 320f, 16L),
        )
        assertEquals(
            PagePull(down = 40f, across = -24f, grabX = 104f, grabY = 210f, timeMillis = 32L, downMillis = 8L),
            tracker.move(110f, 350f, 32L),
        )
    }

    @Test
    fun aPullCanHaveTheGestureToItselfUntilTheNextOne() {
        val tracker = PullGestureTracker(slop)
        tracker.allow(tracker.down(0f, 0f), true)
        assertFalse("nothing to claim yet", tracker.claim())
        tracker.move(0f, 50f)
        assertFalse(tracker.isClaimed)
        assertTrue(tracker.claim())
        assertFalse("the page is told once", tracker.claim())

        // Taken back up and called off, the page still has no part in it.
        assertEquals(0f, tracker.move(0f, -30f)?.down)
        tracker.cancel()
        assertTrue(tracker.isClaimed)

        tracker.down(0f, 0f)
        assertFalse(tracker.isClaimed)
    }
}
