package org.iloni.fetch.ui.settings

import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where a dropdown's options open: beside their row, and always inside the window. */
class DropdownPositionTest {
    private val position = DropdownPosition(margin = 10, gap = 8)

    /** The top of options 160 high, without their margin, for a row 50 high at [rowTop]. */
    private fun top(
        rowTop: Int,
        windowHeight: Int,
    ) = 10 +
        position
            .calculatePosition(
                IntRect(0, rowTop, 300, rowTop + 50),
                IntSize(400, windowHeight),
                LayoutDirection.Ltr,
                IntSize(200, 180),
            ).y

    @Test
    fun theOptionsOpenBelowOrAboveNearTheBottom() {
        assertEquals(158, top(rowTop = 100, windowHeight = 800))
        assertFalse(position.above)
        assertEquals(700 - 8 - 160, top(rowTop = 700, windowHeight = 800))
        assertTrue(position.above)
    }

    @Test
    fun aShortWindowKeepsThemInside() {
        assertEquals(0, top(rowTop = 140, windowHeight = 300))
        assertTrue(position.above)
        assertEquals(140, top(rowTop = 100, windowHeight = 300))
        assertFalse(position.above)
        assertEquals("their start shows when they are taller than the window", 0, top(rowTop = 20, windowHeight = 120))
    }
}
