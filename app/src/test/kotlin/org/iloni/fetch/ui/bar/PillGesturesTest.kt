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
            tabDistance = 100f,
            switcherDistance = 60f,
            flingVelocity = 1000f,
            flingMinDistance = 20f,
            stretch = 30f,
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
        assertEquals(PillDragAxis.None, PillDragAxis.of(Offset(5f, 30f)))
    }

    @Test
    fun draggingTowardTheStartBringsTheNextTab() {
        assertEquals(PillSwipe.NextTab, swipe(dx = -120f))
        assertEquals(PillSwipe.PreviousTab, swipe(dx = 120f))
    }

    @Test
    fun rightToLeftLayoutsMirrorTheDirection() {
        assertEquals(PillSwipe.NextTab, swipe(dx = 120f, layoutDirection = LayoutDirection.Rtl))
        assertEquals(PillSwipe.PreviousTab, swipe(dx = -120f, layoutDirection = LayoutDirection.Rtl))
    }

    // Thresholds

    @Test
    fun aShortSlowSwipeDoesNothing() {
        assertEquals(PillSwipe.None, swipe(dx = -99f))
        assertEquals(PillSwipe.None, swipe(dy = -59f))
    }

    @Test
    fun aFlickCommitsAShorterSwipe() {
        assertEquals(PillSwipe.NextTab, swipe(dx = -30f, velocity = Offset(-1500f, 0f)))
        assertEquals(PillSwipe.TabSwitcher, swipe(dy = -25f, velocity = Offset(0f, -1200f)))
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
        assertEquals(PillSwipe.PreviousTab, swipe(dx = 150f, hasNext = false))
    }

    @Test
    fun swipingUpFarEnoughOpensTheSwitcher() {
        assertEquals(PillSwipe.TabSwitcher, swipe(dy = -60f, hasPrevious = false, hasNext = false))
    }

    @Test
    fun aDownwardDragIsNeverASwipe() {
        assertEquals(PillSwipe.None, swipe(dy = 200f, velocity = Offset(0f, 5000f)))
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
