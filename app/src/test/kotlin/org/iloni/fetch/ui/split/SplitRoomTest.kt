package org.iloni.fetch.ui.split

import org.iloni.fetch.tier.LayoutTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** How two panes lie in a window, and which windows have room for them (spec: Split view). */
class SplitRoomTest {
    private fun phone(
        width: Float,
        height: Float,
    ) = SplitRoom.of(LayoutTier.Compact, SplitWindow(width, height, insetTop = 24f, foot = 104f))

    @Test
    fun aLargeScreenAlwaysHasThemSideBySide() {
        val wide = SplitRoom.of(LayoutTier.Expanded, SplitWindow(1000f, 800f))
        assertEquals(SplitAxis.Across, wide.axis)
        assertEquals(0.28f, wide.leastShare, 0.001f)
        val narrow = SplitRoom.of(LayoutTier.Expanded, SplitWindow(530f, 800f))
        assertTrue(narrow.fits)
        assertEquals("a little smaller than they should be", 0.4f, narrow.leastShare, 0.001f)
    }

    @Test
    fun aPhoneHeldUprightHasOneAboveTheOther() {
        val room = phone(412f, 892f)
        assertEquals(SplitAxis.Down, room.axis)
        assertTrue(room.fits)
        assertEquals("180 dp in sight and half the gap", 186f / 764f, room.leastShare, 0.001f)
    }

    @Test
    fun aPhoneOnItsSideHasThemSideBySide() {
        val room = phone(892f, 412f)
        assertEquals(SplitAxis.Across, room.axis)
        assertTrue(room.fits)
        assertEquals("240 dp, the margin and half the gap", 256f / 892f, room.leastShare, 0.001f)
        assertTrue(phone(560f, 412f).fits)
    }

    @Test
    fun aWindowTooSmallForTwoHasRoomForOne() {
        assertFalse("half of an upright phone", phone(412f, 440f).fits)
        assertFalse("wider than tall, but no phone on its side", phone(412f, 300f).fits)
        val cut = SplitWindow(560f, 412f, insetLeft = 40f, insetRight = 40f, foot = 104f)
        assertFalse("a cutout takes its part", SplitRoom.of(LayoutTier.Compact, cut).fits)
    }

    @Test
    fun aShareIsKeptWithinTheLeastSizesOnlyWhereItIsShown() {
        val upright = phone(412f, 892f)
        assertEquals(0.5f, upright.clamp(0.5f))
        assertEquals(upright.leastShare, upright.clamp(0.1f))
        assertEquals(1f - upright.leastShare, upright.clamp(0.9f))
        assertEquals("nothing is shown", 0.1f, phone(412f, 300f).clamp(0.1f))
    }
}
