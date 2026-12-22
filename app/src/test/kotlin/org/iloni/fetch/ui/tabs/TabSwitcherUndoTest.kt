package org.iloni.fetch.ui.tabs

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.browser.BrowserTabsState
import org.iloni.fetch.browser.BrowsingMode
import org.iloni.fetch.browser.TabModel
import org.iloni.fetch.core.design.FetchTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Closing a tab in the switcher, frame by frame: the card going, the undo bar and the room it takes. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class TabSwitcherUndoTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var open by mutableStateOf(true)
    private var tabs by mutableStateOf(state("One", "Two", "Three"))
    private val closed = mutableListOf<String>()

    private fun show(reducedMotion: Boolean = false) {
        compose.setContent {
            FetchTheme(reducedMotion = reducedMotion) {
                Box(Modifier.fillMaxSize()) {
                    TabSwitcherHost(
                        open = open,
                        tabs = tabs,
                        showingPrivate = false,
                        callbacks =
                            TabSwitcherCallbacks(
                                onSelect = { tabs = tabs.copy(activeNormalTabId = it) },
                                onClose = { id ->
                                    closed += id
                                    tabs = tabs.copy(normalTabs = tabs.normalTabs.filter { it.id != id })
                                },
                                onNewTab = {},
                                onCloseAllPrivate = {},
                                onShowPrivate = {},
                                onDismiss = { open = false },
                            ),
                        title = { it.title },
                        host = { "" },
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    @Test
    fun theCloseButtonSwapsTheCardForTheUndoBarAtOnce() {
        show()
        compose.onNodeWithContentDescription("Close Three").performClick()
        frames(RESPONSE_FRAMES)
        assertFalse("the card is gone", hasCard("Three"))
        assertTrue("the undo bar is there", present(TAB_UNDO_TAG))
        assertTrue("the tab can still come back", closed.isEmpty())
    }

    @Test
    fun lettingGoOfASwipeSwapsTheCardForTheUndoBarAtOnce() {
        show()
        card("Three").performTouchInput { swipeLeft() }
        frames(RESPONSE_FRAMES)
        assertFalse("the card is gone", hasCard("Three"))
        assertTrue("the undo bar is there", present(TAB_UNDO_TAG))
        assertTrue("the tab can still come back", closed.isEmpty())
    }

    @Test
    fun aSwipedCardComesBackInPlace() {
        show()
        val rest = cardBounds("Two")
        card("Two").performTouchInput { swipeLeft() }
        settle()
        compose.onNodeWithText("Undo").performClick()
        settle()
        assertClose(rest, cardBounds("Two"))
        assertTrue(closed.isEmpty())
        assertEquals("two", tabs.activeNormalTabId)
    }

    @Test
    fun closingAnotherTabClosesTheFirstAndKeepsTheUndoBar() {
        show()
        compose.onNodeWithContentDescription("Close One").performClick()
        settle()
        val bar = bounds(TAB_UNDO_TAG)
        compose.onNodeWithContentDescription("Close Three").performClick()
        frames(RESPONSE_FRAMES)
        assertEquals(listOf("one"), closed)
        assertFalse(hasCard("Three"))
        // Only its title changes: the bar neither leaves nor comes in again.
        compose.onNodeWithText("Closed Three").assertExists()
        assertClose(bar, bounds(TAB_UNDO_TAG))

        compose.onNodeWithText("Undo").performClick()
        settle()
        assertTrue(hasCard("Three"))
        assertEquals(listOf("one"), closed)
    }

    @Test
    fun theCardsRiseToMakeRoomForTheUndoBar() {
        // Two rows either way, so Three moves only to make room for the bar.
        tabs = state("One", "Two", "Three", "Four")
        show()
        val rest = cardBounds("Three")
        compose.onNodeWithContentDescription("Close Four").performClick()
        settle()
        val raised = cardBounds("Three")
        assertTrue("the card sits above the bar", raised.bottom < bounds(TAB_UNDO_TAG).top)
        assertEquals(
            "as far above it as it was above the dock",
            gapTo(TAB_DOCK_TAG, rest),
            gapTo(TAB_UNDO_TAG, raised),
            1f,
        )
    }

    @Test
    fun theCardsFollowTheUndoBarDownWhenItsTimeIsUp() {
        show()
        assertCardsFollowTheBarOut { compose.mainClock.advanceTimeBy(UNDO_TIMEOUT_MS - SETTLE_MS - FRAME_MS * 4) }
        assertEquals(listOf("three"), closed)
    }

    @Test
    fun theCardsFollowTheUndoBarDownWithReducedMotion() {
        show(reducedMotion = true)
        val rest = gapTo(TAB_DOCK_TAG, cardBounds("Three"))
        compose.onNodeWithContentDescription("Close Three").performClick()
        settle()
        val raised = cardBounds("Two").bottom
        val bar = bounds(TAB_UNDO_TAG)
        compose.mainClock.advanceTimeBy(UNDO_TIMEOUT_MS - SETTLE_MS - FRAME_MS * 4)
        var last = raised
        var moved = 0
        repeat(SETTLE_FRAMES) {
            frames(1)
            val bottom = cardBounds("Two").bottom
            assertTrue("the cards only go down, from $last to $bottom", bottom >= last - 0.5f)
            if (bottom > last + 0.5f) moved++
            last = bottom
            // The bar fades where it is.
            if (present(TAB_UNDO_TAG)) assertClose(bar, bounds(TAB_UNDO_TAG))
        }
        assertTrue("the cards slid rather than jumped, in $moved frames", moved > 4)
        assertEquals(rest, gapTo(TAB_DOCK_TAG, cardBounds("One")), 1f)
    }

    @Test
    fun undoStartsTheCardsDownWithTheBar() {
        // Two rows either way, so bringing Four back moves no other card but for the room.
        tabs = state("One", "Two", "Three", "Four")
        show()
        val rest = cardBounds("Three")
        compose.onNodeWithContentDescription("Close Four").performClick()
        settle()
        compose.onNodeWithText("Undo").performClick()
        assertInStep("Three")
        settle()
        assertClose(rest, cardBounds("Three"))
        assertTrue(hasCard("Four"))
        assertTrue(closed.isEmpty())
    }

    @Test
    fun aLongListStaysPutUntilScrolledToItsEnd() {
        tabs = state(*Array(16) { "Tab ${it + 1}" })
        show()
        val grid = compose.onNodeWithTag(TAB_GRID_TAG)
        // Opened on the first tab, well away from the end: its row stays where it is.
        val top = cardBounds("Tab 1")
        compose.onNodeWithContentDescription("Close Tab 3").performClick()
        settle()
        assertClose(top, cardBounds("Tab 1"))

        grid.performScrollToIndex(14)
        settle()
        val bar = bounds(TAB_UNDO_TAG)
        assertTrue("the last card clears the bar", cardBounds("Tab 16").bottom < bar.top)
    }

    @Test
    fun undoingInALongListNeverJumpsTheCards() {
        // The last tab is alone in its row, so bringing it back adds a row below the ones in view.
        tabs = state(*Array(15) { "Tab ${it + 1}" })
        show()
        compose.onNodeWithTag(TAB_GRID_TAG).performScrollToIndex(14)
        settle()
        compose.onNodeWithContentDescription("Close Tab 15").performClick()
        settle()
        compose.onNodeWithText("Undo").performClick()
        assertInStep("Tab 13")
    }

    @Test
    fun theCardsHoldStillWhileTheSwitcherLeaves() {
        tabs = state("One", "Two", "Three", "Four")
        show()
        compose.onNodeWithContentDescription("Close Four").performClick()
        settle()
        val raised = cardGridSpot("Three")
        compose.onNodeWithContentDescription("Done").performClick()
        // The hero flies to where the card was as it set off: the grid must not slide away.
        repeat(LEAVING_FRAMES) {
            frames(1)
            assertEquals("the card moved in the grid", raised, cardGridSpot("Three"), 1f)
        }
        settle()
        assertEquals(listOf("four"), closed)
        assertFalse(present(TAB_SWITCHER_TAG))
    }

    @Test
    fun closingTheLastTabLeavesTheEmptySetAndUndoBringsItBack() {
        tabs = state("One")
        show()
        val rest = cardBounds("One")
        compose.onNodeWithContentDescription("Close One").performClick()
        frames(RESPONSE_FRAMES)
        assertTrue(present(TABS_EMPTY_TAG))
        assertTrue(present(TAB_UNDO_TAG))
        settle()
        compose.onNodeWithText("Undo").performClick()
        settle()
        assertFalse(present(TABS_EMPTY_TAG))
        assertClose(rest, cardBounds("One"))
        assertTrue(closed.isEmpty())
    }

    private fun assertCardsFollowTheBarOut(untilJustBefore: () -> Unit) {
        // Three has the last row to itself, which One then takes, in the same column (the columns
        // may differ by a pixel, and their cards' heights with them).
        val rest = gapTo(TAB_DOCK_TAG, cardBounds("Three"))
        compose.onNodeWithContentDescription("Close Three").performClick()
        settle()
        untilJustBefore()
        assertInStep("Two")
        settle()
        assertEquals("the cards are back above the dock", rest, gapTo(TAB_DOCK_TAG, cardBounds("One")), 1f)
    }

    /**
     * From the frame the bar starts to leave, [title]'s card and the bar move as one: the gap
     * between them never changes while the bar shows, and no frame jumps.
     */
    private fun assertInStep(title: String) {
        val gap = bounds(TAB_UNDO_TAG).top - cardBounds(title).bottom
        val room = bounds(TAB_DOCK_TAG).top - bounds(TAB_UNDO_TAG).top
        var last = cardBounds(title).bottom
        var together = 0
        repeat(SETTLE_FRAMES) {
            frames(1)
            val bottom = cardBounds(title).bottom
            assertTrue("the cards jumped, from $last to $bottom", bottom - last < room / 3)
            if (present(TAB_UNDO_TAG)) {
                assertEquals("the cards trail the bar", gap, bounds(TAB_UNDO_TAG).top - bottom, 1.5f)
                if (bottom > last + 0.5f) together++
            }
            last = bottom
        }
        assertTrue("the cards moved with the bar in $together frames", together >= 4)
    }

    private fun gapTo(
        tag: String,
        card: Rect,
    ): Float = bounds(tag).top - card.bottom

    /** Where [title]'s card is in the grid, whatever the switcher's own zoom does to both. */
    private fun cardGridSpot(title: String): Float =
        card(title)
            .fetchSemanticsNode()
            .layoutInfo.coordinates
            .let { card ->
                val grid =
                    compose
                        .onNodeWithTag(TAB_GRID_TAG)
                        .fetchSemanticsNode()
                        .layoutInfo.coordinates
                grid.localBoundingBoxOf(card, clipBounds = false).top
            }

    private fun card(title: String) = compose.onNode(hasText(title) and hasAnyAncestor(hasTestTag(TAB_GRID_TAG)))

    private fun hasCard(title: String): Boolean =
        compose
            .onAllNodes(hasText(title) and hasAnyAncestor(hasTestTag(TAB_GRID_TAG)))
            .fetchSemanticsNodes()
            .isNotEmpty()

    private fun cardBounds(title: String): Rect = card(title).fetchSemanticsNode().boundsInRoot

    private fun bounds(tag: String): Rect = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private fun present(tag: String): Boolean = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun assertClose(
        expected: Rect,
        actual: Rect,
    ) {
        assertEquals("left", expected.left, actual.left, 1f)
        assertEquals("top", expected.top, actual.top, 1f)
        assertEquals("right", expected.right, actual.right, 1f)
        assertEquals("bottom", expected.bottom, actual.bottom, 1f)
    }

    private fun frames(count: Int) {
        repeat(count) {
            compose.waitForIdle()
            compose.mainClock.advanceTimeByFrame()
        }
        compose.waitForIdle()
    }

    private fun settle() {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(SETTLE_MS)
        compose.waitForIdle()
    }

    private companion object {
        const val FRAME_MS = 16L

        /** One frame to recompose, one to lay out what changed. */
        const val RESPONSE_FRAMES = 2
        const val SETTLE_MS = 1_600L
        const val SETTLE_FRAMES = 60
        const val LEAVING_FRAMES = 12

        fun state(vararg titles: String) =
            BrowserTabsState(
                normalTabs =
                    titles.map {
                        TabModel(
                            it.lowercase(),
                            isPrivate = false,
                            url = "https://x.example/",
                            title = it,
                        )
                    },
                activeNormalTabId = if ("Two" in titles) "two" else titles.first().lowercase(),
                mode = BrowsingMode.Normal,
                isRestored = true,
            )
    }
}
