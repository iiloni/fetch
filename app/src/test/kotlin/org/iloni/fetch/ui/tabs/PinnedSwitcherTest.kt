package org.iloni.fetch.ui.tabs

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.browser.BrowserTabsState
import org.iloni.fetch.browser.BrowsingMode
import org.iloni.fetch.browser.TabModel
import org.iloni.fetch.browser.pinning
import org.iloni.fetch.browser.tabsOf
import org.iloni.fetch.browser.unpinning
import org.iloni.fetch.browser.withTabs
import org.iloni.fetch.core.design.FetchTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/** Pinned tabs in the switcher: ordinary cards at the bottom of the grid, left out of Close all, and asked about before many close. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class PinnedSwitcherTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var open by mutableStateOf(true)
    private var showingPrivate by mutableStateOf(false)
    private var tabs by mutableStateOf(state(count = 4))
    private val selection = TabSelection()
    private val closes = mutableListOf<List<String>>()

    private fun show(reducedMotion: Boolean = false) {
        compose.setContent {
            FetchTheme(reducedMotion = reducedMotion) {
                TabSwitcherHost(
                    open = open,
                    tabs = tabs,
                    showingPrivate = showingPrivate,
                    callbacks =
                        TabSwitcherCallbacks(
                            onSelect = { tabs = tabs.copy(activeNormalTabId = it) },
                            onClose = { ids ->
                                closes += ids
                                for (private in listOf(false, true)) {
                                    tabs = tabs.withTabs(private, tabs.tabsOf(private).filter { it.id !in ids })
                                }
                            },
                            onNewTab = { _, _ -> },
                            onShowPrivate = { showingPrivate = it },
                            onDismiss = { open = false },
                            onPin = { ids, pin ->
                                tabs =
                                    if (pin) {
                                        tabs.pinning(ids.toSet())!!
                                    } else {
                                        tabs.unpinning(ids.toSet(), asLast = true)!!
                                    }
                            },
                        ),
                    title = { it.title },
                    host = { "" },
                    selection = selection,
                )
            }
        }
        compose.waitForIdle()
    }

    private fun card(title: String) = compose.onNode(hasText(title) and hasTestTag(TAB_CARD_TAG))

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
    }

    private fun bounds(tag: String): Rect = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private fun cardBounds(title: String): Rect = card(title).fetchSemanticsNode().boundsInRoot

    private fun present(tag: String): Boolean =
        compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun pinned() = tabs.normalTabs.filter { it.isPinned }.map { it.id }

    @Test
    fun holdingACardPinsItsTabFromTheBar() {
        show()
        assertFalse(present(TAB_CARD_PIN_TAG))
        card("Tab 2").performTouchInput { longClick() }
        compose.onNodeWithContentDescription("Pin selected tabs").assertIsDisplayed()
        card("Tab 3").performClick()
        tap(TAB_BULK_PIN_TAG)
        assertEquals(listOf("t2", "t3"), pinned())
        assertFalse("done choosing", selection.isActive)
        assertTrue(present(TAB_CARD_PIN_TAG))
        assertEquals(
            "Pinned",
            card("Tab 3").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )

        // With only pinned ones chosen, the same button lets go of them.
        card("Tab 3").performTouchInput { longClick() }
        compose.onNodeWithContentDescription("Unpin selected tabs").assertIsDisplayed()
        tap(TAB_BULK_PIN_TAG)
        assertEquals(listOf("t2"), pinned())
    }

    @Test
    fun assistiveTechnologyPinsFromTheCard() {
        show()
        val actions = card("Tab 1").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        compose.runOnIdle { actions.single { it.label == "Pin tab" }.action() }
        compose.waitForIdle()
        assertEquals(listOf("t1"), pinned())
    }

    @Test
    fun pinnedTabsAreCardsLikeTheOthersAtTheBottomLeft() {
        tabs = state(count = 4, pinned = 1, active = "t3")
        show()
        val pinnedCard = cardBounds("Tab 0")
        val other = cardBounds("Tab 3")
        assertEquals(other.width, pinnedCard.width, 1f)
        assertEquals(other.height, pinnedCard.height, 1f)
        assertEquals("beside the newest of the others", other.top, pinnedCard.top, 1f)
        assertTrue(pinnedCard.right < other.left)
        assertTrue("under older ones", cardBounds("Tab 2").bottom < pinnedCard.top)
        assertTrue("above the dock", pinnedCard.bottom <= bounds(TAB_DOCK_TAG).top)

        // However many there are, it is at the bottom left.
        tabs = state(count = 30, pinned = 1, active = "t9")
        compose.onNodeWithTag(TAB_GRID_TAG).scrollFar()
        compose.waitForIdle()
        assertEquals(pinnedCard.top, cardBounds("Tab 0").top, 1f)
        card("Tab 0").performClick()
        compose.waitForIdle()
        assertEquals("t0", tabs.activeNormalTabId)
        assertFalse(open)
    }

    @Test
    fun thePinInTheCloseButtonsPlaceUnpins() {
        tabs = state(count = 4, pinned = 2)
        show()
        compose.onNodeWithContentDescription("Close Tab 0").assertDoesNotExist()
        val first = cardBounds("Tab 0")
        val last = cardBounds("Tab 1")
        compose.onNodeWithContentDescription("Unpin Tab 1").performClick()
        compose.waitForIdle()
        assertEquals(listOf("t0"), pinned())
        assertEquals("it stays where it was, next to the pinned ones", last, cardBounds("Tab 1"))
        compose.onNodeWithContentDescription("Close Tab 1").assertIsDisplayed()
        compose.onNodeWithContentDescription("Unpin Tab 0").performClick()
        compose.waitForIdle()
        assertEquals("nor does the only one move", first, cardBounds("Tab 0"))
        assertTrue("nothing closed", closes.isEmpty())
    }

    @Test
    fun assistiveTechnologyClosesAPinnedTabFromItsCard() {
        tabs = state(count = 4, pinned = 1)
        show()
        val actions = card("Tab 0").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        compose.runOnIdle { actions.single { it.label == "Close tab" }.action() }
        open = false
        compose.waitForIdle()
        assertEquals(listOf(listOf("t0")), closes)
    }

    @Test
    fun aPinnedTabIsSwipedAwayLikeAnyOther() {
        tabs = state(count = 4, pinned = 2)
        show()
        compose.mainClock.autoAdvance = false
        card("Tab 1").performTouchInput { swipeRight() }
        compose.mainClock.advanceTimeBy(SETTLE_MS)
        assertFalse(present(TAB_CLOSE_PINNED_DIALOG_TAG))
        compose.onNodeWithText("Undo").performClick()
        compose.mainClock.advanceTimeBy(SETTLE_MS)
        assertEquals(listOf("t0", "t1"), pinned())
        assertTrue(closes.isEmpty())
        compose.mainClock.autoAdvance = true
    }

    @Test
    fun closeAllKeepsPinnedTabsAndSaysSo() {
        tabs = state(count = 4, pinned = 1)
        show()
        compose.onNodeWithContentDescription("Close all but pinned tabs").assertIsDisplayed()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(TAB_CLOSE_ALL_TAG).performClick()
        compose.mainClock.advanceTimeBy(SETTLE_MS)
        compose.onNodeWithText("Closed 3 tabs, kept 1 pinned").assertIsDisplayed()
        card("Tab 0").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(UNDO_TIMEOUT_MS)
        assertEquals(listOf(listOf("t1", "t2", "t3")), closes)

        // Again there is nothing for it to close.
        compose.onNodeWithTag(TAB_CLOSE_ALL_TAG).performClick()
        compose.mainClock.advanceTimeBy(SETTLE_MS)
        assertEquals("Pinned tabs stay open", ShadowToast.getTextOfLatestToast())
        assertEquals(1, closes.size)
        compose.mainClock.autoAdvance = true
    }

    @Test
    fun closingAChoiceWithPinnedTabsInItAsksAndCanKeepThem() {
        tabs = state(count = 4, pinned = 1)
        show()
        selectAll()
        tap(TAB_BULK_CLOSE_TAG)
        compose.onNodeWithText("Close 4 tabs?").assertIsDisplayed()
        compose.onNodeWithText("1 of them is pinned.").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        assertTrue("still chosen", selection.isActive)

        tap(TAB_BULK_CLOSE_TAG)
        tap(TAB_CLOSE_KEEP_PINNED_TAG)
        open = false
        compose.waitForIdle()
        assertEquals(listOf(listOf("t1", "t2", "t3")), closes)
    }

    @Test
    fun aChoiceOfPinnedTabsAloneClosesOnceConfirmed() {
        tabs = state(count = 4, pinned = 1)
        show()
        card("Tab 0").performTouchInput { longClick() }
        tap(TAB_BULK_CLOSE_TAG)
        compose.onNodeWithText("It is pinned.").assertIsDisplayed()
        assertFalse("nothing else to close", present(TAB_CLOSE_KEEP_PINNED_TAG))
        tap(TAB_CLOSE_PINNED_CONFIRM_TAG)
        open = false
        compose.waitForIdle()
        assertEquals(listOf(listOf("t0")), closes)
    }

    @Test
    fun closeAllClosesPrivatePinnedTabsToo() {
        tabs = state(count = 1).copy(privateTabs = tabs(3, pinned = 1, isPrivate = true), mode = BrowsingMode.Private)
        showingPrivate = true
        show()
        tap(TAB_CLOSE_ALL_TAG)
        compose.onNodeWithText("1 of them is pinned.", substring = true).assertIsDisplayed()
        tap(TAB_CLOSE_PINNED_CONFIRM_TAG)
        assertEquals(listOf(listOf("p0", "p1", "p2")), closes)
        assertNull(tabs.privateTabs.firstOrNull())
    }

    private fun selectAll() {
        tap(TAB_SELECT_TAG)
        tap(TAB_SELECT_ALL_TAG)
    }

    private companion object {
        const val SETTLE_MS = 1_500L

        fun tabs(
            count: Int,
            pinned: Int = 0,
            isPrivate: Boolean = false,
        ) = (0 until count).map {
            val id = if (isPrivate) "p$it" else "t$it"
            TabModel(id, isPrivate, url = "https://$id.example/", title = "Tab $it", isPinned = it < pinned)
        }

        fun state(
            count: Int,
            pinned: Int = 0,
            active: String = "t0",
        ) = BrowserTabsState(normalTabs = tabs(count, pinned), activeNormalTabId = active)
    }
}
