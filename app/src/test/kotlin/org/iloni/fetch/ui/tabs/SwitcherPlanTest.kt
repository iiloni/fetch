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
    fun looseTabsFillRowsFromTheBottomLeft() {
        assertEquals(listOf("a"), plan("a", columns = 2).rows())
        assertEquals(listOf("ab"), plan("a b", columns = 2).rows())
        assertEquals("the gap is at the top right", listOf("c", "ab"), plan("a b c", columns = 2).rows())
        assertEquals(0, plan("a b c", columns = 2).of("c").left)
        assertEquals(listOf("efg", "abcd"), plan("a b c d e f g", columns = 4).rows())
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
        assertTrue("the gap is under the header", plan.of("d").bottom < plan.of("b").top)
        assertEquals(plan.of("b").left, plan.of("d").left)
        assertTrue("what follows starts above", plan.of("e").bottom < group.top)
    }

    @Test
    fun onATabletAGroupTakesTheWholeWidthTooInAsManyColumns() {
        val plan = plan("a G:b G:c G:d G:e G:f H:g h", columns = 4)
        for (id in listOf("G", "H")) {
            assertEquals(0, plan.group(id).left)
            assertEquals(METRICS.width, plan.group(id).right)
        }
        assertEquals("four beside each other", 1, listOf("b", "c", "d", "e").map { plan.of(it).top }.distinct().size)
        assertTrue(plan.of("f").bottom < plan.of("b").top)
        // Nothing stands beside a group, and what is around it keeps its order.
        assertTrue(plan.group("G").bottom < plan.of("a").top)
        assertTrue(plan.group("H").bottom < plan.group("G").top)
        assertTrue(plan.of("h").bottom < plan.group("H").top)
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
            assertEquals(0, plan.places.maxOf { it.bounds.bottom })
            assertEquals(plan.places.minOf { it.bounds.top }, -plan.height)
        }
    }

    @Test
    fun whatChangesAboveACardNeverMovesIt() {
        val few = plan("a G:b G:c d", columns = 2).bounds()
        val more = plan("a G:b G:c d e f g", columns = 2).bounds()
        assertEquals(few, more.filterKeys { it in few })

        val open = plan("a G:b G:c G:d e", columns = 4)
        val folded = plan("a G:b G:c G:d e", columns = 4, folded = true)
        assertEquals(open.of("a"), folded.of("a"))
        assertEquals(open.group("G").bottom, folded.group("G").bottom)
        assertEquals("only its header", METRICS.header, folded.group("G").height)
    }

    @Test
    fun theGridShowsTheActiveTabsCardAndTheGroupOnlyFromItsTopRow() {
        val tabs = "a b G:c G:d G:e f"

        fun opening(active: String) = switcherPlan(entries(tabs, active = active), METRICS)
        assertEquals(-opening("a").of("a").top, opening("a").openingOn())
        assertEquals("the top row", -opening("e").group("G").top, opening("e").openingOn())
        assertEquals("a row further down", -opening("c").of("c").top, opening("c").openingOn())
        assertEquals("outside the group", -opening("f").of("f").top, opening("f").openingOn())
        assertEquals("another one asked for", -opening("a").of("f").top, opening("a").openingOn("f"))
        assertEquals("none", 0, plan("a b", columns = 2).openingOn())
    }

    @Test
    fun itIsReadFromTheTopRowDownAndAHeaderBeforeItsCards() {
        assertEquals(
            listOf("f", "group:G", "e", "c", "d", "a", "b"),
            plan("a b G:c G:d G:e f", columns = 2).places.map { it.key },
        )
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
    fun pinnedTabsComeFirstThenTheOthersFromTheNewest() {
        fun rows(
            pinned: String,
            others: String,
            columns: Int,
        ): List<String> {
            val tabs =
                pinned.map { TabCard("$it", "$it", "", isActive = false, isPinned = true) } +
                    others.map { TabCard("$it", "$it", "", isActive = false) }
            val entries = switcherEntries(tabs.inGridOrder(), emptyList(), shown = emptySet())
            return switcherPlan(entries, METRICS.copy(columns = columns)).rows()
        }
        assertEquals("a gap at the top", listOf("a", "pb"), rows("p", "ab", columns = 2))
        assertEquals(listOf("a", "cb", "pq"), rows("pq", "abc", columns = 2))
        assertEquals("the next one beside them", listOf("ba", "pqrc"), rows("pqr", "abc", columns = 4))
        assertEquals("none pinned", listOf("a", "cb"), rows("", "abc", columns = 2))
    }

    /** The keys from the top row down, each row from its left. */
    private fun SwitcherPlan.rows(): List<String> =
        places
            .groupBy { it.bounds.top }
            .toSortedMap()
            .values
            .map { row -> row.sortedBy { it.bounds.left }.joinToString("") { it.key } }

    private fun SwitcherPlan.bounds() = places.associate { it.key to it.bounds }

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
