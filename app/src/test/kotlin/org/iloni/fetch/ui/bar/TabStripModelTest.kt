package org.iloni.fetch.ui.bar

import androidx.compose.ui.unit.dp
import org.iloni.fetch.core.data.tabs.TabGroupColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
        assertEquals(TAB_CHIP_MAX, tabChipWidth(viewport = 700.dp, count = 0, gap = 4.dp))
    }

    @Test
    fun aChipIsNeverWiderThanTheStrip() {
        // Narrower than the minimum, so the active chip's close control stays in view.
        assertEquals(80.dp, tabChipWidth(viewport = 80.dp, count = 1, gap = 4.dp))
        assertEquals(80.dp, tabChipWidth(viewport = 80.dp, count = 5, gap = 4.dp))
    }

    @Test
    fun theLabelsOfGroupsTakeTheirRoomFromTheChips() {
        assertEquals(198.dp, tabChipWidth(viewport = 500.dp, count = 2, gap = 4.dp, taken = 100.dp))
        assertEquals(TAB_CHIP_MIN, tabChipWidth(viewport = 500.dp, count = 4, gap = 4.dp, taken = 100.dp))
    }

    @Test
    fun aGroupsTabsStandAfterItsLabelAndACollapsedOneKeepsOnlyThoseOnScreen() {
        fun keys(
            collapsed: Boolean,
            active: String,
            split: String? = null,
        ): List<String> {
            val group = TabStripGroup("g", "Work", TabGroupColor.Teal, collapsed, count = 3)
            val other = TabStripGroup("h", "", TabGroupColor.Rose, isCollapsed = false, count = 1)
            val groups = mapOf("b" to group, "c" to group, "d" to group, "e" to other)
            return stripEntries(
                listOf("a", "b", "c", "d", "e", "f").map {
                    TabStripItem(it, it, isActive = it == active, inSplit = it == split, group = groups[it])
                },
            ).map { it.key }
        }
        assertEquals(listOf("a", "group:g", "b", "c", "d", "group:h", "e", "f"), keys(collapsed = false, active = "a"))
        assertEquals(listOf("a", "group:g", "group:h", "e", "f"), keys(collapsed = true, active = "a"))
        assertEquals(listOf("a", "group:g", "c", "group:h", "e", "f"), keys(collapsed = true, active = "c"))
        assertEquals(
            listOf("a", "group:g", "c", "d", "group:h", "e", "f"),
            keys(collapsed = true, active = "c", split = "d"),
        )
    }

    /** The window has the focus over a page that is on screen all the same. */
    @Test
    fun aCollapsedGroupKeepsAFloatingTabAndTheOneUnderItInSight() {
        val group = TabStripGroup("g", "Work", TabGroupColor.Teal, isCollapsed = true, count = 4)
        val tabs =
            listOf(
                TabStripItem("hidden", "", isActive = false, group = group),
                TabStripItem("floating", "", isActive = true, isFloating = true, group = group),
                TabStripItem("stage", "", isActive = false, isOnStage = true, group = group),
            )
        assertEquals(listOf("group:g", "floating", "stage"), stripEntries(tabs).map { it.key })
        val parked = tabs.map { it.copy(isActive = it.id == "stage") }
        assertEquals(listOf("group:g", "floating", "stage"), stripEntries(parked).map { it.key })
    }

    @Test
    fun entriesOfDifferentWidthsKeepTheirPlaces() {
        val layout = StripLayout(extents = listOf(110, 60, 110), gapPx = 10)
        assertEquals(listOf(0, 110, 170), List(3, layout::start))
        assertEquals(115, layout.scrolled(index = 1, offset = 5))
        assertEquals(1 to 5, layout.entryAt(115))
        assertEquals(0 to 105, layout.entryAt(105))
        assertEquals(2 to 0, layout.entryAt(170))
        // The list can name an entry that has just gone.
        assertEquals(280, layout.start(4))
        assertEquals(listOf(100, 50, 100), List(3, layout::width))
    }

    @Test
    fun theStripsMinimumHoldsTheNewTabControlItsFeatherAndOneChip() {
        assertEquals(192.dp, tabStripMinWidth(inset = 4.dp, control = 48.dp))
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
    fun theUrlPillTakesAQuarterOfTheRowWithinBounds() {
        assertEquals(240.dp, expandedUrlPillWidth(700.dp))
        assertEquals(250.dp, expandedUrlPillWidth(1000.dp))
        assertEquals(320.dp, expandedUrlPillWidth(1600.dp))
        // Never wider than the row itself.
        assertEquals(200.dp, expandedUrlPillWidth(200.dp))
    }

    @Test
    fun theSlimmerUrlPillLeavesTheStripMoreOfFoldAndTabletRows() {
        // Rows inside the 16 dp gutters, and the strip's share beside a 12 dp gap. Before, the
        // pill took 40% of the row within 320..440 dp.
        val rows =
            mapOf(
                // The unfolded Fold at its default and largest display sizes.
                672.dp to 80.dp,
                488.dp to 12.dp,
                // A tablet in landscape and in portrait.
                1248.dp to 128.dp,
                768.dp to 80.dp,
            )
        val reserved = 12.dp + tabStripMinWidth(inset = 4.dp, control = 48.dp)
        for ((row, gained) in rows) {
            val before = (row * 0.4f).coerceIn(320.dp, 440.dp).coerceAtMost(row - 12.dp - 224.dp)
            val pill = expandedUrlPillWidth(row, reserved)
            assertTrue("$row: $pill", pill >= 240.dp)
            assertEquals("$row", gained.value, (before - pill).value, 0.01f)
        }
    }

    @Test
    fun theUrlPillGivesWayToTheStripInANarrowRow() {
        // A 400 dp row keeps 204 dp for the strip: New tab, its feather and one whole chip.
        assertEquals(196.dp, expandedUrlPillWidth(400.dp, reserved = 204.dp))
        // The unfolded Fold at its largest display size fits both at their minimums.
        assertEquals(240.dp, expandedUrlPillWidth(488.dp, reserved = 204.dp))
        // A roomy row keeps its share.
        assertEquals(250.dp, expandedUrlPillWidth(1000.dp, reserved = 204.dp))
        assertEquals(0.dp, expandedUrlPillWidth(150.dp, reserved = 204.dp))
    }

    private fun target(
        index: Int,
        current: Int,
        viewport: Int = 500,
    ) = stripScrollTarget(
        startPx = index * 110,
        chipPx = 100,
        viewportPx = viewport,
        currentPx = current,
        peekPx = 32,
    )
}
