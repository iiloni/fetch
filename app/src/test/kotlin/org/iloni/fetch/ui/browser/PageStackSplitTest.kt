package org.iloni.fetch.ui.browser

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.browser.SplitSlot
import org.iloni.fetch.core.design.FetchTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The pages of the split view in the stack. A layer is what keeps a page's view, and with it its
 * surface: that it stays the same one is what keeps a page from going blank or drawing itself anew.
 */
@RunWith(AndroidJUnit4::class)
class PageStackSplitTest {
    @get:Rule
    val compose = createComposeRule()

    private lateinit var stack: PageStack
    private var content by mutableStateOf(page("a"))
    private var beside by mutableStateOf<SplitBeside?>(null)
    private var still by mutableStateOf(false)

    private fun show() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            FetchTheme {
                stack =
                    rememberPageStack(content, cut = false, beside = beside, still = still)
            }
        }
        frames(2)
    }

    private fun split(
        active: String,
        other: String,
        side: SplitSlot = SplitSlot.First,
    ) {
        change {
            content = page(active)
            beside = SplitBeside(page(other), activeSide = side, ratio = 0.5f)
        }
        frames(2)
    }

    private fun openSplit(): Pair<PageLayer, PageLayer> {
        show()
        val a = layer("a")
        split("a", "b")
        ready("b")
        settle()
        return a to layer("b")
    }

    @Test
    fun thePageOnScreenKeepsItsLayerAndTheOtherComesInBesideIt() {
        show()
        val a = layer("a")
        split("a", "b")
        assertSame(a, stack.current)
        assertEquals(SplitSlot.First, a.side)
        assertEquals("b", stack.companion?.content?.tabId)
        assertEquals("waiting for something to show", false, layer("b").isRevealed)
        assertEquals("a", stack.shown?.content?.tabId)

        ready("b")
        settle()
        assertEquals(setOf("a", "b"), onScreen().toSet())
        assertTrue(stack.layers.all { it.isRevealed && it.alpha.value == 1f })
    }

    @Test
    fun movingTheFocusOrSwappingSidesKeepsBothLayers() {
        val (a, b) = openSplit()
        split("b", "a", side = SplitSlot.Second)
        assertSame(b, stack.current)
        assertSame(a, stack.companion)
        assertEquals(listOf(SplitSlot.First, SplitSlot.Second), listOf(a.side, b.side))

        split("b", "a", side = SplitSlot.First)
        settle()
        assertEquals(SplitSlot.First, b.side)
        assertEquals(setOf(a, b), stack.layers.toSet())
        assertTrue(stack.layers.all { it.alpha.value == 1f })
    }

    @Test
    fun leavingTheSplitKeepsTheLayerThatStays() {
        val (a, b) = openSplit()
        change { beside = null }
        frames(1)
        assertSame(a, stack.current)
        assertNull(a.side)
        assertNull(stack.companion)
        assertTrue("it goes out over its edge", b.isClosing)
        settle()
        assertEquals(listOf("a"), onScreen())
    }

    @Test
    fun closingTheFocusedPaneLeavesTheOthersLayer() {
        val (a, b) = openSplit()
        change {
            content = page("b")
            beside = null
        }
        frames(1)
        assertSame(b, stack.current)
        assertNull(b.side)
        assertTrue(a.isClosing)
        settle()
        assertEquals(listOf("b"), onScreen())
    }

    @Test
    fun aFoldLeavesTheFocusedPageInItsOwnLayerAndLetsTheOtherGoAtOnce() {
        val (a, _) = openSplit()
        change {
            still = true
            beside = null
        }
        frames(1)
        assertEquals(listOf(a), stack.layers)
        assertNull(a.side)
        assertTrue(a.pane.isAtRest)
    }

    @Test
    fun aThirdPageComesInOverBothPanesAndTheSplitIsBackAfterIt() {
        openSplit()
        change {
            content = page("c")
            beside = null
        }
        frames(2)
        assertEquals("the panes stay up until it is ready", setOf("a", "b", "c"), onScreen().toSet())
        assertTrue(listOf("a", "b").none { layer(it).isClosing })
        ready("c")
        settle()
        assertEquals(listOf("c"), onScreen())

        split("b", "a", side = SplitSlot.Second)
        assertTrue("c" in onScreen())
        ready("a")
        ready("b")
        settle()
        assertEquals(setOf("a", "b"), onScreen().toSet())
    }

    @Test
    fun aPageThatTakesAPanesPlaceComesInOverItAlone() {
        val (a, _) = openSplit()
        split("a", "c")
        assertEquals(setOf("a", "b", "c"), onScreen().toSet())
        ready("c")
        settle()
        assertEquals(setOf("a", "c"), onScreen().toSet())
        assertSame(a, stack.current)
    }

    @Test
    fun aPrivateSplitNeverStandsUnderOrOverRegularPages() {
        openSplit()
        change {
            content = page("x", isPrivate = true)
            beside = SplitBeside(page("y", isPrivate = true), SplitSlot.First, ratio = 0.5f)
        }
        frames(1)
        assertEquals(setOf("x", "y"), onScreen().toSet())
        assertTrue(stack.layers.all { it.isRevealed })
    }

    private fun change(block: () -> Unit) = compose.runOnUiThread { Snapshot.withMutableSnapshot(block) }

    private fun ready(tab: String) = change { layer(tab).isReady = true }

    private fun frames(count: Int) = repeat(count) { compose.mainClock.advanceTimeByFrame() }

    private fun settle() = compose.mainClock.advanceTimeBy(2_000)

    private fun layer(tab: String) = stack.layers.single { it.content.tabId == tab }

    private fun onScreen() = stack.layers.map { it.content.tabId }

    private companion object {
        fun page(
            tab: String,
            isPrivate: Boolean = false,
        ) = PageContent(tab, session = null, isPrivate = isPrivate, showsNewTabPage = false, opening = false)
    }
}
