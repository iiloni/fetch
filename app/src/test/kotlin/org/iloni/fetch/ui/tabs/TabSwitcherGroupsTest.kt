package org.iloni.fetch.ui.tabs

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.browser.BrowserTabsState
import org.iloni.fetch.browser.BrowsingMode
import org.iloni.fetch.browser.TabGroup
import org.iloni.fetch.browser.TabModel
import org.iloni.fetch.browser.addingToGroup
import org.iloni.fetch.browser.changingGroup
import org.iloni.fetch.browser.grouping
import org.iloni.fetch.browser.removingFromGroups
import org.iloni.fetch.browser.tabsOf
import org.iloni.fetch.browser.withTabs
import org.iloni.fetch.core.data.tabs.TabGroupColor
import org.iloni.fetch.core.design.FetchTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Groups in the switcher, choosing tabs there, and what is done with the chosen ones. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class TabSwitcherGroupsTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var open by mutableStateOf(true)
    private var showingPrivate by mutableStateOf(false)
    private var tabs by mutableStateOf(state())
    private val selection = TabSelection()
    private val closes = mutableListOf<List<String>>()
    private val bookmarked = mutableListOf<List<String>>()
    private val edited = mutableListOf<String>()

    private fun show(reducedMotion: Boolean = false) {
        compose.setContent {
            FetchTheme(reducedMotion = reducedMotion) {
                Box(Modifier.fillMaxSize()) {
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
                                onNewTab = {},
                                onShowPrivate = { showingPrivate = it },
                                onDismiss = { open = false },
                                onGroup = { ids, name, color ->
                                    tabs = tabs.grouping(ids.toSet(), TabGroup("new", name, color))!!
                                },
                                onAddToGroup = { ids, id -> tabs = tabs.addingToGroup(ids.toSet(), id)!! },
                                onRemoveFromGroup = { ids -> tabs = tabs.removingFromGroups(ids.toSet())!! },
                                onToggleGroup = { id ->
                                    tabs = tabs.changingGroup(id) { it.copy(isCollapsed = !it.isCollapsed) }!!
                                },
                                onEditGroup = { edited += it },
                                onBookmark = { bookmarked += it },
                            ),
                        title = { it.title },
                        host = { "" },
                        selection = selection,
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun card(title: String) = compose.onNode(hasText(title) and hasTestTag(TAB_CARD_TAG))

    private fun cards(): List<String> =
        compose.onAllNodesWithTag(TAB_CARD_TAG).fetchSemanticsNodes().map { node ->
            node.config[SemanticsProperties.Text].first { it.text in TITLES }.text
        }

    private fun header() = compose.onNodeWithTag(TAB_GROUP_HEADER_TAG)

    private fun hold(title: String) = card(title).performTouchInput { longClick() }

    private fun tap(tag: String) = compose.onNodeWithTag(tag).performClick()

    private fun order() = tabs.normalTabs.map { it.id }

    // Groups

    @Test
    fun aGroupStandsUnderItsHeaderAndFoldsAway() {
        tabs = grouped()
        show()
        header().assertIsDisplayed()
        compose.onNodeWithText("Work").assertIsDisplayed()
        assertEquals(listOf("One", "Two", "Three", "Four"), cards())
        assertEquals("Expanded", header().fetchSemanticsNode().config[SemanticsProperties.StateDescription])

        header().performClick()
        compose.waitForIdle()
        // One, on screen, stays in sight for the page to go back to.
        assertEquals(listOf("One", "Four"), cards())
        assertEquals("Collapsed", header().fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        compose.onNodeWithText("3 tabs").assertIsDisplayed()

        header().performClick()
        compose.waitForIdle()
        assertEquals(4, cards().size)
    }

    @Test
    fun aTabOutsideTheGroupNeverSharesARowWithItsCards() {
        tabs = grouped()
        show()
        val three = card("Three").fetchSemanticsNode().boundsInRoot
        val four = card("Four").fetchSemanticsNode().boundsInRoot
        assertTrue(four.top >= three.bottom)
        assertEquals(three.left, four.left, 1f)
    }

    @Test
    fun theGridOpensWithTheActiveTabsHeaderClearOfTheTopControls() {
        tabs = grouped()
        show()
        val closeAll = compose.onNodeWithTag(TAB_CLOSE_ALL_TAG).fetchSemanticsNode().boundsInRoot
        assertTrue(header().fetchSemanticsNode().boundsInRoot.top >= closeAll.bottom)
    }

    @Test
    fun theGridOpensOnTheHeaderOnlyFromItsFirstRow() {
        fun opening(
            active: String,
            columns: Int = 2,
        ): Int {
            val groups = grouped().normalGroups
            val cards =
                grouped().normalTabs.map {
                    TabCard(
                        it.id,
                        it.title,
                        "",
                        isActive = it.id == active,
                        groupId = it.groupId,
                    )
                }
            return switcherEntries(cards, groups, shown = emptySet()).openingIndex(columns)
        }
        // The header, One, Two, Three, the group's end and Four.
        assertEquals(0, opening("one"))
        assertEquals(0, opening("two"))
        assertEquals("a row further down", 3, opening("three"))
        assertEquals("in the same row of a wider grid", 0, opening("three", columns = 3))
        assertEquals("outside the group", 5, opening("four"))
    }

    @Test
    fun aGroupsButtonOpensItsNameAndColor() {
        tabs = grouped()
        show()
        compose.onNodeWithContentDescription("Edit group Work").performClick()
        assertEquals(listOf("work"), edited)
    }

    @Test
    fun theHeroFindsItsCardInACollapsedGroup() {
        tabs = grouped(collapsed = true)
        open = false
        show()
        compose.mainClock.autoAdvance = false
        open = true
        advance(HALFWAY_MS)
        assertTrue("the page flies into its card", present(TAB_HERO_TAG))
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(listOf("One", "Four"), cards())

        // Picking another tab keeps the first one's card in place while the switcher leaves.
        compose.mainClock.autoAdvance = false
        card("Four").performClick()
        advance(HALFWAY_MS)
        assertTrue("the picked card flies to the page", present(TAB_HERO_TAG))
        assertEquals(listOf("One", "Four"), cards())
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()

        // The next time, the group has nothing on screen to show.
        open = true
        compose.waitForIdle()
        assertEquals(listOf("Four"), cards())
    }

    // Choosing tabs

    @Test
    fun holdingACardStartsASelectionThatTapsChange() {
        show()
        hold("Two")
        compose.onNodeWithText("1 selected").assertIsDisplayed()
        compose.onNodeWithTag(TAB_BULK_BAR_TAG).assertIsDisplayed()
        compose.onNodeWithTag(TAB_DOCK_TAG).assertDoesNotExist()
        compose.onNodeWithTag(TAB_CLOSE_ALL_TAG).assertDoesNotExist()
        card("Two").assertIsOn()
        card("One").assertIsOff().performClick()
        card("One").assertIsOn()
        compose.onNodeWithText("2 selected").assertIsDisplayed()
        assertEquals("nothing was opened", "one", tabs.activeNormalTabId)

        // A swipe closes nothing meanwhile.
        card("Three").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertEquals(4, cards().size)

        tap(TAB_SELECT_END_TAG)
        compose.onNodeWithTag(TAB_DOCK_TAG).assertIsDisplayed()
        compose.onNodeWithTag(TAB_BULK_BAR_TAG).assertDoesNotExist()
    }

    @Test
    fun theSelectButtonStartsWithNothingChosen() {
        show()
        tap(TAB_SELECT_TAG)
        compose.onNodeWithText("0 selected").assertIsDisplayed()
        listOf(TAB_BULK_GROUP_TAG, TAB_BULK_BOOKMARK_TAG, TAB_BULK_CLOSE_TAG)
            .forEach { compose.onNodeWithTag(it).assertIsNotEnabled() }

        tap(TAB_SELECT_ALL_TAG)
        compose.onNodeWithText("4 selected").assertIsDisplayed()
        compose.onNodeWithContentDescription("Deselect all").performClick()
        compose.onNodeWithText("0 selected").assertIsDisplayed()
        assertTrue("still selecting", selection.isActive)
    }

    @Test
    fun aHeaderChoosesItsWholeGroupFoldedTabsToo() {
        tabs = grouped(collapsed = true)
        show()
        header().performTouchInput { longClick() }
        compose.onNodeWithText("3 selected").assertIsDisplayed()
        header().assertIsOn()
        header().performClick()
        compose.onNodeWithText("0 selected").assertIsDisplayed()
        assertTrue("a tap folds nothing while selecting", tabs.normalGroups.single().isCollapsed)
    }

    @Test
    fun leavingTheSwitcherEndsTheSelection() {
        show()
        hold("Two")
        open = false
        compose.waitForIdle()
        assertFalse(selection.isActive)
    }

    // What is done with them

    @Test
    fun groupingWithoutGroupsAsksForANameStraightAway() {
        show()
        hold("Two")
        card("Four").performClick()
        tap(TAB_BULK_GROUP_TAG)
        compose.onNodeWithTag(TAB_GROUP_PICKER_TAG).assertDoesNotExist()
        compose.onNodeWithTag(TAB_GROUP_NAME_TAG).performTextInput("Trip")
        compose.onNodeWithContentDescription("Rose").performClick()
        tap(TAB_GROUP_SAVE_TAG)
        compose.waitForIdle()

        assertEquals(listOf("one", "two", "four", "three"), order())
        assertEquals(TabGroup("new", "Trip", TabGroupColor.Rose), tabs.normalGroups.single())
        assertFalse(selection.isActive)
    }

    @Test
    fun aChosenTabThatClosedMeanwhileDoesNotStopTheOthers() {
        show()
        hold("Two")
        card("Four").performClick()
        tap(TAB_BULK_GROUP_TAG)
        compose.runOnIdle { tabs = tabs.withTabs(isPrivate = false, tabs.normalTabs.filter { it.id != "two" }) }
        tap(TAB_GROUP_SAVE_TAG)
        compose.waitForIdle()
        assertEquals(listOf("four"), tabs.normalTabs.filter { it.groupId == "new" }.map { it.id })
    }

    @Test
    fun chosenTabsJoinAnExistingGroupOrLeaveTheirs() {
        tabs = grouped()
        show()
        hold("Four")
        tap(TAB_BULK_GROUP_TAG)
        compose.onNodeWithTag(TAB_GROUP_PICK_REMOVE_TAG).assertDoesNotExist()
        tap(TAB_GROUP_PICK_TAG)
        compose.waitForIdle()
        assertEquals("work", tabs.find("four")!!.groupId)

        hold("Two")
        tap(TAB_BULK_GROUP_TAG)
        tap(TAB_GROUP_PICK_REMOVE_TAG)
        compose.waitForIdle()
        assertEquals(listOf("one", "three", "four", "two"), order())
        assertEquals(null, tabs.find("two")!!.groupId)
    }

    @Test
    fun aNewGroupTakesAColorNoOtherHas() {
        tabs = grouped()
        assertEquals(TabGroupColor.Teal, nextGroupColor(tabs.normalGroups))
        assertEquals(TabGroupColor.Blue, nextGroupColor(emptyList()))
    }

    @Test
    fun bookmarkingHandsOverTheChosenTabs() {
        show()
        hold("Two")
        card("One").performClick()
        tap(TAB_BULK_BOOKMARK_TAG)
        assertEquals(listOf(listOf("one", "two")), bookmarked)
        assertFalse(selection.isActive)
    }

    @Test
    fun closingChosenTabsCanBeUndoneExactly() {
        tabs = grouped()
        val before = tabs
        show()
        hold("One")
        card("Three").performClick()
        compose.mainClock.autoAdvance = false
        tap(TAB_BULK_CLOSE_TAG)
        advance(SETTLE_MS)
        assertEquals(listOf("Two", "Four"), cards())
        compose.onNodeWithText("Closed 2 tabs").assertIsDisplayed()
        assertTrue(closes.isEmpty())

        compose.onNodeWithText("Undo").performClick()
        advance(SETTLE_MS)
        assertEquals(listOf("One", "Two", "Three", "Four"), cards())
        assertEquals("order, active tab and groups are as they were", before, tabs)
        advance(UNDO_TIMEOUT_MS)
        assertTrue(closes.isEmpty())
        compose.mainClock.autoAdvance = true
    }

    @Test
    fun closedTabsGoTogetherOnceTheUndoIsOver() {
        show()
        hold("One")
        card("Two").performClick()
        tap(TAB_BULK_CLOSE_TAG)
        compose.mainClock.advanceTimeBy(UNDO_TIMEOUT_MS + SETTLE_MS)
        compose.waitForIdle()
        assertEquals(listOf(listOf("one", "two")), closes)
    }

    @Test
    fun closeAllCanBeUndoneInTheRegularSet() {
        assertCloseAllUndone(reducedMotion = false)
    }

    @Test
    fun closeAllCanBeUndoneWithReducedMotion() {
        assertCloseAllUndone(reducedMotion = true)
    }

    private fun assertCloseAllUndone(reducedMotion: Boolean) {
        tabs = grouped()
        val before = tabs
        show(reducedMotion)
        compose.mainClock.autoAdvance = false
        tap(TAB_CLOSE_ALL_TAG)
        advance(SETTLE_MS)
        assertTrue(present(TABS_EMPTY_TAG))
        compose.onNodeWithText("Closed 4 tabs").assertIsDisplayed()
        assertFalse("nothing left to close or select", present(TAB_CLOSE_ALL_TAG) || present(TAB_SELECT_TAG))
        compose.onNodeWithText("Undo").performClick()
        advance(SETTLE_MS)
        assertEquals(4, cards().size)
        assertEquals(before, tabs)
        assertTrue(closes.isEmpty())
        compose.mainClock.autoAdvance = true
    }

    @Test
    fun closingEveryPrivateTabAsksFirst() {
        tabs = state().copy(privateTabs = listOf(tab("p1", true), tab("p2", true)), activePrivateTabId = "p1")
        showingPrivate = true
        show()
        tap(TAB_CLOSE_ALL_TAG)
        compose.onNodeWithText("Close 2 private tabs?").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        assertTrue(closes.isEmpty())
        assertEquals(2, tabs.privateTabs.size)

        tap(TAB_CLOSE_ALL_TAG)
        tap(TAB_CLOSE_PRIVATE_CONFIRM_TAG)
        compose.waitForIdle()
        assertEquals(listOf(listOf("p1", "p2")), closes)
        assertFalse("private tabs never come back", present(TAB_UNDO_TAG))
        compose.onNodeWithTag(PRIVATE_TABS_EMPTY_TAG).assertIsDisplayed()
    }

    @Test
    fun aSinglePrivateTabClosesWithoutAsking() {
        tabs =
            state().copy(privateTabs = listOf(tab("p1", true)), activePrivateTabId = "p1", mode = BrowsingMode.Private)
        showingPrivate = true
        show()
        tap(TAB_CLOSE_ALL_TAG)
        compose.waitForIdle()
        assertEquals(listOf(listOf("p1")), closes)
    }

    private fun present(tag: String): Boolean =
        compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun advance(ms: Long) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    private companion object {
        val TITLES = listOf("One", "Two", "Three", "Four", "p1", "p2")
        const val HALFWAY_MS = 80L
        const val SETTLE_MS = 1_500L

        fun tab(
            id: String,
            isPrivate: Boolean = false,
            title: String = id,
            group: String? = null,
        ) = TabModel(id, isPrivate, url = "https://$id.example/", title = title, groupId = group)

        fun state() =
            BrowserTabsState(
                normalTabs = listOf("One", "Two", "Three", "Four").map { tab(it.lowercase(), title = it) },
                activeNormalTabId = "one",
            )

        /** One, Two and Three in Work, One on screen. */
        fun grouped(collapsed: Boolean = false) =
            state().grouping(
                setOf("one", "two", "three"),
                TabGroup("work", "Work", TabGroupColor.Blue, isCollapsed = collapsed),
            )!!
    }
}
