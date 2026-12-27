package org.iloni.fetch.ui.tabs

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.iloni.fetch.core.design.FetchTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class TabSwitcherTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val selected = mutableListOf<String>()
    private val closed = mutableListOf<String>()
    private val shownSets = mutableListOf<Boolean>()
    private var newTabs = 0
    private var closedAll = 0
    private var undos = 0
    private var dismissals = 0

    private val actions =
        TabSwitcherActions(
            onSelect = { selected += it },
            onClose = { closed += it },
            onNewTab = { newTabs++ },
            onShowPrivate = { shownSets += it },
            onCloseAll = { closedAll++ },
            onUndo = { undos++ },
            onDismiss = { dismissals++ },
        )

    private fun show(
        normal: List<TabCard> = NORMAL,
        private: List<TabCard> = emptyList(),
        showingPrivate: Boolean = false,
        pictures: TabPictures? = null,
        undoTabs: List<TabCard> = emptyList(),
    ) {
        compose.setContent {
            FetchTheme {
                TabSwitcher(
                    normalTabs = normal,
                    privateTabs = private,
                    showingPrivate = showingPrivate,
                    actions = actions,
                    pictures = pictures,
                    undoTabs = undoTabs,
                )
            }
        }
    }

    private fun card(title: String) = compose.onNode(hasText(title) and hasAnyAncestor(hasTestTag(TAB_GRID_TAG)))

    @Test
    fun laysTheTabsOutInTwoColumnsAgainstTheBottom() {
        show()
        val bounds = compose.onAllNodesWithTag(TAB_CARD_TAG).fetchSemanticsNodes().map { it.boundsInRoot }
        assertEquals(3, bounds.size)
        // The oldest is alone in the top row, at the left; the newest is at the bottom left, with the one before beside it.
        val (one, two, three) = listOf("One", "Two", "Three").map { card(it).fetchSemanticsNode().boundsInRoot }
        assertEquals(three.top, two.top, 0.5f)
        assertTrue(two.left > three.right)
        assertEquals(three.left, one.left, 0.5f)
        assertTrue(one.bottom < three.top)

        // A short set sits right above the dock, under the thumb, not at the top.
        val dock = compose.onNodeWithTag(TAB_DOCK_TAG).fetchSemanticsNode().boundsInRoot
        val gap = with(compose.density) { (dock.top - three.bottom).toDp() }
        assertTrue("cards sit just above the dock, $gap away", gap in 0.dp..64.dp)
        assertTrue(one.top > rootHeight() / 3)
    }

    @Test
    fun marksTheActiveTabAndSelectsOnTap() {
        show()
        card("Two").assertIsSelected()
        card("One").assertIsNotSelected()
        card("One").performClick()
        assertEquals(listOf("one"), selected)
    }

    @Test
    fun closesATabWithItsButton() {
        show()
        compose.onNodeWithContentDescription("Close Three").performClick()
        assertEquals(listOf("three"), closed)
        assertTrue(selected.isEmpty())
    }

    @Test
    fun closesATabWithASidewaysSwipe() {
        show()
        card("One").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertEquals(listOf("one"), closed)
    }

    @Test
    fun aShortSwipeSnapsBack() {
        show()
        card(
            "One",
        ).performTouchInput { swipeLeft(startX = centerX, endX = centerX - width * 0.1f, durationMillis = 600) }
        compose.waitForIdle()
        assertTrue(closed.isEmpty())
        card("One").assertIsDisplayed()
    }

    @Test
    fun aCardWithoutAPictureShowsItsHost() {
        show()
        compose.onNodeWithText("one.example").assertIsDisplayed()
        compose.onNodeWithText("O").assertIsDisplayed()
        compose.onNodeWithTag(TAB_PICTURE_TAG, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun aCardShowsItsPictureOnceTaken() {
        val pictures = FakePictures()
        show(pictures = pictures)
        compose.onNodeWithTag(TAB_PICTURE_TAG, useUnmergedTree = true).assertDoesNotExist()

        compose.runOnIdle { pictures.put("two", Bitmap.createBitmap(48, 96, Bitmap.Config.ARGB_8888).asImageBitmap()) }
        compose.onNodeWithTag(TAB_PICTURE_TAG, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("two.example").assertDoesNotExist()
    }

    @Test
    fun theToggleShowsEachSetWithItsCount() {
        var showingPrivate by mutableStateOf(false)
        compose.setContent {
            FetchTheme {
                TabSwitcher(
                    normalTabs = NORMAL,
                    privateTabs = PRIVATE,
                    showingPrivate = showingPrivate,
                    actions = actions.copy(onShowPrivate = { showingPrivate = it }),
                )
            }
        }
        compose.onNodeWithContentDescription("Tabs, 3 open").assertIsSelected()
        compose.onNodeWithContentDescription("Private tabs, 1 open").assertIsNotSelected()

        compose.onNodeWithTag(TAB_SEGMENT_PRIVATE_TAG).performClick()
        compose.onNodeWithTag(TAB_SEGMENT_PRIVATE_TAG).assertIsSelected()
        compose.onNodeWithTag(PRIVATE_TAB_GRID_TAG).assertIsDisplayed()
        compose.onNodeWithText("Secret").assertIsDisplayed()
        compose.onNodeWithText("One").assertDoesNotExist()
        compose.onNodeWithContentDescription("New private tab").assertIsDisplayed()

        compose.onNodeWithTag(TAB_SEGMENT_REGULAR_TAG).performClick()
        compose.onNodeWithText("One").assertIsDisplayed()
        compose.onNodeWithContentDescription("New tab").assertIsDisplayed()
    }

    @Test
    fun closeAllIsAnIconAloneInTheTopRightCorner() {
        show()
        val root = bounds(TAB_SWITCHER_TAG)
        val closeAll = bounds(TAB_CLOSE_ALL_TAG)
        assertTrue("it is at the top", closeAll.bottom < root.height / 8)
        assertEquals(
            "a gutter from the right",
            16f,
            with(compose.density) { (root.right - closeAll.right).toDp().value },
            1f,
        )
        assertTrue("Select is at the far left", bounds(TAB_SELECT_TAG).right < root.width / 4)
        compose.onNodeWithText("Close all tabs").assertDoesNotExist()
        compose.onNodeWithContentDescription("Close all tabs").performClick()
        assertEquals(1, closedAll)
    }

    @Test
    fun thePrivateSetHasTheSameIconUnderItsOwnName() {
        show(private = PRIVATE, showingPrivate = true)
        compose.onNodeWithContentDescription("Close all private tabs").performClick()
        assertEquals(1, closedAll)
    }

    @Test
    fun theCardsStartClearOfTheTopControls() {
        show(normal = List(12) { TabCard("t$it", "Tab $it", "", isActive = it == 0) })
        val first =
            compose
                .onAllNodesWithTag(TAB_CARD_TAG)
                .fetchSemanticsNodes()
                .first()
                .boundsInRoot
        assertTrue(first.top >= bounds(TAB_CLOSE_ALL_TAG).bottom)
    }

    @Test
    fun theDockOpensANewTabAndIsDone() {
        show()
        compose.onNodeWithContentDescription("New tab").performClick()
        // Done is an icon, named for what it does.
        compose.onNodeWithText("Done").assertDoesNotExist()
        compose.onNodeWithContentDescription("Done").assertHasClickAction().performClick()
        assertEquals(1, newTabs)
        assertEquals(1, dismissals)
    }

    @Test
    fun theToggleLeadsThenNewTabThenDone() {
        show()
        assertDockInOrder()
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp")
    fun aNarrowPhoneKeepsTheDockInOneRow() {
        show(private = PRIVATE, showingPrivate = true)
        assertDockInOrder()
        listOf(TAB_NEW_TAG, TAB_DONE_TAG, TAB_SEGMENT_REGULAR_TAG, TAB_SEGMENT_PRIVATE_TAG, TAB_CLOSE_ALL_TAG)
            .forEach { tag -> assertTouchTarget(bounds(tag), tag) }
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun aTabletKeepsTheDockTogetherInTheMiddle() {
        show()
        assertDockInOrder()
        val root = compose.onNodeWithTag(TAB_SWITCHER_TAG).fetchSemanticsNode().boundsInRoot
        val dockWidth = with(compose.density) { (bounds(TAB_DONE_TAG).right - bounds(TAB_SEGMENTS_TAG).left).toDp() }
        assertTrue("the dock is $dockWidth wide", dockWidth <= 480.dp)
        assertTrue(bounds(TAB_SEGMENTS_TAG).left > root.width / 4)
    }

    @Test
    fun anEmptySetSaysSo() {
        show(normal = emptyList())
        compose.onNodeWithTag(TABS_EMPTY_TAG).assertIsDisplayed()
        compose.onNodeWithText("No open tabs").assertIsDisplayed()
        compose.onNodeWithTag(TAB_NEW_TAG).assertIsDisplayed()
    }

    @Test
    fun anEmptyPrivateSetSaysSo() {
        show(showingPrivate = true)
        compose.onNodeWithTag(PRIVATE_TABS_EMPTY_TAG).assertIsDisplayed()
        compose.onNodeWithTag(TAB_SELECT_TAG).assertDoesNotExist()
        compose.onNodeWithTag(TAB_CLOSE_ALL_TAG).assertDoesNotExist()
    }

    @Test
    fun theUndoBarBringsATabBack() {
        show(undoTabs = listOf(TabCard("3", "Three", "three.example", isActive = false)))
        compose.onNodeWithTag(TAB_UNDO_TAG).assertIsDisplayed()
        compose.onNodeWithText("Closed Three").assertIsDisplayed()
        compose.onNodeWithText("Undo").performClick()
        assertEquals(1, undos)
    }

    @Test
    fun everyControlIsAFullTouchTarget() {
        show(private = PRIVATE, showingPrivate = true)
        listOf(TAB_NEW_TAG, TAB_DONE_TAG, TAB_SEGMENT_REGULAR_TAG, TAB_SEGMENT_PRIVATE_TAG, TAB_CLOSE_ALL_TAG)
            .forEach { tag -> assertTouchTarget(compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot, tag) }
        assertTouchTarget(
            compose.onNodeWithContentDescription("Close Secret").fetchSemanticsNode().boundsInRoot,
            "close",
        )
    }

    /** The toggle, New tab and Done in one row, in that order, apart, the row centered. */
    private fun assertDockInOrder() {
        val toggle = bounds(TAB_SEGMENTS_TAG)
        val add = bounds(TAB_NEW_TAG)
        val done = bounds(TAB_DONE_TAG)
        val root = bounds(TAB_SWITCHER_TAG)
        assertTrue("new tab is right of the toggle", toggle.right < add.left)
        assertTrue("done is right of new tab", add.right < done.left)
        assertEquals(add.center.y, toggle.center.y, 1f)
        assertEquals(done.center.y, toggle.center.y, 1f)
        assertEquals(add.height, toggle.height, 1f)
        assertEquals(add.width, done.width, 1f)
        assertEquals(add.width, add.height, 1f)
        assertEquals(root.center.x, (toggle.left + done.right) / 2, 1f)
        // The segments sit inside the toggle, not beside it.
        listOf(TAB_SEGMENT_REGULAR_TAG, TAB_SEGMENT_PRIVATE_TAG).forEach { tag ->
            val segment = bounds(tag)
            assertTrue("$tag sits in the toggle", segment.left >= toggle.left && segment.right <= toggle.right)
        }
    }

    private fun bounds(tag: String): Rect = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private fun assertTouchTarget(
        bounds: Rect,
        name: String,
    ) {
        val minimum = with(compose.density) { 48.dp.toPx() } - 0.5f
        assertTrue("$name is ${bounds.height} px tall", bounds.height >= minimum)
        assertTrue("$name is ${bounds.width} px wide", bounds.width >= minimum)
    }

    private fun rootHeight(): Float =
        compose
            .onNodeWithTag(TAB_SWITCHER_TAG)
            .fetchSemanticsNode()
            .boundsInRoot.height

    private class FakePictures : TabPictures {
        private val pictures = mutableMapOf<String, ImageBitmap>()
        private val mutableChanges = MutableStateFlow(0L)
        override val changes: StateFlow<Long> = mutableChanges

        fun put(
            id: String,
            picture: ImageBitmap,
        ) {
            pictures[id] = picture
            mutableChanges.value++
        }

        override suspend fun load(tabId: String): ImageBitmap? = pictures[tabId]
    }

    private companion object {
        val NORMAL =
            listOf(
                TabCard("one", "One", "one.example", isActive = false),
                TabCard("two", "Two", "two.example", isActive = true),
                TabCard("three", "Three", "three.example", isActive = false),
            )
        val PRIVATE = listOf(TabCard("secret", "Secret", "secret.example", isActive = true))
    }
}
