package org.iloni.fetch.ui.bar

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.LayoutDirection
import org.iloni.fetch.core.data.settings.CollapseStrategy
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.tier.LayoutTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** Swipes on the pill and the bar's state machine, without a screen. */
class PillGesturesTest {
    private val policy =
        PillSwipePolicy(
            sideDistance = 100f,
            upDistance = 60f,
            downDistance = 40f,
            flingVelocity = 1000f,
            flingMinDistance = 20f,
            stretch = 30f,
            restSlack = 24f,
        )

    private fun swipe(
        dx: Float = 0f,
        dy: Float = 0f,
        velocity: Offset = Offset.Zero,
        hasPrevious: Boolean = true,
        hasNext: Boolean = true,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
    ): PillSwipe {
        val drag = Offset(dx, dy)
        return resolvePillSwipe(PillDragAxis.of(drag), drag, policy, hasPrevious, hasNext, layoutDirection, velocity)
    }

    // Direction

    @Test
    fun aDragLocksToTheWayItMostlyWent() {
        assertEquals(PillDragAxis.Horizontal, PillDragAxis.of(Offset(-30f, 10f)))
        assertEquals(PillDragAxis.Horizontal, PillDragAxis.of(Offset(30f, -29f)))
        assertEquals(PillDragAxis.Up, PillDragAxis.of(Offset(10f, -30f)))
        // Diagonal ties go to the vertical, so an upward flick is never read as a tab swipe.
        assertEquals(PillDragAxis.Up, PillDragAxis.of(Offset(20f, -20f)))
        assertEquals(PillDragAxis.Down, PillDragAxis.of(Offset(5f, 30f)))
    }

    @Test
    fun draggingTowardTheStartBringsTheNextTab() {
        assertEquals(PillSwipe.Next, swipe(dx = -120f))
        assertEquals(PillSwipe.Previous, swipe(dx = 120f))
    }

    @Test
    fun rightToLeftLayoutsMirrorTheDirection() {
        assertEquals(PillSwipe.Next, swipe(dx = 120f, layoutDirection = LayoutDirection.Rtl))
        assertEquals(PillSwipe.Previous, swipe(dx = -120f, layoutDirection = LayoutDirection.Rtl))
    }

    // Holding

    @Test
    fun aDragRestsOnceItStaysNearOneSpotForLongEnough() {
        val rest = DragRest(slack = 10f, restMillis = 400)
        assertEquals("nowhere to rest yet", null, rest.left(0))
        rest.moved(Offset(0f, -50f), time = 100, counts = false)
        assertEquals(null, rest.left(100))
        rest.moved(Offset(0f, -60f), time = 200, counts = true)
        assertEquals(400L, rest.left(200))
        // A finger never keeps quite still.
        rest.moved(Offset(4f, -66f), time = 500, counts = true)
        assertEquals(100L, rest.left(500))
        assertTrue(rest.left(650)!! < 0)
    }

    @Test
    fun movingOnOrBackStartsTheRestAfresh() {
        val rest = DragRest(slack = 10f, restMillis = 400)
        rest.moved(Offset(0f, -60f), time = 0, counts = true)
        rest.moved(Offset(0f, -90f), time = 300, counts = true)
        assertEquals(400L, rest.left(300))
        rest.moved(Offset(0f, -30f), time = 500, counts = false)
        assertEquals(null, rest.left(900))
        rest.moved(Offset(0f, -61f), time = 900, counts = true)
        assertEquals(400L, rest.left(900))
    }

    @Test
    fun aCreepingFingerNeverStartsTheWaitOver() {
        val rest = DragRest(slack = 10f, restMillis = 400)
        // 2 px every 100 ms: 8 px in the time of a hold, though 12 px from where it began.
        repeat(7) { rest.moved(Offset(0f, -60f - 2f * it), time = 100L * it, counts = true) }
        assertEquals(-100L, rest.left(600))
        // Twice as fast it is out of reach of where it was, but only of that.
        val faster = DragRest(slack = 10f, restMillis = 400)
        repeat(7) { faster.moved(Offset(0f, -60f - 4f * it), time = 100L * it, counts = true) }
        assertEquals(200L, faster.left(600))
    }

    @Test
    fun theSwipeCountsTowardTheHoldButTheFingerMustStillRest() {
        // Touched at 0: a quick swipe leaves the rest of the 400 ms, a slow one a rest of its own.
        val quick = DragRest(slack = 10f, restMillis = 200, notBefore = 400)
        quick.moved(Offset(0f, -60f), time = 120, counts = true)
        assertEquals(280L, quick.left(120))
        val slow = DragRest(slack = 10f, restMillis = 200, notBefore = 400)
        slow.moved(Offset(0f, -60f), time = 350, counts = true)
        assertEquals(200L, slow.left(350))
    }

    // Thresholds

    @Test
    fun aShortSlowSwipeDoesNothing() {
        assertEquals(PillSwipe.None, swipe(dx = -99f))
        assertEquals(PillSwipe.None, swipe(dy = -59f))
    }

    @Test
    fun aFlickCommitsAShorterSwipe() {
        assertEquals(PillSwipe.Next, swipe(dx = -30f, velocity = Offset(-1500f, 0f)))
        assertEquals(PillSwipe.Up, swipe(dy = -25f, velocity = Offset(0f, -1200f)))
    }

    @Test
    fun aFlickMustTravelAndGoTheSameWay() {
        // Too short: a jittery tap.
        assertEquals(PillSwipe.None, swipe(dx = -15f, velocity = Offset(-3000f, 0f)))
        // Flicked back the other way at release.
        assertEquals(PillSwipe.None, swipe(dx = -40f, velocity = Offset(2000f, 0f)))
        assertEquals(PillSwipe.None, swipe(dy = -30f, velocity = Offset(0f, 2000f)))
    }

    @Test
    fun theEndsOfTheTabsGoNowhere() {
        assertEquals(PillSwipe.None, swipe(dx = -150f, hasNext = false))
        assertEquals(PillSwipe.None, swipe(dx = 150f, hasPrevious = false))
        assertEquals(PillSwipe.Previous, swipe(dx = 150f, hasNext = false))
    }

    @Test
    fun swipingUpFarEnoughCommits() {
        assertEquals(PillSwipe.Up, swipe(dy = -60f, hasPrevious = false, hasNext = false))
    }

    @Test
    fun swipingDownCommitsFarEnoughOrFlicked() {
        assertEquals(PillSwipe.None, swipe(dy = 39f))
        assertEquals(PillSwipe.Down, swipe(dy = 40f))
        assertEquals(PillSwipe.Down, swipe(dy = 25f, velocity = Offset(0f, 1200f)))
        assertEquals(PillSwipe.None, swipe(dy = 15f, velocity = Offset(0f, 3000f)))
        assertEquals(PillSwipe.None, swipe(dy = 30f, velocity = Offset(0f, -2000f)))
    }

    // Feedback

    @Test
    fun thePillFollowsTheFingerTowardATab() {
        val axis = PillDragAxis.Horizontal
        assertEquals(
            Offset(-80f, 0f),
            pillDragOffset(axis, Offset(-80f, 4f), policy, hasPrevious = true, hasNext = true),
        )
    }

    @Test
    fun pastTheLastTabThePillOnlyStretches() {
        val offset =
            pillDragOffset(PillDragAxis.Horizontal, Offset(-300f, 0f), policy, hasPrevious = true, hasNext = false)
        assertTrue(offset.x < 0f)
        assertTrue("stays inside the stretch limit", abs(offset.x) < policy.stretch)
    }

    @Test
    fun liftingThePillResistsAndNeverDropsBelowRest() {
        val lifted = pillDragOffset(PillDragAxis.Up, Offset(0f, -200f), policy, hasPrevious = false, hasNext = false)
        assertEquals(0f, lifted.x)
        assertTrue(lifted.y < 0f && abs(lifted.y) < policy.stretch)
        val pulledDown = pillDragOffset(PillDragAxis.Up, Offset(0f, 40f), policy, hasPrevious = false, hasNext = false)
        assertEquals(0f, pulledDown.y)
    }

    @Test
    fun loweringThePillResistsAndNeverRisesAboveRest() {
        val lowered = pillDragOffset(PillDragAxis.Down, Offset(0f, 200f), policy, hasPrevious = false, hasNext = false)
        assertTrue(lowered.y > 0f && lowered.y < policy.stretch)
        val back = pillDragOffset(PillDragAxis.Down, Offset(0f, -40f), policy, hasPrevious = false, hasNext = false)
        assertEquals(Offset.Zero, back)
    }

    @Test
    fun rubberBandGrowsWithDistanceAndNeverReachesItsLimit() {
        assertEquals(0f, rubberBand(0f, 30f))
        val near = rubberBand(20f, 30f)
        val far = rubberBand(2_000f, 30f)
        assertTrue(near in 0f..20f)
        assertTrue(far > near && far < 30f)
        assertEquals(-near, rubberBand(-20f, 30f))
        assertEquals(0f, rubberBand(20f, 0f))
    }

    // The bar's states

    @Test
    fun editingWinsOverFindingAndBothOverCollapse() {
        assertEquals(BarMode.Editing, barMode(editing = true, finding = true, collapsed = true))
        assertEquals(BarMode.FindInPage, barMode(editing = false, finding = true, collapsed = true))
        assertEquals(BarMode.Collapsed, barMode(editing = false, finding = false, collapsed = true))
        assertEquals(BarMode.Browsing, barMode(editing = false, finding = false, collapsed = false))
    }

    @Test
    fun findInPageKeepsTheFullPillAtHome() {
        CollapseStrategy.entries.forEach { strategy ->
            val compact = pillPlacement(LayoutTier.Compact, BarMode.FindInPage, strategy, UrlPillSide.Right)
            assertEquals(PillPlacement(0f, mini = false, hidden = false), compact)
            val expanded = pillPlacement(LayoutTier.Expanded, BarMode.FindInPage, strategy, UrlPillSide.Left)
            assertEquals(-1f, expanded.bias)
            assertFalse(expanded.mini || expanded.hidden)
        }
    }
}
