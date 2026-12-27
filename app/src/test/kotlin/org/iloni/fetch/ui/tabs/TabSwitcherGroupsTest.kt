package org.iloni.fetch.ui.tabs

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.LayoutDirection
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
import org.iloni.fetch.ui.HOLD_TOOLTIP_TAG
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
    private val split = mutableListOf<Pair<String, String>>()
    private var hasRoomForTwo by mutableStateOf(true)
    private var direction = LayoutDirection.Ltr

    private fun show(reducedMotion: Boolean = false) {
        compose.setContent {
            FetchTheme(reducedMotion = reducedMotion) {
                CompositionLocalProvider(LocalLayoutDirection provides direction) {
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
                                onSplit = { a: String, b: String -> split += a to b }.takeIf { hasRoomForTwo },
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
        assertEquals("from the top row down", listOf("One", "Three", "Two", "Four"), cards())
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
    fun aGroupIsOneFullWidthCardUnderItsTabs() {
        tabs = grouped()
        show()
        val group = bounds(TAB_GROUP_CARD_TAG)
        for (title in listOf("One", "Two", "Three")) {
            val card = card(title).fetchSemanticsNode().boundsInRoot
            assertTrue("$title lies on it", group.contains(card.topLeft) && group.contains(card.bottomRight))
        }
        assertEquals("they fill it from the bottom left", center("Three").y, center("Two").y, 1f)
        assertTrue(center("Three").x < center("Two").x && center("One").y < center("Three").y)
        val four = card("Four").fetchSemanticsNode().boundsInRoot
        assertTrue(four.top >= group.bottom)
        assertEquals("the group starts where loose cards do", four.left, group.left, 1f)
        assertTrue("and takes both columns", group.width > four.width * 2)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun onATabletAGroupTakesTheWholeWidthToo() {
        tabs = grouped()
        show()
        val group = bounds(TAB_GROUP_CARD_TAG)
        val one = card("One").fetchSemanticsNode().boundsInRoot
        val three = card("Three").fetchSemanticsNode().boundsInRoot
        val four = card("Four").fetchSemanticsNode().boundsInRoot
        assertEquals("its tabs share a row", one.top, three.top, 1f)
        assertTrue("room for all four columns", group.width > four.width * 4)
        assertTrue("the newer tab is below it", four.top > group.bottom)
    }

    @Test
    fun aHeaderInALongGridStaysUnderTheFingerAsItsGroupFolds() {
        val group = TabGroup("work", "Work", TabGroupColor.Blue)
        tabs =
            BrowserTabsState(
                normalTabs = (1..30).map { tab("t$it", title = "Tab $it") },
                activeNormalTabId = "t30",
            ).grouping(setOf("t12", "t13", "t14", "t15"), group)!!
        show()
        // To the middle of the grid, where it can scroll either way.
        val far = bounds(TAB_GRID_TAG).height
        compose.onNodeWithTag(TAB_GRID_TAG).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, far * 1.5f) }
        compose.waitForIdle()
        val top = bounds(TAB_GROUP_HEADER_TAG).top
        for (cards in listOf("folded", "open")) {
            header().performClick()
            compose.waitForIdle()
            assertEquals("its group $cards", top, bounds(TAB_GROUP_HEADER_TAG).top, 1f)
        }
    }

    @Test
    fun theGridOpensWithTheActiveTabsHeaderClearOfTheTopControls() {
        tabs = grouped()
        show()
        val closeAll = compose.onNodeWithTag(TAB_CLOSE_ALL_TAG).fetchSemanticsNode().boundsInRoot
        assertTrue(header().fetchSemanticsNode().boundsInRoot.top >= closeAll.bottom)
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
        listOf(TAB_BULK_GROUP_TAG, TAB_BULK_BOOKMARK_TAG, TAB_BULK_SPLIT_TAG, TAB_BULK_CLOSE_TAG)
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

    @Test
    fun draggingOnFromAHoldChoosesEverythingUpToTheFinger() {
        show()
        val one = center("One")
        val two = center("Two")
        val four = center("Four")
        root().performTouchInput {
            down(one)
            advanceEventTime(HOLD_MS)
            moveTo(two)
            moveTo(four)
        }
        compose.onNodeWithText("4 selected").assertIsDisplayed()
        // Back again, it lets go of what it only passed over.
        root().performTouchInput {
            moveTo(two)
            up()
        }
        compose.onNodeWithText("2 selected").assertIsDisplayed()
        card("One").assertIsOn()
        card("Two").assertIsOn()
        card("Three").assertIsOff()
        assertEquals("nothing was opened or closed", 4, cards().size)
        assertFalse(selection.isDragging)
    }

    @Test
    fun readFromRightToLeftADragChoosesWhatIsUnderTheFinger() {
        direction = LayoutDirection.Rtl
        show()
        val four = center("Four")
        val two = center("Two")
        assertTrue("the first card is on the right", four.x > center("Three").x)
        root().performTouchInput {
            down(four)
            advanceEventTime(HOLD_MS)
            moveTo(two)
            up()
        }
        compose.onNodeWithText("3 selected").assertIsDisplayed()
        card("One").assertIsOff()
    }

    @Test
    fun aSecondDragAddsToWhatIsChosen() {
        show()
        hold("One")
        val three = center("Three")
        val four = center("Four")
        root().performTouchInput {
            down(four)
            advanceEventTime(HOLD_MS)
            moveTo(three)
            up()
        }
        compose.onNodeWithText("3 selected").assertIsDisplayed()
        card("Two").assertIsOff()
    }

    @Test
    fun aDragAcrossAFoldedGroupTakesItsTabsAlong() {
        tabs = tabs.grouping(setOf("two", "three"), TabGroup("work", "Work", TabGroupColor.Blue, isCollapsed = true))!!
        show()
        val one = center("One")
        val four = center("Four")
        root().performTouchInput {
            down(one)
            advanceEventTime(HOLD_MS)
            moveTo(four)
            up()
        }
        compose.onNodeWithText("4 selected").assertIsDisplayed()
    }

    @Test
    fun aFingerSelectingNearTheDockScrollsTheGridOn() {
        tabs =
            BrowserTabsState(
                normalTabs = (1..20).map { tab("t$it", title = "Tab $it") },
                activeNormalTabId = "t1",
            )
        show()
        val first = center("Tab 1")
        val dock = bounds(TAB_DOCK_TAG)
        root().performTouchInput {
            down(first)
            advanceEventTime(HOLD_MS)
            moveTo(Offset(first.x, dock.top - 30f))
        }
        compose.waitForIdle()
        assertTrue("it went on to the bottom", "t19" in selection)
        assertTrue("t1" in selection)

        // Straight to the other end, with nowhere between them where it pulls neither way.
        root().performTouchInput { moveTo(Offset(first.x, 10f)) }
        compose.waitForIdle()
        root().performTouchInput { up() }
        val scrolled =
            compose
                .onNodeWithTag(
                    TAB_GRID_TAG,
                ).fetchSemanticsNode()
                .config[SemanticsProperties.VerticalScrollAxisRange]
        assertEquals("and back to the top", scrolled.maxValue(), scrolled.value(), 0f)
    }

    @Test
    fun aHoldWithoutAFingerDragsNothing() {
        show()
        card("Two").performSemanticsAction(SemanticsActions.OnLongClick)
        compose.onNodeWithText("1 selected").assertIsDisplayed()
        assertFalse(selection.isDragging)
    }

    // The dock and the controls above

    @Test
    fun theDocksGlassWidensIntoTheBar() {
        show()
        val toggle = bounds(TAB_SEGMENTS_TAG)
        val done = bounds(TAB_DONE_TAG)
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { selection.start(listOf("one")) }
        val widths =
            (1..40).map {
                compose.mainClock.advanceTimeByFrame()
                compose.waitForIdle()
                bounds(TAB_DOCK_GLASS_TAG).width
            }
        assertEquals("from the toggle", toggle.width, widths.first(), toggle.width / 5)
        assertTrue(
            "through what lies between",
            widths.count { it > toggle.width + 10 && it < done.right - toggle.left - 10 } > 3,
        )
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals("over the whole dock", done.right - toggle.left, bounds(TAB_DOCK_GLASS_TAG).width, 1f)

        compose.runOnUiThread { selection.end() }
        compose.waitForIdle()
        assertEquals("and back", toggle.width, bounds(TAB_DOCK_GLASS_TAG).width, 1f)
    }

    @Test
    fun theControlsAboveLieFlatUntilCardsComeUnderThem() {
        tabs = BrowserTabsState(normalTabs = (1..12).map { tab("t$it", title = "Tab $it") }, activeNormalTabId = "t1")
        show()
        assertFalse("clear of them at the top", present(TAB_TOP_GLASS_TAG))
        compose.onNodeWithTag(TAB_GRID_TAG).scrollFar()
        compose.waitForIdle()
        assertTrue("under them", present(TAB_TOP_GLASS_TAG))
        compose.onNodeWithTag(TAB_GRID_TAG).scrollFar(down = false)
        compose.waitForIdle()
        assertFalse(present(TAB_TOP_GLASS_TAG))
    }

    @Test
    fun theyStillHaveGlassAfterAQuickLookAtTheOtherSet() {
        tabs =
            BrowserTabsState(
                normalTabs = (1..12).map { tab("t$it", title = "Tab $it") },
                privateTabs = listOf(tab("p1", true)),
                activeNormalTabId = "t1",
                activePrivateTabId = "p1",
            )
        show()
        compose.mainClock.autoAdvance = false
        for (private in listOf(true, false)) {
            compose.runOnUiThread { showingPrivate = private }
            advance(32)
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithTag(TAB_GRID_TAG).scrollFar()
        compose.waitForIdle()
        assertTrue(present(TAB_TOP_GLASS_TAG))
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun besideTheGridTheControlsStayFlat() {
        tabs = BrowserTabsState(normalTabs = (1..30).map { tab("t$it", title = "Tab $it") }, activeNormalTabId = "t30")
        show()
        assertFalse(present(TAB_TOP_GLASS_TAG))
    }

    @Test
    fun holdingAButtonSaysWhatItDoesWithoutDoingIt() {
        show()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(TAB_CLOSE_ALL_TAG).performTouchInput { down(center) }
        advance(SETTLE_MS)
        compose.onNodeWithTag(HOLD_TOOLTIP_TAG).assertTextEquals("Close all tabs").assertIsDisplayed()
        assertTrue(bounds(HOLD_TOOLTIP_TAG).top > bounds(TAB_CLOSE_ALL_TAG).bottom)
        compose.onNodeWithTag(TAB_CLOSE_ALL_TAG).performTouchInput { up() }
        advance(SETTLE_MS * 2)
        compose.mainClock.autoAdvance = true
        assertFalse("gone after a moment", present(HOLD_TOOLTIP_TAG))
        assertFalse("nothing was selected", selection.isActive)
        assertEquals("nothing was closed", 4, cards().size)
        assertFalse(present(TAB_UNDO_TAG))
    }

    @Test
    fun aLongNameStaysClearOfTheSides() {
        tabs =
            BrowserTabsState(
                normalTabs = listOf(tab("one", title = "A headline that goes on ".repeat(30))),
                activeNormalTabId = "one",
            )
        show()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Close A headline", substring = true).performTouchInput { down(center) }
        advance(SETTLE_MS)
        val tip = bounds(HOLD_TOOLTIP_TAG)
        val screen = bounds(TAB_SWITCHER_TAG)
        assertTrue("$tip in $screen", tip.left >= screen.left + 8f && tip.right <= screen.right - 8f)
        compose.onNodeWithContentDescription("Close A headline", substring = true).performTouchInput { up() }
        compose.mainClock.autoAdvance = true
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
    fun exactlyTwoChosenTabsOpenInSplitViewTheFirstOneFirst() {
        show()
        hold("Three")
        compose.onNodeWithTag(TAB_BULK_SPLIT_TAG).assertIsNotEnabled()
        card("One").performClick()
        tap(TAB_BULK_SPLIT_TAG)
        compose.waitForIdle()
        assertEquals(listOf("three" to "one"), split)
        assertFalse("the switcher leaves", open)
        assertFalse(selection.isActive)
    }

    @Test
    fun withoutRoomForTwoTheChosenTabsCannotBeSplit() {
        hasRoomForTwo = false
        show()
        hold("Three")
        card("One").performClick()
        compose.onNodeWithTag(TAB_BULK_SPLIT_TAG).assertIsDisplayed().assertIsNotEnabled()
    }

    @Test
    fun tabsOfOneDragCountInTheListsOrder() {
        val order = listOf("one", "two", "three")
        selection.hold(listOf("three"))
        selection.dragTo(listOf("two"), order)
        assertEquals(listOf("two", "three"), selection.inOrder)
        selection.drop()
        selection.toggle(listOf("one"))
        assertEquals("one chosen later comes later", listOf("two", "three", "one"), selection.inOrder)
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
        assertEquals(listOf("One", "Three", "Two", "Four"), cards())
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

    private fun root() = compose.onNodeWithTag(TAB_SWITCHER_TAG)

    private fun center(title: String): Offset = card(title).fetchSemanticsNode().boundsInRoot.center

    private fun bounds(tag: String): Rect =
        compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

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
        const val HOLD_MS = 700L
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
