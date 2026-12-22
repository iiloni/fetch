package org.iloni.fetch.ui.split

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.iloni.fetch.browser.SplitSide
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
        assertEquals(Rect(8f, 40f, 493f, 792f), area.bounds(PanePose.pane(SplitSide.Left, 0.5f)))
        assertEquals(Rect(507f, 40f, 992f, 792f), area.bounds(PanePose.pane(SplitSide.Right, 0.5f)))
    }

    @Test
    fun withoutAStatusBarThePanesStillStandClearOfTheTop() {
        assertEquals(8f, area.copy(insetTop = 0f).bounds(PanePose.pane(SplitSide.Left, 0.5f)).top)
    }

    @Test
    fun aClosedPaneIsALineAtItsEdge() {
        for (side in SplitSide.entries) {
            val closed = area.bounds(PanePose.closed(side))
            assertEquals(0f, closed.width)
            assertTrue(if (side == SplitSide.Left) closed.left <= 8f else closed.left >= 992f)
        }
    }

    @Test
    fun aPageAtRestIsDrawnAsItIs() {
        val pane = PanePose.pane(SplitSide.Right, 0.6f)
        val frame = area.frame(rest = pane, pose = pane)
        assertEquals(1f, frame.scale)
        assertEquals(Offset.Zero, frame.shift)
        assertEquals(0f, frame.strain)
        assertEquals(area.bounds(pane).width, frame.clip.width, 0.01f)
    }

    @Test
    fun aPageOnItsWayCoversItsPlaceWithoutBeingStretched() {
        val full = area.bounds(PanePose.Full)
        val pose = PanePose.pane(SplitSide.Left, 0.5f)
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
        val rest = PanePose.pane(SplitSide.Left, 0.5f)
        val strains =
            listOf(
                0.5f,
                0.52f,
                0.56f,
                0.62f,
            ).map { area.frame(rest, PanePose.pane(SplitSide.Left, it)).strain }
        assertEquals(strains.sorted(), strains)
        assertEquals(4, strains.toSet().size)
    }

    @Test
    fun theDividerKeepsBothPanesWideEnough() {
        val min = minPaneShare(width = 1000f, minPane = 280f)
        assertEquals(DividerEnd.Keep(0.28f), settleDivider(0.2f, min))
        assertEquals(DividerEnd.Keep(0.62f), settleDivider(0.62f, min))
        assertEquals(1f - 0.28f, (settleDivider(0.8f, min) as DividerEnd.Keep).ratio, 0.001f)
        assertEquals("held by the middle", DividerEnd.Keep(0.5f), settleDivider(0.515f, min))
    }

    @Test
    fun pastTheEdgeThePaneThereIsDismissed() {
        val min = minPaneShare(width = 1000f, minPane = 280f)
        assertEquals(DividerEnd.Dismiss(SplitSide.Left), settleDivider(0.1f, min))
        assertEquals(DividerEnd.Dismiss(SplitSide.Right), settleDivider(0.95f, min))
    }

    @Test
    fun inANarrowWindowTwoPanesAlwaysFit() {
        assertEquals(0.4f, minPaneShare(width = 500f, minPane = 280f))
        assertEquals(DividerEnd.Keep(0.5f), settleDivider(0.5f, 0.4f))
    }

    @Test
    fun aTabNearsASideOnlyOnceItIsOutOfTheStrip() {
        val strip = 760f
        assertNull("still in the strip", splitApproach(Offset(950f, strip), area, strip, reach = 72f))
        assertNull("in the middle", splitApproach(Offset(500f, 300f), area, strip, reach = 72f))
        assertEquals(SplitApproach(SplitSide.Right, 1f), splitApproach(Offset(950f, 300f), area, strip, reach = 72f))
        assertEquals(SplitApproach(SplitSide.Left, 1f), splitApproach(Offset(20f, 300f), area, strip, reach = 72f))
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
}
