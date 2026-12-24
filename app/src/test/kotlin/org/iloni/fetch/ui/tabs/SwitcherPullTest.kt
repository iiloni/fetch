package org.iloni.fetch.ui.tabs

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Density
import org.iloni.fetch.core.engine.PagePull
import org.iloni.fetch.ui.tabs.SwitcherPull.Phase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a pull on the page comes to (spec: Gestures); a pixel is a dp here. */
class SwitcherPullTest {
    private val pull = SwitcherPull(Density(1f))
    private var now = 1_000L

    /** Goes on to [down] over [millis], a move every 10 ms. */
    private fun drag(
        from: Float,
        down: Float,
        millis: Long,
        resting: Boolean = true,
    ): Boolean {
        var armed = false
        val steps = (millis / 10).toInt()
        for (step in 1..steps) {
            now += 10
            val at = from + (down - from) * step / steps
            armed = pull.onPull(PagePull(down = at, timeMillis = now), resting) || armed
        }
        return armed
    }

    private fun lift(after: Long = 5) = pull.onPullEnd(released = true, timeMillis = now + after)

    @Test
    fun aSlowPullOpensOnceItIsFarEnough() {
        assertFalse(drag(from = 0f, down = 120f, millis = 600))
        assertTrue("told once, as it gets there", drag(from = 120f, down = 200f, millis = 400))
        assertFalse(drag(from = 200f, down = 220f, millis = 100))
        assertTrue(lift())
        assertEquals(Phase.Opening, pull.phase)
    }

    @Test
    fun aSlowPullThatStopsShortGoesBack() {
        drag(from = 0f, down = 120f, millis = 600)
        assertFalse(lift())
        assertEquals(Phase.Returning, pull.phase)
    }

    @Test
    fun aFlickOpensFromFarLess() {
        drag(from = 0f, down = 70f, millis = 50)
        assertFalse(pull.isArmed)
        assertTrue(lift())
    }

    @Test
    fun aTwitchIsNoFlick() {
        drag(from = 0f, down = 30f, millis = 20)
        assertFalse(lift())
    }

    @Test
    fun aFlickThatRestsBeforeItLiftsIsNone() {
        drag(from = 0f, down = 70f, millis = 50)
        assertFalse(lift(after = 200))
    }

    @Test
    fun aSwipeToTheTopOnlyKnownAsAPullWhenItIsNearlyOverDoesNotOpen() {
        val swipe = PagePull(down = 300f, timeMillis = now + 80, downMillis = now)
        assertFalse(pull.onPull(swipe, resting = false))
        assertFalse(pull.onPull(swipe.copy(down = 340f, timeMillis = now + 88), resting = false))
        // Where it was as it lifts.
        assertFalse(pull.onPull(swipe.copy(down = 340f, timeMillis = now + 92), resting = false))
        assertFalse(pull.onPullEnd(released = true, timeMillis = now + 92))
    }

    @Test
    fun aPullWhoseEndWasLostGivesWayToTheNext() {
        pull.onPull(PagePull(down = 200f, timeMillis = now, downMillis = now - 100))
        val next = PagePull(down = 200f, timeMillis = now + 900, downMillis = now + 800)
        pull.onPull(next)
        assertEquals(Phase.Returning, pull.phase)
        pull.finish()
        // Called off, that is, for good until its finger lifts.
        assertFalse(pull.onPull(next.copy(timeMillis = now + 916)))
        pull.onPullEnd(released = true, timeMillis = now + 920)
        assertTrue(pull.onPull(PagePull(down = 200f, timeMillis = now + 1_900, downMillis = now + 1_800)))
    }

    @Test
    fun aFlickKnownAsLateOpensOnAPageAtRest() {
        pull.onPull(PagePull(down = 100f, timeMillis = now + 60, downMillis = now))
        pull.onPull(PagePull(down = 100f, timeMillis = now + 64, downMillis = now))
        assertTrue(pull.onPullEnd(released = true, timeMillis = now + 64))
    }

    @Test
    fun theLastOfTheSwipesToTheTopDoesNotOpen() {
        // As far and as fast as a swipe that scrolls a long page.
        assertFalse(drag(from = 0f, down = 300f, millis = 120, resting = false))
        assertFalse(lift())
    }

    @Test
    fun aPullRightAfterScrollingOpensOnceItSlowsDown() {
        drag(from = 0f, down = 200f, millis = 100, resting = false)
        assertFalse(pull.isArmed)
        assertTrue(drag(from = 200f, down = 220f, millis = 300, resting = false))
        assertTrue(lift())
    }

    @Test
    fun onceItIsToldToOpenSpeedingUpStillOpens() {
        assertTrue(drag(from = 0f, down = 200f, millis = 1_000, resting = false))
        drag(from = 200f, down = 400f, millis = 100, resting = false)
        assertTrue(lift())
    }

    @Test
    fun turningBackUpGoesBackFromHoweverFar() {
        drag(from = 0f, down = 400f, millis = 500)
        drag(from = 400f, down = 250f, millis = 100)
        assertTrue("still far enough", pull.isArmed)
        assertFalse(lift())
    }

    @Test
    fun pulledBackUpItIsArmedAnew() {
        assertTrue(drag(from = 0f, down = 200f, millis = 400))
        drag(from = 200f, down = 128f, millis = 300)
        assertTrue("a little slack", pull.isArmed)
        drag(from = 128f, down = 60f, millis = 300)
        assertFalse(pull.isArmed)
        assertTrue("told again", drag(from = 60f, down = 200f, millis = 400))
    }

    @Test
    fun aPullThatIsCancelledOrCalledOffGoesBackAndIsOverUntilTheFingerLifts() {
        drag(from = 0f, down = 200f, millis = 400)
        assertFalse(pull.onPullEnd(released = false, timeMillis = now))
        assertEquals(Phase.Returning, pull.phase)
        pull.finish()

        drag(from = 0f, down = 200f, millis = 400)
        pull.callOff(atOnce = true)
        assertTrue(pull.isDropped)
        pull.finish()
        drag(from = 200f, down = 300f, millis = 100)
        assertEquals("the finger is still down", Phase.Idle, pull.phase)
        assertFalse(lift())
        drag(from = 0f, down = 20f, millis = 100)
        assertTrue(pull.isHeld)
        assertFalse(pull.isDropped)
    }

    // Up from the bar

    /** The finger goes on to [to] above where it took the bar over [millis], a move every 10 ms. */
    private fun lift(
        from: Float,
        to: Float,
        millis: Long,
        across: Float = 0f,
    ): Boolean {
        var armed = false
        val steps = (millis / 10).toInt()
        for (step in 1..steps) {
            now += 10
            val up = from + (to - from) * step / steps
            armed = pull.lift(Offset(across, -up), from = Offset(200f, 860f), now, downMillis = 1_000L) || armed
        }
        return armed
    }

    @Test
    fun aSlowLiftOpensOnceItIsFarEnough() {
        assertFalse(lift(from = 0f, to = 90f, millis = 600))
        assertTrue("told once, as it gets there", lift(from = 90f, to = 110f, millis = 200))
        assertFalse(lift(from = 110f, to = 130f, millis = 200))
        assertTrue(lift())
        assertEquals(Phase.Opening, pull.phase)
    }

    @Test
    fun aSlowLiftThatStopsShortOrComesBackDownReturns() {
        lift(from = 0f, to = 90f, millis = 600)
        assertFalse(lift())
        assertEquals(Phase.Returning, pull.phase)
        pull.finish()

        lift(from = 0f, to = 300f, millis = 600)
        lift(from = 300f, to = 40f, millis = 900)
        assertFalse(pull.isArmed)
        assertFalse(lift())
        pull.finish()

        lift(from = 0f, to = 400f, millis = 600)
        lift(from = 400f, to = 250f, millis = 100)
        assertTrue("still far enough", pull.isArmed)
        assertFalse("but on its way down", lift())
    }

    /** Known as a lift once it has gone some way, and over 30 ms later. */
    @Test
    fun aFlickUpOpensHoweverLongTheThumbRestedFirst() {
        now += 400
        lift(from = 0f, to = 60f, millis = 40)
        assertFalse(pull.isArmed)
        assertTrue(lift())
        pull.finish()

        now += 1_000
        lift(from = 20f, to = 24f, millis = 30)
        assertFalse("creeping up", lift())
    }

    @Test
    fun aFlickUpOpensFromAsLittleAsAnyOtherSwipeOnTheBar() {
        lift(from = 0f, to = 25f, millis = 20)
        assertFalse(pull.isArmed)
        assertTrue(lift())
        pull.finish()

        now += 1_000
        pull.lift(Offset(0f, -10f), Offset(200f, 860f), now + 5, downMillis = now)
        assertFalse("a twitch", pull.onPullEnd(released = true, timeMillis = now + 6))
    }

    @Test
    fun belowWhereTheLiftBeganThereIsNoWay() {
        lift(from = 0f, to = 200f, millis = 400)
        lift(from = 200f, to = -40f, millis = 400)
        assertFalse(pull.isArmed)
        assertEquals(0f, pull.pageAway, 0f)
        assertFalse(lift())
    }
}
