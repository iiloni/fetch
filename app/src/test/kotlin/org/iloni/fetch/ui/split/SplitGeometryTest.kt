package org.iloni.fetch.ui.split

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.boundingRect
import org.iloni.fetch.browser.ScreenSide
import org.iloni.fetch.browser.SplitSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SplitGeometryTest {
    private val area = PaneArea(width = 1000f, height = 800f, insetTop = 40f, margin = 8f, gap = 14f, corner = 16f)

    @Test
    fun aFullPageIsAllOfTheAreaBelowTheStatusBar() {
        assertEquals(Rect(0f, 40f, 1000f, 800f), area.bounds(PanePose.Full))
    }

    @Test
    fun thePanesShareTheWidthWithSpaceAroundAndBetweenThem() {
        assertEquals(Rect(8f, 40f, 493f, 792f), area.bounds(PanePose.pane(SplitSlot.First, 0.5f)))
        assertEquals(Rect(507f, 40f, 992f, 792f), area.bounds(PanePose.pane(SplitSlot.Second, 0.5f)))
    }

    @Test
    fun withoutAStatusBarThePanesStillStandClearOfTheTop() {
        assertEquals(8f, area.copy(insetTop = 0f).bounds(PanePose.pane(SplitSlot.First, 0.5f)).top)
    }

    @Test
    fun aClosedPaneIsALineAtItsEdge() {
        for (side in SplitSlot.entries) {
            val closed = area.bounds(PanePose.closed(side))
            assertEquals(0f, closed.width)
            assertTrue(if (side == SplitSlot.First) closed.left <= 8f else closed.left >= 992f)
        }
    }

    @Test
    fun aPageAtRestIsDrawnAsItIs() {
        val pane = PanePose.pane(SplitSlot.Second, 0.6f)
        val frame = area.frame(rest = pane, pose = pane)
        assertEquals(1f, frame.scale)
        assertEquals(Offset.Zero, frame.shift)
        assertEquals(0f, frame.strain)
        assertEquals(area.bounds(pane).width, frame.clip.width, 0.01f)
    }

    @Test
    fun aPageOnItsWayCoversItsPlaceWithoutBeingStretched() {
        val full = area.bounds(PanePose.Full)
        val pose = PanePose.pane(SplitSlot.First, 0.5f)
        val frame = area.frame(rest = null, pose = pose)
        val at = area.bounds(pose)
        assertTrue(full.width * frame.scale >= at.width && full.height * frame.scale >= at.height)
        assertEquals("what shows is just its place", at.width, frame.clip.width * frame.scale, 0.01f)
        assertEquals(at.height, frame.clip.height * frame.scale, 0.01f)
        assertEquals(at.center, full.center + frame.shift)
        assertEquals("as blurred as it gets", 1f, frame.strain)
    }

    @Test
    fun theBlurGrowsWithTheDistanceFromTheLayout() {
        val rest = PanePose.pane(SplitSlot.First, 0.5f)
        val strains =
            listOf(
                0.5f,
                0.52f,
                0.56f,
                0.62f,
            ).map { area.frame(rest, PanePose.pane(SplitSlot.First, it)).strain }
        assertEquals(strains.sorted(), strains)
        assertEquals(4, strains.toSet().size)
    }

    @Test
    fun theDividerKeepsBothPanesWideEnough() {
        val min = 0.28f
        assertEquals(DividerEnd.Keep(0.28f), settleDivider(0.2f, min))
        assertEquals(DividerEnd.Keep(0.62f), settleDivider(0.62f, min))
        assertEquals(1f - 0.28f, (settleDivider(0.8f, min) as DividerEnd.Keep).ratio, 0.001f)
        assertEquals("held by the middle", DividerEnd.Keep(0.5f), settleDivider(0.515f, min))
    }

    @Test
    fun pastTheEdgeThePaneThereIsDismissed() {
        val min = 0.28f
        assertEquals(DividerEnd.Dismiss(SplitSlot.First), settleDivider(0.1f, min))
        assertEquals(DividerEnd.Dismiss(SplitSlot.Second), settleDivider(0.95f, min))
    }

    @Test
    fun aShareAndItsPlaceAreEachOthersWayBack() {
        for (area in listOf(area, upright)) {
            for (share in listOf(0f, 0.1f, 0.25f, 0.5f, 0.8f, 0.85f, 0.9f, 1f)) {
                assertEquals(share, area.shareOf(area.along(share)), 0.0001f)
            }
            assertEquals(0f, area.shareOf(-50f))
            assertEquals(1f, area.shareOf(5000f))
        }
    }

    // One above the other

    private val upright =
        PaneArea(
            width = 400f,
            height = 900f,
            insetTop = 30f,
            margin = 4f,
            gap = 12f,
            corner = 16f,
            axis = SplitAxis.Down,
            foot = 100f,
        )

    @Test
    fun aFullPageIsTheSameWhicheverWayPanesWouldLie() {
        assertEquals(Rect(0f, 30f, 400f, 900f), upright.bounds(PanePose.Full))
    }

    @Test
    fun evenPanesShowTheSameHeightAboveTheBar() {
        val upper = upright.bounds(PanePose.pane(SplitSlot.First, 0.5f))
        val lower = upright.bounds(PanePose.pane(SplitSlot.Second, 0.5f))
        assertEquals(Rect(4f, 30f, 396f, 409f), upper)
        assertEquals("under the bar to the window's foot", Rect(4f, 421f, 396f, 896f), lower)
        assertEquals(upper.height, 900f - 100f - lower.top, 0.01f)
    }

    /** While the tab to go beside it is chosen: from the whole screen to exactly the pane it is to have. */
    @Test
    fun aPageDrawsBackToTheUpperPaneWithoutLeavingItsPlace() {
        val view =
            SplitView().apply {
                room = SplitRoom(SplitAxis.Down, 0.25f, margin = 4f, gap = 12f, foot = 100f)
                area = upright
            }
        assertEquals(Rect(0f, 0f, 400f, 900f), view.drawnBackBy(0f).boundingRect)
        val pane = upright.bounds(PanePose.pane(SplitSlot.First, 0.5f))
        val there = view.drawnBackBy(1f)
        assertEquals(pane, there.boundingRect)
        assertEquals(16f, there.topLeftCornerRadius.x)
        val feet = listOf(0f, 0.1f, 0.3f, 0.6f, 1f).map { view.drawnBackBy(it).bottom }
        assertEquals("only up", feet.sortedDescending(), feet)

        var amount by mutableFloatStateOf(1f)
        view.drawnBack = { amount }
        assertEquals(PanePose.pane(SplitSlot.First, 0.5f), view.targetOf(null, isActive = true, isClosing = false))
        amount = 0f
        assertEquals(PanePose.Full, view.targetOf(null, isActive = true, isClosing = false))
        assertEquals(
            "the one chosen has its own place",
            PanePose.pane(SplitSlot.Second, 0.5f),
            view.targetOf(SplitSlot.Second, isActive = true, isClosing = false),
        )
    }

    @Test
    fun withoutAStatusBarEvenPanesAreStillEven() {
        val bare = upright.copy(insetTop = 0f)
        val upper = bare.bounds(PanePose.pane(SplitSlot.First, 0.5f))
        val lower = bare.bounds(PanePose.pane(SplitSlot.Second, 0.5f))
        assertEquals(4f, upper.top)
        assertEquals(upper.height, 900f - 100f - lower.top, 0.01f)
        assertEquals("a full page has all of it", 0f, bare.bounds(PanePose.Full).top)
    }

    @Test
    fun aClosedPaneOneAboveTheOtherIsALineAtItsEdge() {
        val upper = upright.bounds(PanePose.closed(SplitSlot.First))
        val lower = upright.bounds(PanePose.closed(SplitSlot.Second))
        assertEquals(0f, upper.height)
        assertEquals(0f, lower.height)
        assertTrue("$upper $lower", upper.top <= 34f && lower.top >= 896f)
    }

    @Test
    fun aPaneOneAboveTheOtherIsCutOffAndNeverScaledOrBlurred() {
        val rest = PanePose.pane(SplitSlot.First, 0.5f)
        val laidOut = upright.bounds(rest)
        for (ratio in listOf(0.3f, 0.7f)) {
            val pose = PanePose.pane(SplitSlot.First, ratio)
            val frame = upright.frame(rest, pose)
            assertEquals(1f, frame.scale)
            assertEquals(0f, frame.strain)
            assertEquals("it hangs from its top", 0f, frame.clip.top)
            assertEquals(upright.bounds(pose).height, frame.clip.height, 0.01f)
            assertEquals("past its end with more room", ratio > 0.5f, frame.clip.bottom > laidOut.height)
        }
    }

    @Test
    fun theLowerPaneMovesWithItsTop() {
        val rest = PanePose.pane(SplitSlot.Second, 0.5f)
        val pose = PanePose.pane(SplitSlot.Second, 0.3f)
        val frame = upright.frame(rest, pose)
        assertEquals(upright.bounds(pose).top - upright.bounds(rest).top, frame.shift.y, 0.01f)
        assertEquals(0f, frame.shift.x)
        assertEquals(0f, frame.clip.top)
    }

    @Test
    fun aPageOnItsWayToAPaneBelowTheOtherKeepsItsTopAndItsLines() {
        val frame = upright.frame(rest = null, pose = PanePose.pane(SplitSlot.Second, 0.5f))
        assertEquals("only as much narrower as a pane is", 392f / 400f, frame.scale, 0.001f)
        assertEquals("below the status bar", 30f, frame.clip.top, 0.01f)
        assertEquals(475f, frame.clip.height * frame.scale, 0.01f)
    }

    @Test
    fun aTabNearsASideOnlyOnceItIsOutOfTheStrip() {
        val strip = 760f
        assertNull("still in the strip", splitApproach(Offset(950f, strip), area, strip, reach = 72f))
        assertNull("in the middle", splitApproach(Offset(500f, 300f), area, strip, reach = 72f))
        assertEquals(SplitApproach(SplitSlot.Second, 1f), splitApproach(Offset(950f, 300f), area, strip, reach = 72f))
        assertEquals(SplitApproach(SplitSlot.First, 1f), splitApproach(Offset(20f, 300f), area, strip, reach = 72f))
        val amounts = listOf(600f, 650f, 700f, 750f).map { splitApproach(Offset(it, 300f), area, strip, 72f)!!.amount }
        assertEquals("steadily nearer", amounts.sorted(), amounts)
    }

    @Test
    fun anArmedSideTakesALittleMoreToLetGoOf() {
        assertFalse(splitArms(0.5f, armed = false))
        assertTrue(splitArms(0.6f, armed = false))
        assertTrue(splitArms(0.5f, armed = true))
        assertFalse(splitArms(0.4f, armed = true))
    }

    // To float instead

    private fun floatsAt(
        x: Float,
        y: Float,
        armed: ScreenSide? = null,
    ) = floatApproach(Offset(x, y), area, armed, depth = 88f, slack = 16f)

    @Test
    fun theMiddleOfAnEdgeIsToFloatAt() {
        assertEquals(ScreenSide.Left, floatsAt(80f, 400f))
        assertEquals(ScreenSide.Right, floatsAt(920f, 400f))
        assertNull(floatsAt(90f, 400f))
        assertNull(floatsAt(500f, 400f))
        assertEquals("the middle 44% of the height", ScreenSide.Left, floatsAt(80f, 230f))
        assertNull(floatsAt(80f, 220f))
        assertNull(floatsAt(80f, 580f))
    }

    @Test
    fun onceThereItLetsGoALittleFurtherOut() {
        assertEquals(ScreenSide.Left, floatsAt(100f, 400f, armed = ScreenSide.Left))
        assertNull("not the other one's", floatsAt(100f, 400f, armed = ScreenSide.Right))
        assertNull(floatsAt(106f, 400f, armed = ScreenSide.Left))
        assertEquals(ScreenSide.Left, floatsAt(80f, 212f, armed = ScreenSide.Left))
    }

    @Test
    fun whatTheSystemHasOfAnEdgeComesOnTop() {
        val area = PaneArea(1000f, 400f, insetLeft = 50f, insetRight = 40f)

        fun at(x: Float) = floatApproach(Offset(x, 200f), area, armed = null, depth = 88f, slack = 16f)
        assertEquals(ScreenSide.Left, at(10f))
        assertEquals(ScreenSide.Left, at(130f))
        assertNull(at(140f))
        assertNull(at(870f))
        assertEquals(ScreenSide.Right, at(880f))
    }

    @Test
    fun aPageDrawsBackToAWindowsPlaceToo() {
        val view =
            SplitView().apply {
                room = SplitRoom(axis = SplitAxis.Down)
                area = upright
            }
        val window = PageStand(Rect(8f, 38f, 392f, 420f), corner = 30f)
        assertEquals(Rect(0f, 0f, 400f, 900f), view.drawnBackBy(0f, window).boundingRect)
        val there = view.drawnBackBy(1f, window)
        assertEquals(window.bounds, there.boundingRect)
        assertEquals(30f, there.topLeftCornerRadius.x, 0f)

        view.drawnBack = { 1f }
        view.stand = { window }
        val pose = view.targetOf(side = null, isActive = true, isClosing = false)
        assertEquals(window.bounds, view.area.bounds(pose))
        assertEquals(
            "laid out there where it is no pane's",
            window.bounds,
            view.area.bounds(view.restOf(SplitSlot.First, true)!!),
        )
    }
}
