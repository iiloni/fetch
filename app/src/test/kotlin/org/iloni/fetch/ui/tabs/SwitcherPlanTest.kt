package org.iloni.fetch.ui.tabs

import androidx.compose.ui.unit.IntRect
import org.iloni.fetch.browser.TabGroup
import org.iloni.fetch.core.data.tabs.TabGroupColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where the switcher puts tabs, in rows, and groups, across the whole width. */
class SwitcherPlanTest {
    @Test
    fun looseTabsFillRowsInOrder() {
        val plan = plan("a b c d e", columns = 4)
        val rows =
            plan.places
                .groupBy { it.bounds.top }
                .toSortedMap()
                .values
        assertEquals(
            listOf("abcd", "e"),
            rows.map { row ->
                row.sortedBy { it.bounds.left }.joinToString("") { it.key }
            },
        )
        // A width the columns cannot share evenly must not shuffle the rows.
        val uneven = switcherPlan(entries("a b c d e f g h i"), METRICS.copy(width = 1001, columns = 3))
        assertEquals(
            3,
            uneven.places
                .map { it.bounds.top }
                .distinct()
                .size,
        )
        assertEquals(1001, uneven.places.maxOf { it.bounds.right })
    }

    @Test
    fun aGroupTakesTheWholeWidthWithItsCardsInside() {
        val plan = plan("a G:b G:c G:d e", columns = 2)
        val group = plan.group("G")
        assertEquals(0, group.left)
        assertEquals(METRICS.width, group.right)
        for (key in listOf("b", "c", "d")) {
            val card = plan.of(key)
            assertTrue("$key lies on its group", card.left > group.left && card.right < group.right)
            assertTrue(card.top >= group.top + METRICS.header && card.bottom < group.bottom)
        }
        assertEquals(plan.of("b").top, plan.of("c").top)
        assertTrue(plan.of("d").top > plan.of("b").bottom)
        assertTrue("what follows starts below", plan.of("e").top > group.bottom)
    }

    @Test
    fun onATabletAGroupTakesTheWholeWidthTooInAsManyColumns() {
        val plan = plan("a G:b G:c G:d G:e G:f H:g h", columns = 4)
        for (id in listOf("G", "H")) {
            assertEquals(0, plan.group(id).left)
            assertEquals(METRICS.width, plan.group(id).right)
        }
        assertEquals("four beside each other", 1, listOf("b", "c", "d", "e").map { plan.of(it).top }.distinct().size)
        assertTrue(plan.of("f").top > plan.of("b").bottom)
        // Nothing stands beside a group, and what is around it keeps its order.
        assertTrue(plan.group("G").top > plan.of("a").bottom)
        assertTrue(plan.group("H").top > plan.group("G").bottom)
        assertTrue(plan.of("h").top > plan.group("H").bottom)
        assertEquals(0, plan.of("h").left)
    }

    @Test
    fun nothingOverlaps() {
        for (columns in 2..4) {
            val plan = plan("a G:b G:c G:d e H:f I:g I:h I:i I:j I:k I:l I:m n J:o J:p q r", columns)
            val outer = plan.places.filter { it is SwitcherPlace.Group || (it as SwitcherPlace.Card).groupId == null }
            for ((index, one) in outer.withIndex()) {
                for (other in outer.drop(index + 1)) {
                    assertFalse("${one.key} and ${other.key} in $columns", one.bounds.overlaps(other.bounds))
                }
            }
            assertEquals(plan.places.maxOf { it.bounds.bottom }, plan.height)
        }
    }

    @Test
    fun foldingAGroupLeavesItsHeaderInPlace() {
        val tabs = "a G:b G:c G:d G:e f g"
        val open = plan(tabs, columns = 4).group("G")
        val folded = plan(tabs, columns = 4, folded = true).group("G")
        assertEquals(open.topLeft, folded.topLeft)
        assertEquals(open.right, folded.right)
        assertEquals("only its header", METRICS.header, folded.height)
    }

    @Test
    fun theGridOpensOnTheGroupOnlyFromItsFirstRow() {
        val tabs = "a b G:c G:d G:e f"

        fun opening(active: String) = switcherPlan(entries(tabs, active = active), METRICS)
        assertEquals(0, opening("a").openingOn())
        assertEquals(opening("c").group("G").top, opening("c").openingOn())
        assertEquals(opening("d").group("G").top, opening("d").openingOn())
        assertEquals("a row further down", opening("e").of("e").top, opening("e").openingOn())
        assertEquals("outside the group", opening("f").of("f").top, opening("f").openingOn())
    }

    @Test
    fun aPointFindsACardOrAHeaderButNothingBetween() {
        val plan = plan("G:a G:b", columns = 2)
        val group = plan.group("G")
        val card = plan.of("a")
        assertEquals(listOf("a"), plan.tabsAt(card.center.x.toFloat(), card.center.y.toFloat()))
        assertEquals(listOf("a", "b"), plan.tabsAt(group.left + 1f, group.top + 1f))
        assertEquals(emptyList<String>(), plan.tabsAt(group.left + 1f, card.center.y.toFloat()))
    }

    @Test
    fun pinnedTabsAreOrdinaryCardsOnTheLastRows() {
        val tabs =
            listOf("p", "q", "r").map { TabCard(it, it, "", isActive = it == "r", isPinned = true) } +
                listOf("a", "b", "c").map { TabCard(it, it, "", isActive = false) }
        val ordered = tabs.inGridOrder()
        assertEquals("abcpqr", ordered.joinToString("") { it.id })
        val plan = switcherPlan(switcherEntries(ordered, emptyList(), shown = emptySet()), METRICS)
        assertEquals(
            "as large as the others",
            1,
            plan.places
                .map { it.bounds.height }
                .distinct()
                .size,
        )
        assertTrue("on rows of their own", plan.of("p").top > plan.of("c").bottom)
        assertEquals(listOf(0, plan.of("b").left, 0), listOf("p", "q", "r").map { plan.of(it).left })
        assertEquals("nothing is below them", plan.height, plan.of("r").bottom)
        assertEquals(plan.of("r").top, plan.openingOn())
        assertEquals(listOf("p"), plan.tabsAt(1f, plan.of("p").top + 1f))

        val alone = switcherPlan(switcherEntries(tabs.take(3), emptyList(), shown = emptySet()), METRICS)
        assertEquals("no empty row above", 0, alone.of("p").top)
    }

    private fun plan(
        tabs: String,
        columns: Int,
        folded: Boolean = false,
    ) = switcherPlan(entries(tabs, folded), METRICS.copy(columns = columns))

    private fun SwitcherPlan.of(key: String): IntRect = places.single { it.key == key }.bounds

    private fun SwitcherPlan.group(id: String): IntRect = of("group:$id")

    private companion object {
        val METRICS = SwitcherMetrics(width = 1000, columns = 2, gap = 12, inset = 8, header = 48)

        /** Tabs by their letters, "G:a" being tab a in group G. */
        fun entries(
            tabs: String,
            folded: Boolean = false,
            active: String? = null,
        ): List<SwitcherEntry> {
            val cards =
                tabs.split(" ").map {
                    val id = it.substringAfter(":")
                    TabCard(
                        id,
                        id,
                        "",
                        isActive = id == active,
                        groupId = it.substringBefore(":", "").ifEmpty { null },
                    )
                }
            val groups =
                cards.mapNotNull { it.groupId }.distinct().map { TabGroup(it, it, TabGroupColor.Blue, folded) }
            return switcherEntries(cards, groups, shown = emptySet())
        }
    }
}
