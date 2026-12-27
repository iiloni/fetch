package org.iloni.fetch.ui.tabs

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Density
import org.iloni.fetch.ui.split.PaneArea
import org.iloni.fetch.ui.tabs.SwitcherPull.Phase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a finger taking the page up from the bar comes to (spec: Gestures); a pixel is a dp here. */
class SwitcherPullTest {
    private val pull = SwitcherPull(Density(1f))
    private var now = 1_000L

    /** The finger goes on to [to] above where it took the bar over [millis], a move every 10 ms. */
    private fun lift(
        from: Float,
        to: Float,
        millis: Long,
    ): Boolean {
        var armed = false
        val steps = (millis / 10).toInt()
        for (step in 1..steps) {
            now += 10
            armed = liftTo(from + (to - from) * step / steps) || armed
        }
        return armed
    }

    private fun liftTo(
        up: Float,
        at: Long = now,
        downAt: Long = 1_000L,
    ) = pull.lift(Offset(0f, -up), from = Offset(200f, 860f), timeMillis = at, downMillis = downAt)

    private fun letGo(after: Long = 5) = pull.onPullEnd(released = true, timeMillis = now + after)

    @Test
    fun aSlowLiftOpensOnceItIsFarEnough() {
        assertFalse(lift(from = 0f, to = 90f, millis = 600))
        assertTrue("told once, as it gets there", lift(from = 90f, to = 110f, millis = 200))
        assertFalse(lift(from = 110f, to = 130f, millis = 200))
        assertTrue(letGo())
        assertEquals(Phase.Opening, pull.phase)
    }

    @Test
    fun aSlowLiftThatStopsShortOrComesBackDownReturns() {
        lift(from = 0f, to = 90f, millis = 600)
        assertFalse(letGo())
        assertEquals(Phase.Returning, pull.phase)
        pull.finish()

        lift(from = 0f, to = 300f, millis = 600)
        lift(from = 300f, to = 40f, millis = 900)
        assertFalse(pull.isArmed)
        assertFalse(letGo())
        pull.finish()

        lift(from = 0f, to = 400f, millis = 600)
        lift(from = 400f, to = 250f, millis = 100)
        assertTrue("still far enough", pull.isArmed)
        assertFalse("but on its way down", letGo())
    }

    /** Known as a lift once it has gone some way, and over 30 ms later. */
    @Test
    fun aFlickUpOpensHoweverLongTheThumbRestedFirst() {
        now += 400
        lift(from = 0f, to = 60f, millis = 40)
        assertFalse(pull.isArmed)
        assertTrue(letGo())
        pull.finish()

        now += 1_000
        lift(from = 20f, to = 24f, millis = 30)
        assertFalse("creeping up", letGo())
    }

    @Test
    fun aFlickUpOpensFromAsLittleAsAnyOtherSwipeOnTheBar() {
        lift(from = 0f, to = 25f, millis = 20)
        assertFalse(pull.isArmed)
        assertTrue(letGo())
        pull.finish()

        now += 1_000
        liftTo(10f, at = now + 5, downAt = now)
        assertFalse("a twitch", pull.onPullEnd(released = true, timeMillis = now + 6))
    }

    @Test
    fun belowWhereTheLiftBeganThereIsNoWay() {
        lift(from = 0f, to = 200f, millis = 400)
        lift(from = 200f, to = -40f, millis = 400)
        assertFalse(pull.isArmed)
        assertEquals(0f, pull.pageAway, 0f)
        assertFalse(letGo())
    }

    @Test
    fun aFlickThatRestsBeforeItLiftsIsNone() {
        lift(from = 0f, to = 70f, millis = 50)
        assertFalse(letGo(after = 200))
    }

    @Test
    fun aLiftWhoseEndWasLostGivesWayToTheNext() {
        liftTo(200f, downAt = now - 100)
        liftTo(200f, at = now + 900, downAt = now + 800)
        assertEquals(Phase.Returning, pull.phase)
        pull.finish()
        // Called off, that is, for good until its finger lifts.
        assertFalse(liftTo(200f, at = now + 916, downAt = now + 800))
        pull.onPullEnd(released = true, timeMillis = now + 920)
        assertTrue(liftTo(200f, at = now + 1_900, downAt = now + 1_800))
    }

    @Test
    fun takenBackDownItIsArmedAnew() {
        assertTrue(lift(from = 0f, to = 200f, millis = 400))
        lift(from = 200f, to = 92f, millis = 300)
        assertTrue("a little slack", pull.isArmed)
        lift(from = 92f, to = 60f, millis = 300)
        assertFalse(pull.isArmed)
        assertTrue("told again", lift(from = 60f, to = 200f, millis = 400))
    }

    @Test
    fun aLiftThatIsCancelledOrCalledOffGoesBackAndIsOverUntilTheFingerLifts() {
        lift(from = 0f, to = 200f, millis = 400)
        assertFalse(pull.onPullEnd(released = false, timeMillis = now))
        assertEquals(Phase.Returning, pull.phase)
        pull.finish()

        lift(from = 0f, to = 200f, millis = 400)
        pull.callOff(atOnce = true)
        assertTrue(pull.isDropped)
        pull.finish()
        lift(from = 200f, to = 300f, millis = 100)
        assertEquals("the finger is still down", Phase.Idle, pull.phase)
        assertFalse(letGo())
        lift(from = 0f, to = 20f, millis = 100)
        assertTrue(pull.isHeld)
        assertFalse(pull.isDropped)
    }

    // The upper half of a phone held upright

    private fun offerSplit() {
        pull.splitHeight = 914f
    }

    @Test
    fun theFingerInTheUpperHalfHasThePageLandThere() {
        offerSplit()
        lift(from = 0f, to = 400f, millis = 1_000)
        assertNull("just below the middle", pull.target)
        assertTrue("but it shows already", pull.nearness > 0.9f)
        lift(from = 400f, to = 420f, millis = 200)
        assertEquals(DropTarget.Split, pull.target)
        assertEquals(1f, pull.nearness, 0f)
        assertFalse("the switcher doesn't open", letGo(after = 100))
        assertEquals(Phase.Landing, pull.phase)
        assertNull(pull.target)
        pull.finish()
        assertTrue(pull.isIdle)
    }

    @Test
    fun aLittleBelowTheMiddleItStillHasIt() {
        offerSplit()
        lift(from = 0f, to = 420f, millis = 1_000)
        lift(from = 420f, to = 375f, millis = 300)
        assertEquals("a little slack", DropTarget.Split, pull.target)
        lift(from = 375f, to = 355f, millis = 200)
        assertNull(pull.target)
        assertTrue("the switcher, as ever", letGo(after = 100))
        assertEquals(Phase.Opening, pull.phase)
    }

    @Test
    fun aFlickIsTheSwitcherHoweverFarItGoes() {
        offerSplit()
        lift(from = 0f, to = 600f, millis = 200)
        assertNull(pull.target)
        assertTrue(letGo())
        assertEquals(Phase.Opening, pull.phase)
    }

    @Test
    fun aFastFingerIsTakenOnceItStops() {
        offerSplit()
        lift(from = 0f, to = 600f, millis = 200)
        assertNotNull(pull.passedAt)
        pull.rest()
        assertEquals(DropTarget.Split, pull.target)
        assertNull(pull.passedAt)
        assertFalse(letGo(after = 100))
        assertEquals(Phase.Landing, pull.phase)
    }

    @Test
    fun aFlickUpFromOverTheHalfIsTheSwitcherToo() {
        offerSplit()
        lift(from = 0f, to = 420f, millis = 1_000)
        assertEquals(DropTarget.Split, pull.target)
        lift(from = 420f, to = 600f, millis = 100)
        assertTrue(letGo())
        assertEquals(Phase.Opening, pull.phase)
    }

    @Test
    fun aQuickMoveDownCallsItOffFromThereAsWell() {
        offerSplit()
        lift(from = 0f, to = 600f, millis = 1_000)
        lift(from = 600f, to = 450f, millis = 100)
        assertEquals(DropTarget.Split, pull.target)
        assertFalse(letGo())
        assertEquals(Phase.Returning, pull.phase)
    }

    @Test
    fun whereThereIsNoRoomForASplitNothingIsOffered() {
        lift(from = 0f, to = 700f, millis = 1_000)
        assertNull(pull.target)
        assertEquals(0f, pull.nearness, 0f)
        assertTrue(letGo(after = 100))
        assertEquals(Phase.Opening, pull.phase)
    }

    // And its top, to float at

    private fun offerFloat() {
        offerSplit()
        pull.floatWidth = 411f
    }

    private fun moveAcross(
        to: Float,
        up: Float,
    ) {
        now += 100
        pull.lift(Offset(to, -up), from = Offset(200f, 860f), timeMillis = now, downMillis = 1_000L)
    }

    @Test
    fun furtherUpInTheMiddleItIsToFloat() {
        offerFloat()
        lift(from = 0f, to = 500f, millis = 1_000)
        assertEquals("still the half", DropTarget.Split, pull.target)
        lift(from = 500f, to = 575f, millis = 300)
        assertEquals(DropTarget.Float, pull.target)
        assertFalse(letGo(after = 100))
        assertEquals(Phase.Landing, pull.phase)
        assertNull(pull.target)
        assertEquals("where it lands", DropTarget.Float, pull.lastTarget)
    }

    @Test
    fun aLittleFurtherDownItStillFloatsAndThenItIsTheHalfAgain() {
        offerFloat()
        lift(from = 0f, to = 575f, millis = 1_000)
        lift(from = 575f, to = 540f, millis = 300)
        assertEquals("a little slack", DropTarget.Float, pull.target)
        lift(from = 540f, to = 525f, millis = 200)
        assertEquals(DropTarget.Split, pull.target)
        lift(from = 525f, to = 540f, millis = 200)
        assertEquals("and to take it again", DropTarget.Split, pull.target)
    }

    @Test
    fun towardTheSidesOfTheTopItIsTheHalf() {
        offerFloat()
        lift(from = 0f, to = 600f, millis = 1_000)
        assertEquals(DropTarget.Float, pull.target)
        moveAcross(to = 135f, up = 600f)
        assertEquals("a little slack", DropTarget.Float, pull.target)
        moveAcross(to = 150f, up = 600f)
        assertEquals(DropTarget.Split, pull.target)
        moveAcross(to = 135f, up = 600f)
        assertEquals(DropTarget.Split, pull.target)
        moveAcross(to = 110f, up = 600f)
        assertEquals(DropTarget.Float, pull.target)
    }

    @Test
    fun aFlickToTheTopIsTheSwitcherToo() {
        offerFloat()
        lift(from = 0f, to = 700f, millis = 200)
        assertNull(pull.target)
        pull.rest()
        assertEquals("once it stops", DropTarget.Float, pull.target)
    }

    @Test
    fun aPageThatCannotFloatHasTheHalfAlone() {
        offerSplit()
        lift(from = 0f, to = 650f, millis = 1_000)
        assertEquals(DropTarget.Split, pull.target)
    }

    // The sides of a large screen

    private fun offerSides(floats: Boolean = true) {
        pull.sides = SideTargets(PaneArea(1000f, 800f), splits = true, floats = floats)
    }

    private fun carryTo(
        x: Float,
        y: Float,
    ) {
        now += 1_000
        pull.lift(Offset(x - 500f, y - 760f), from = Offset(500f, 760f), timeMillis = now, downMillis = 1_000L)
        pull.rest()
    }

    @Test
    fun aLargeScreenHasTargetsAtItsSidesFurtherUp() {
        offerSides()
        carryTo(500f, 700f)
        carryTo(100f, 600f)
        assertNull("too low", pull.target)
        assertEquals(0f, pull.nearness, 0f)
        carryTo(100f, 150f)
        assertEquals(DropTarget.SplitLeft, pull.target)
        assertEquals(1f, pull.nearness, 0f)
        carryTo(900f, 150f)
        assertEquals(DropTarget.SplitRight, pull.target)
        carryTo(960f, 400f)
        assertEquals(DropTarget.FloatRight, pull.target)
        carryTo(40f, 400f)
        assertEquals(DropTarget.FloatLeft, pull.target)
        carryTo(500f, 400f)
        assertNull("the middle is the switcher's", pull.target)
    }

    @Test
    fun aSideLetsGoALittleFurtherIn() {
        offerSides()
        carryTo(500f, 700f)
        carryTo(310f, 150f)
        assertNull(pull.target)
        carryTo(290f, 150f)
        assertEquals(DropTarget.SplitLeft, pull.target)
        carryTo(320f, 150f)
        assertEquals(DropTarget.SplitLeft, pull.target)
        carryTo(340f, 150f)
        assertNull(pull.target)
    }

    @Test
    fun withoutAWindowTheEdgeIsThePanes() {
        offerSides(floats = false)
        carryTo(500f, 700f)
        carryTo(40f, 400f)
        assertEquals(DropTarget.SplitLeft, pull.target)
    }
}
