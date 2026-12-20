package org.iloni.fetch.ui.bar

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The Expanded tier's strip geometry: chip widths and keeping the active tab in view. */
class TabStripModelTest {
    @Test
    fun aFewTabsShareTheStripUpToTheirMaximum() {
        assertEquals(TAB_CHIP_MAX, tabChipWidth(viewport = 700.dp, count = 1, gap = 4.dp))
        assertEquals(TAB_CHIP_MAX, tabChipWidth(viewport = 700.dp, count = 2, gap = 4.dp))
        // Three chips and two gaps fill 700 dp exactly.
        assertEquals(230.67f, tabChipWidth(viewport = 700.dp, count = 3, gap = 4.dp).value, 0.01f)
    }

    @Test
    fun manyTabsStopAtTheirMinimumAndTheStripScrolls() {
        assertEquals(TAB_CHIP_MIN, tabChipWidth(viewport = 700.dp, count = 12, gap = 4.dp))
        assertEquals(TAB_CHIP_MIN, tabChipWidth(viewport = 80.dp, count = 1, gap = 4.dp))
        assertEquals(TAB_CHIP_MAX, tabChipWidth(viewport = 700.dp, count = 0, gap = 4.dp))
    }

    @Test
    fun aChipInViewLeavesTheStripWhereItIs() {
        // Chips 100 px wide, 10 px apart, in a 500 px strip scrolled to 220.
        assertEquals(220, target(index = 3, current = 220))
        assertEquals(220, target(index = 5, current = 220))
    }

    @Test
    fun aChipBeforeTheViewScrollsBackWithAPeekOfItsNeighbor() {
        assertEquals(330 - 32, target(index = 3, current = 400))
        assertEquals(0, target(index = 0, current = 400))
    }

    @Test
    fun aChipAfterTheViewScrollsOnUntilItsEndIsInViewWithAPeek() {
        // Chip 7 spans 770..870; with a 32 px peek its end must reach 902 - 500.
        assertEquals(870 + 32 - 500, target(index = 7, current = 0))
    }

    @Test
    fun aPartlyHiddenChipIsBroughtFullyIntoView() {
        // Chip 4 spans 440..540; the view ends at 520.
        assertEquals(540 + 32 - 500, target(index = 4, current = 20))
    }

    @Test
    fun aNarrowStripShrinksThePeekRatherThanHidingTheChip() {
        // Only 20 px either side of a 100 px chip in a 140 px strip.
        assertEquals(770 + 100 + 20 - 140, target(index = 7, current = 0, viewport = 140))
        // A chip wider than the strip lines up its start.
        assertEquals(770, target(index = 7, current = 0, viewport = 80))
    }

    @Test
    fun theMonogramIsTheHostsFirstLetterOrDigit() {
        assertEquals("E", monogramOf(TabStripItem("1", "Example Domain", isActive = false, host = "example.com")))
        assertEquals("9", monogramOf(TabStripItem("1", "", isActive = false, host = "9gag.com")))
        assertEquals("K", monogramOf(TabStripItem("1", "  kotlin flows", isActive = false)))
        assertNull(monogramOf(TabStripItem("1", "", isActive = true)))
    }

    @Test
    fun theUrlPillTakesAShareOfTheRowWithinBounds() {
        assertEquals(320.dp, expandedUrlPillWidth(700.dp))
        assertEquals(400.dp, expandedUrlPillWidth(1000.dp))
        assertEquals(440.dp, expandedUrlPillWidth(1600.dp))
        // Never wider than the row itself.
        assertEquals(300.dp, expandedUrlPillWidth(300.dp))
    }

    private fun target(
        index: Int,
        current: Int,
        viewport: Int = 500,
    ) = stripScrollTarget(
        index = index,
        chipPx = 100,
        gapPx = 10,
        viewportPx = viewport,
        currentPx = current,
        peekPx = 32,
    )
}
