package org.iloni.fetch.ui.bar

import kotlinx.coroutines.runBlocking
import org.iloni.fetch.core.data.tabs.TabGroupColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** How the strip's entries go from one arrangement to the next: in step, and never by a jump. */
class StripMotionTest {
    private val group = TabStripGroup("g", "Work", TabGroupColor.Teal, isCollapsed = false, count = 3)

    private fun chip(
        id: String,
        extent: Int,
        group: TabStripGroup? = null,
        title: String = id,
        isActive: Boolean = false,
    ) = SizedEntry(StripEntry.Chip(TabStripItem(id, title, isActive, group = group)), extent)

    private fun pinned(
        id: String,
        inSplit: Boolean = false,
    ) = SizedEntry(
        StripEntry.Chip(TabStripItem(id, id, false, inSplit = inSplit, isPinned = true, asIcon = true)),
        if (inSplit) 94 else 58,
    )

    private fun label(extent: Int) = SizedEntry(StripEntry.Label(group), extent)

    private fun StripMove.to(fraction: Float) = apply { runBlocking { progress.snapTo(fraction) } }

    private val StripMove.keys get() = slots.map { it.key }

    @Test
    fun entriesThatGoCloseUpWhereTheyStoodWhileTheOthersTakeTheirRoom() {
        val open = StripMove.at(listOf(label(60), chip("a", 110), chip("b", 110), chip("c", 110)), gapPx = 10)
        val move = open.toward(listOf(label(60), chip("b", 210)))

        // Nothing has moved yet.
        assertEquals(listOf("group:g", "a", "b", "c"), move.keys)
        assertEquals(open.layout, move.layout)
        move.to(0.5f)
        assertEquals(listOf(60, 55, 160, 55), move.layout.extents)
        assertEquals(0.5f, move.alpha(1), 0.001f)
        assertEquals(1f, move.alpha(2), 0.001f)
        move.to(1f)
        assertEquals(listOf(60, 0, 210, 0), move.layout.extents)
        // Those that left are gone for good, and it makes no difference to the rest.
        assertEquals(listOf("group:g", "b"), move.landed.keys)
        assertEquals(move.layout.start(2), move.landed.layout.start(1))
        assertSame(move.landed.landed, move.landed)
    }

    @Test
    fun entriesThatComeGrowOutOfTheirPlace() {
        val move = StripMove.at(listOf(chip("a", 210)), gapPx = 10).toward(listOf(chip("a", 110), chip("b", 110)))
        assertEquals(listOf(210, 0), move.layout.extents)
        assertEquals(0f, move.alpha(1), 0.001f)
        move.to(0.5f)
        assertEquals(listOf(160, 55), move.layout.extents)
        // Down to less than the gap there is nothing of the entry itself.
        assertEquals(0, move.to(0.05f).layout.width(1))
    }

    @Test
    fun aTabShownAtTheEndClosesUpWhereItStoodAndGrowsThere() {
        val open = StripMove.at(listOf(chip("a", 110), chip("new", 110), chip("b", 110, isActive = true)), gapPx = 10)
        val move = open.toward(listOf(chip("a", 110), chip("b", 110), chip("new", 110, isActive = true)))
        assertEquals(listOf("a", "trace:new", "b", "new"), move.keys)
        assertEquals("nothing jumps", listOf(110, 110, 110, 0), move.layout.extents)
        move.to(0.5f)
        assertEquals(listOf(110, 55, 110, 55), move.layout.extents)

        // Another one shown there meanwhile leaves no second trace of either.
        val next = move.toward(listOf(chip("b", 110), chip("new", 110), chip("a", 110, isActive = true)))
        assertEquals(listOf("trace:a", "trace:new", "b", "new", "a"), next.keys)
        val back = next.toward(listOf(chip("b", 110), chip("a", 110), chip("new", 110, isActive = true)))
        assertEquals(back.keys.distinct(), back.keys)
        assertEquals(listOf("b", "a", "new"), back.landed.keys)
    }

    @Test
    fun aTabPinnedInTheBackgroundClosesUpWhereItStoodAndGrowsAmongThePinnedOnes() {
        val open =
            StripMove.at(
                listOf(pinned("p"), chip("a", 110, isActive = true), chip("b", 110), chip("c", 110)),
                gapPx = 10,
            )
        val both = open.toward(listOf(pinned("p"), pinned("b"), pinned("c"), chip("a", 220, isActive = true)))
        assertEquals(listOf("p", "b", "c", "a", "trace:b", "trace:c"), both.keys)
        assertEquals("nothing jumps", listOf(58, 0, 0, 110, 110, 110), both.layout.extents)

        // The first of the others only shrinks where it stands, though another goes past it.
        val some = open.toward(listOf(pinned("p"), pinned("a"), pinned("c"), chip("b", 220)))
        assertEquals(listOf("p", "a", "c", "b", "trace:c"), some.keys)
        assertEquals(listOf(58, 110, 0, 110, 110), some.layout.extents)
    }

    @Test
    fun aTabPinnedAgainMidwayStillGrowsWhereItGoes() {
        val open = StripMove.at(listOf(pinned("p"), pinned("q"), chip("a", 110, isActive = true)), gapPx = 10)
        val unpinned = open.toward(listOf(pinned("q"), chip("p", 110), chip("a", 110, isActive = true))).to(0.5f)
        val again = unpinned.toward(listOf(pinned("q"), pinned("r"), pinned("p"), chip("a", 110, isActive = true)))
        assertEquals("only what it is now counts", listOf("q", "r", "p", "a"), again.landed.keys)
        val back = unpinned.toward(listOf(pinned("p"), pinned("q"), chip("a", 110, isActive = true)))
        assertTrue("trace:p" in back.keys)
        assertEquals(back.keys.distinct(), back.keys)
    }

    @Test
    fun aChipThatComesDownToItsIconTakesTheOthersAlong() {
        val open = StripMove.at(listOf(chip("a", 110), chip("b", 110)), gapPx = 10)
        val move = open.toward(listOf(pinned("a"), chip("b", 162)))
        assertEquals(listOf(110, 110), move.layout.extents)
        assertEquals(listOf(84, 136), move.to(0.5f).layout.extents)
        val split = move.landed.toward(listOf(pinned("a", inSplit = true), chip("b", 126)))
        assertFalse("nor does the way out of split view push them aside at once", split.hasLanded)
    }

    @Test
    fun whatComesFirstIsNeverWithoutSize() {
        val move = StripMove.at(listOf(chip("a", 110)), gapPx = 10).toward(listOf(label(60), chip("a", 110, group)))
        assertEquals(listOf(1, 110), move.layout.extents)
    }

    @Test
    fun aMoveTurnedBackMidwayGoesOnFromWhereItIs() {
        val places = listOf(label(60), chip("a", 110), chip("b", 110))
        val folding = StripMove.at(places, gapPx = 10).toward(listOf(label(60), chip("a", 210))).to(0.4f)
        val unfolding = folding.toward(places)
        assertEquals(folding.layout, unfolding.layout)
        assertFalse(unfolding.slots.any { it.isLeaving })
        assertEquals(listOf(60, 110, 110), unfolding.to(1f).layout.extents)
    }

    @Test
    fun aNewTitleOrAStripBeingResizedStartsNoMove() {
        val still = StripMove.at(listOf(chip("a", 110)), gapPx = 10)
        val resized = still.toward(listOf(chip("a", 90, title = "New")))
        assertTrue(resized.hasLanded)
        assertEquals(listOf(90), resized.layout.extents)
        assertEquals("New", (resized.slots.single().entry as StripEntry.Chip).tab.title)

        // Midway through one, it carries on to the new sizes, and what is leaving still leaves.
        val move = StripMove.at(listOf(chip("a", 110), chip("b", 110)), gapPx = 10).toward(listOf(chip("a", 210)))
        val on = move.to(0.5f).toward(listOf(chip("a", 190)))
        assertSame(move.progress, on.progress)
        assertEquals(listOf(150, 55), on.layout.extents)
        assertEquals(listOf(190, 0), on.settled.extents)
    }

    @Test
    fun aStripOfOtherTabsIsSimplyThere() {
        val move = StripMove.at(listOf(chip("a", 110)), gapPx = 10).toward(listOf(chip("p", 210)))
        assertTrue(move.hasLanded)
        assertEquals(listOf("p"), move.keys)
    }

    @Test
    fun aGroupsTintSpansItsLabelAndChipsThoseLeavingToo() {
        val open =
            StripMove.at(
                listOf(chip("x", 110), label(60), chip("a", 110, group), chip("b", 110, group), chip("y", 110)),
                gapPx = 10,
            )
        assertEquals(listOf(1 to 3), groupSpans(open.slots).map { it.first to it.last })
        val folding = open.toward(listOf(chip("x", 160), label(60), chip("y", 160)))
        assertEquals(listOf(1 to 3), groupSpans(folding.slots).map { it.first to it.last })
        assertEquals(listOf(1 to 1), groupSpans(folding.landed.slots).map { it.first to it.last })
    }

    @Test
    fun theTintOfADissolvedGroupStaysUnderItsTabsUntilItHasFaded() {
        val open =
            StripMove.at(
                listOf(label(60), chip("a", 110, group), chip("b", 110, group), chip("y", 110)),
                gapPx = 10,
            )
        val apart = open.toward(listOf(chip("a", 130), chip("b", 130), chip("y", 130)))
        val span = groupSpans(apart.slots).single()
        assertEquals(0 to 2, span.first to span.last)
        // It fades with its label.
        assertEquals(0.5f, apart.to(0.5f).alpha(span.first), 0.001f)
        assertTrue(groupSpans(apart.landed.slots).isEmpty())

        // A tab that only leaves a group that goes on has nothing to fade.
        val left = open.toward(listOf(label(60), chip("a", 110, group), chip("y", 110), chip("b", 110)))
        assertTrue(left.slots.none { it.formerGroup != null })
    }
}
