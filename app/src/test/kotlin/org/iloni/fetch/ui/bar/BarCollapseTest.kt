package org.iloni.fetch.ui.bar

import androidx.compose.runtime.snapshots.Snapshot
import org.iloni.fetch.core.data.settings.CollapseStrategy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BarCollapseTest {
    private val policy = ScrollCollapsePolicy()

    /** How many snapshot writes [block] makes: each one would recompose whoever read the state. */
    private fun writesDuring(block: () -> Unit): Int {
        var writes = 0
        Snapshot.observe(writeObserver = { writes++ }, block = block)
        return writes
    }

    @Test
    fun followsTheScrollCollapseMachine() {
        val collapse = BarCollapse()
        var machine = ScrollCollapse()
        for (y in listOf(10, 40, 90, 200, 180, 170, 150, 400, 5)) {
            collapse.scrolledTo(y, policy)
            machine = machine.scrolledTo(y, policy)
            assertEquals("at $y", machine.collapsed, collapse.collapsed)
        }
    }

    @Test
    fun aScrollWritesStateOnlyWhenTheBarFlips() {
        val collapse = BarCollapse()
        // Frame by frame down a long page: the bar collapses once, then nothing changes.
        val down = writesDuring { for (y in 20..3_000 step 8) collapse.scrolledTo(y, policy) }
        assertTrue(collapse.collapsed)
        assertEquals(1, down)
        // And back up, past the expand threshold, then on up the page.
        val up = writesDuring { for (y in 3_000 downTo 2_000 step 4) collapse.scrolledTo(y, policy) }
        assertFalse(collapse.collapsed)
        assertEquals(1, up)
    }

    @Test
    fun aBarThatOnlyATapExpandsStillTellsOfTheWayBackUp() {
        val onTap = ScrollCollapsePolicy.of(CollapseStrategy.Center, expandOnlyOnTap = true)
        val collapse = BarCollapse()
        assertTrue(collapse.isScrolledBack)
        val writes =
            writesDuring {
                for (y in 20..3_000 step 8) collapse.scrolledTo(y, onTap)
                assertFalse(collapse.isScrolledBack)
                for (y in 3_000 downTo 2_000 step 4) collapse.scrolledTo(y, onTap)
                assertTrue(collapse.isScrolledBack)
                assertTrue("and stays small", collapse.collapsed)
            }
        assertEquals("one each way", 2, writes)
        for (y in 2_008..2_100 step 8) collapse.scrolledTo(y, onTap)
        assertFalse(collapse.isScrolledBack)
        collapse.expand()
        assertTrue(collapse.isScrolledBack)
    }

    @Test
    fun expandAndResetShowTheBarAndKeepCounting() {
        val collapse = BarCollapse()
        collapse.scrolledTo(500, policy)
        assertTrue(collapse.collapsed)
        collapse.expand()
        assertFalse(collapse.collapsed)
        // The position was kept: a further small scroll down counts from 500.
        collapse.scrolledTo(530, policy)
        assertFalse(collapse.collapsed)
        collapse.scrolledTo(560, policy)
        assertTrue(collapse.collapsed)

        collapse.reset(scrollY = 1_000)
        assertFalse(collapse.collapsed)
        collapse.scrolledTo(1_040, policy)
        assertFalse("counts from the reset position", collapse.collapsed)
        assertEquals(0, writesDuring { collapse.expand() })
    }

    @Test
    fun putAwayByHandAtTheTopItStaysUntilThePageScrollsBackUp() {
        for (strategy in CollapseStrategy.entries) {
            val policy = ScrollCollapsePolicy.of(strategy, expandOnlyOnTap = false)
            val collapse = BarCollapse()
            collapse.collapse()
            for (y in listOf(0, 0, 5, 12, 100, 300)) {
                collapse.scrolledTo(y, policy)
                assertTrue("$strategy at $y", collapse.collapsed)
            }
            collapse.scrolledTo(270, policy)
            assertFalse(collapse.collapsed)
        }
    }

    @Test
    fun putAwayByHandExpandOnlyOnTapIsRespected() {
        val policy = ScrollCollapsePolicy.of(CollapseStrategy.Center, expandOnlyOnTap = true)
        val collapse = BarCollapse(scrollY = 500)
        collapse.collapse()
        collapse.scrolledTo(300, policy)
        assertTrue(collapse.collapsed)
        collapse.scrolledTo(0, policy)
        assertFalse("the top of the page brings it back", collapse.collapsed)
    }

    @Test
    fun aPageThatIsPutInPlaceLateLeavesABarPutAwayByHand() {
        val collapse = BarCollapse()
        collapse.collapse()
        collapse.placedAt(3_000)
        assertTrue(collapse.collapsed)
        // A new page has its bar.
        collapse.placedAt(0)
        assertFalse(collapse.collapsed)

        collapse.scrolledTo(200, policy)
        assertTrue(collapse.collapsed)
        collapse.placedAt(3_000)
        assertFalse("collapsed by scrolling, it comes back", collapse.collapsed)
    }
}
