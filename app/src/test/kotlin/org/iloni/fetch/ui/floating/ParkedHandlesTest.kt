package org.iloni.fetch.ui.floating

import androidx.compose.ui.unit.dp
import org.iloni.fetch.ui.window.ScreenEdge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where the handles of parked windows go, so that none lies on another. */
class ParkedHandlesTest {
    private fun at(
        floating: ScreenEdge? = null,
        console: ScreenEdge? = null,
        sheet: ScreenEdge? = null,
    ) = parkedHandles(floating, console, sheet)

    @Test
    fun oneAloneIsInTheMiddle() {
        for (edge in ScreenEdge.entries) {
            assertEquals(ParkedHandles(), at(floating = edge))
            assertEquals(ParkedHandles(), at(console = edge))
            assertEquals(ParkedHandles(), at(sheet = edge))
        }
    }

    @Test
    fun atOppositeEdgesBothAreInTheMiddle() {
        assertEquals(ParkedHandles(), at(floating = ScreenEdge.Left, console = ScreenEdge.Right))
        assertEquals(ParkedHandles(), at(floating = ScreenEdge.Right, sheet = ScreenEdge.Left))
    }

    @Test
    fun atTheTopTheTwoAreBesideEachOther() {
        val both = at(floating = ScreenEdge.Top, console = ScreenEdge.Top)
        assertEquals(0.dp, both.floating + both.console)
        assertTrue(both.floating - both.console >= HANDLE)
        assertFalse(both.isCrowded)
    }

    @Test
    fun atASideTheLibrarysKeepsTheMiddle() {
        assertTrue(at(floating = ScreenEdge.Left, sheet = ScreenEdge.Left).floating <= -HANDLE)
        assertTrue(at(console = ScreenEdge.Left, sheet = ScreenEdge.Left).console <= -HANDLE)
        val both = at(floating = ScreenEdge.Right, console = ScreenEdge.Right)
        assertTrue(both.console - both.floating >= HANDLE)
    }

    @Test
    fun threeAtOneSideAreOneTooMany() {
        val all = at(ScreenEdge.Left, ScreenEdge.Left, ScreenEdge.Left)
        assertTrue(all.isCrowded)
        assertTrue("the two that stay are clear of each other", all.console - all.floating >= HANDLE)
        assertFalse(at(ScreenEdge.Left, ScreenEdge.Left, ScreenEdge.Right).isCrowded)
    }

    private companion object {
        /** As long as a handle is. */
        val HANDLE = 88.dp
    }
}
