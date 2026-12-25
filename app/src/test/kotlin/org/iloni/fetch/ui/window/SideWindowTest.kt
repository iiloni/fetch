package org.iloni.fetch.ui.window

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.iloni.fetch.core.data.settings.ExpandedBarStyle
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** How large a window at the side is and which side it takes, on the screens of the Expanded tier. */
class SideWindowTest {
    private fun size(
        width: Int,
        height: Int,
    ) = sideWindowSize(DpSize(width.dp, height.dp))

    @Test
    fun anUnfoldedPhoneKeepsTheLargerPartForThePage() {
        for ((width, height) in listOf(718 to 760, 800 to 678)) {
            val size = size(width, height)
            assertTrue("$size", size.width.value in 360f..420f)
            assertTrue("$size", size.width.value < width / 2f + 2)
        }
    }

    @Test
    fun aTabletGetsNoWiderThanAPhone() {
        assertEquals(DpSize(420.dp, 728.dp), size(1248, 728))
        assertEquals("all the height there is", 1208.dp, size(768, 1208).height)
    }

    @Test
    fun aNarrowOrLowRoomIsNeverOutgrown() {
        assertEquals(360.dp, size(488, 700).width)
        assertEquals(DpSize(300.dp, 200.dp), size(300, 200))
    }

    @Test
    fun itOpensOnThePillsSide() {
        val menu = Rect(900f, 0f, 1000f, 50f)
        for (side in UrlPillSide.entries) {
            assertEquals(side, sideWindowSide(ExpandedBarStyle.OneRow, side, menu, 1000))
        }
    }

    @Test
    fun onTheCardItOpensWhereTheMenuIs() {
        fun side(menu: Rect) = sideWindowSide(ExpandedBarStyle.TwoRows, UrlPillSide.Right, menu, 1000)
        assertEquals(UrlPillSide.Left, side(Rect(0f, 0f, 100f, 50f)))
        assertEquals(UrlPillSide.Right, side(Rect(900f, 0f, 1000f, 50f)))
        assertEquals("before it is laid out", UrlPillSide.Right, side(Rect.Zero))
    }
}
