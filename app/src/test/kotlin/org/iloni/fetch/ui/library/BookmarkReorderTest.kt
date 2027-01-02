package org.iloni.fetch.ui.library

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.core.data.bookmarks.Bookmark
import org.iloni.fetch.core.data.bookmarks.BookmarkFolder
import org.iloni.fetch.core.data.bookmarks.BookmarkOrder
import org.iloni.fetch.core.design.FetchTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h891dp")
class BookmarkReorderTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val bookmarks =
        FakeBookmarkRepository(
            listOf("One", "Two", "Three").mapIndexed { index, name ->
                Bookmark(index + 1L, name, "https://$name.example/", null, 0, 0, position = index)
            },
            listOf("Work", "Home").mapIndexed { index, name ->
                BookmarkFolder(index + 10L, name, null, 0, 0, position = index)
            },
        )
    private val opened = mutableListOf<String>()
    private var order by mutableStateOf(BookmarkOrder.Own)

    private fun showSheet() {
        compose.setContent {
            FetchTheme {
                BookmarksSheet(
                    bookmarks = bookmarks,
                    shortcuts = FakeShortcutRepository(),
                    onOpen = { opened += it },
                    order = order,
                    onOrderChange = { order = it },
                )
            }
        }
    }

    private fun row(name: String) =
        compose.onNode(hasText(name) and (hasTestTag(BOOKMARK_ROW_TAG) or hasTestTag(BOOKMARK_FOLDER_ROW_TAG)))

    private fun list() = compose.onNodeWithTag(BOOKMARK_LIST_TAG)

    private fun centerY(name: String) =
        row(name)
            .fetchSemanticsNode()
            .boundsInRoot.center.y

    /** The rows from top to bottom. */
    private fun shown(vararg names: String) = names.sortedBy { centerY(it) }

    private fun press(name: String) {
        row(name).performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
        }
        compose.mainClock.advanceTimeBy(1_000)
    }

    /** Holds [name] and takes it to where [target] is, without letting go. */
    private fun drag(
        name: String,
        target: String,
    ) {
        val by = centerY(target) - centerY(name)
        press(name)
        list().performTouchInput { repeat(STEPS) { moveBy(Offset(0f, by / STEPS)) } }
        compose.waitForIdle()
    }

    private fun release() {
        list().performTouchInput { up() }
        compose.waitForIdle()
    }

    private fun assertNothingSelected() {
        compose.onNodeWithTag(BOOKMARK_BULK_BAR_TAG).assertDoesNotExist()
        assertTrue(opened.isEmpty())
    }

    @Test
    fun draggingAHeldBookmarkMovesItOnceItIsLetGo() {
        showSheet()
        drag("One", target = "Three")
        assertEquals(listOf("Two", "Three", "One"), shown("One", "Two", "Three"))
        assertTrue("nothing is written on the way", bookmarks.reorders.isEmpty())
        assertNothingSelected()

        release()
        assertEquals(listOf(null to listOf(2L, 3L, 1L)), bookmarks.reorders)
        assertEquals(listOf("Two", "Three", "One"), shown("One", "Two", "Three"))
        assertNothingSelected()
    }

    @Test
    fun foldersStayAmongThemselves() {
        showSheet()
        drag("Work", target = "Three")
        release()
        assertEquals(listOf(null to listOf(11L, 10L)), bookmarks.reorders)
        assertEquals(listOf("Home", "Work", "One"), shown("One", "Work", "Home"))
    }

    @Test
    fun aHoldThatDoesNotMoveSelects() {
        showSheet()
        press("Two")
        release()
        compose.onNodeWithText("1 selected").assertIsDisplayed()
        assertTrue(bookmarks.reorders.isEmpty())

        // Dragged while selecting, a row moves and what was chosen stays so.
        drag("One", target = "Three")
        release()
        assertEquals(listOf(null to listOf(2L, 3L, 1L)), bookmarks.reorders)
        compose.onNodeWithText("1 selected").assertIsDisplayed()
    }

    @Test
    fun backCallsTheDragOff() {
        showSheet()
        drag("One", target = "Three")
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals(listOf("One", "Two", "Three"), shown("One", "Two", "Three"))
        assertFalse("Back went no further", compose.activity.isFinishing)
        release()
        assertTrue(bookmarks.reorders.isEmpty())
        assertNothingSelected()
    }

    @Test
    fun aSecondFingerOrATouchTakenAwayCallsTheDragOff() {
        showSheet()
        drag("One", target = "Three")
        list().performTouchInput {
            down(1, centerRight)
            up(1)
            up()
        }
        compose.waitForIdle()
        assertEquals(listOf("One", "Two", "Three"), shown("One", "Two", "Three"))

        drag("One", target = "Three")
        list().performTouchInput { cancel() }
        compose.waitForIdle()
        assertEquals(listOf("One", "Two", "Three"), shown("One", "Two", "Three"))
        assertTrue(bookmarks.reorders.isEmpty())
        assertNothingSelected()
    }

    @Test
    fun anOrderThatCouldNotBeWrittenIsGivenUp() {
        bookmarks.keepsOrder = false
        showSheet()
        drag("One", target = "Three")
        release()
        compose.mainClock.advanceTimeBy(5_000)
        compose.waitForIdle()
        assertEquals(1, bookmarks.reorders.size)
        assertEquals(listOf("One", "Two", "Three"), shown("One", "Two", "Three"))
    }

    @Test
    fun aRowHeldAtTheFootOfALongListScrollsIt() {
        bookmarks.state.value =
            (1L..60L).map { Bookmark(it, "Page $it.", "https://$it.example/", null, 0, 0, position = it.toInt()) }
        bookmarks.folders.value = emptyList()
        showSheet()
        val by = list().fetchSemanticsNode().boundsInRoot.bottom - centerY("Page 1.")
        press("Page 1.")
        list().performTouchInput { repeat(STEPS) { moveBy(Offset(0f, by / STEPS)) } }
        compose.waitForIdle()
        release()
        val at =
            bookmarks.reorders
                .single()
                .second
                .indexOf(1L)
        assertTrue("the list scrolled to its end under the finger: $at", at >= 56)
    }

    @Test
    fun aHeldRowNeverLeavesItsGroupBehind() {
        bookmarks.folders.value = (1L..30L).map { BookmarkFolder(it + 100, "Folder $it.", null, 0, 0, it.toInt()) }
        showSheet()
        list().performScrollToIndex(33)
        compose.waitForIdle()
        val by = centerY("Three") - list().fetchSemanticsNode().boundsInRoot.top
        press("Three")
        list().performTouchInput { repeat(STEPS) { moveBy(Offset(0f, -by / STEPS)) } }
        compose.waitForIdle()
        row("Three").assertIsDisplayed()
        row("Two").assertIsDisplayed()
        release()
        assertEquals(listOf(null to listOf(3L, 1L, 2L)), bookmarks.reorders)
        row("Three").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w800dp-h600dp")
    fun movedOnWithoutADragARowStaysInSight() {
        bookmarks.folders.value = (1L..40L).map { BookmarkFolder(it + 100, "Folder $it.", null, 0, 0, it.toInt()) }
        showSheet()
        repeat(25) {
            row("Folder 1.")
                .fetchSemanticsNode()
                .config[SemanticsActions.CustomActions]
                .single { it.label == "Move later" }
                .let { action -> compose.runOnIdle { action.action() } }
            compose.waitForIdle()
            val dock = compose.onNodeWithTag(LIBRARY_DOCK_TAG).fetchSemanticsNode().boundsInRoot
            val at = row("Folder 1.").fetchSemanticsNode().boundsInRoot
            assertTrue("the row is above the dock: $at, $dock", at.bottom <= dock.top + 1f)
        }
        row("Folder 1.").assert(hasStateDescription("26 of 40"))
    }

    @Test
    fun assistiveTechnologyMovesARowWithoutADrag() {
        showSheet()

        fun actions(name: String) =
            row(name)
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsActions.CustomActions)
        assertEquals(listOf("Move later"), actions("One")?.map { it.label })
        assertEquals(listOf("Move earlier", "Move later"), actions("Two")?.map { it.label })
        assertEquals(listOf("Move earlier"), actions("Three")?.map { it.label })

        compose.runOnIdle { actions("Three")!!.single().action() }
        compose.waitForIdle()
        assertEquals(listOf(null to listOf(1L, 3L, 2L)), bookmarks.reorders)
        row("Three").assert(hasStateDescription("2 of 3"))

        // Holding without a finger has nothing to drag: it selects.
        row("Three").performSemanticsAction(SemanticsActions.OnLongClick)
        compose.onNodeWithText("1 selected").assertIsDisplayed()
        assertNull(actions("One"))
    }

    @Test
    fun sortedByNameNothingIsDragged() {
        showSheet()
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithTag(BOOKMARKS_SORT_TAG).performClick()
        compose.waitForIdle()
        assertEquals(BookmarkOrder.Name, order)
        assertEquals(listOf("Home", "Work", "One", "Three", "Two"), shown("One", "Two", "Three", "Work", "Home"))

        drag("One", target = "Two")
        release()
        assertTrue(bookmarks.reorders.isEmpty())
        assertEquals(listOf("One", "Three", "Two"), shown("One", "Two", "Three"))
    }

    @Test
    fun resultsAreNotDragged() {
        showSheet()
        compose.onNodeWithTag(LIBRARY_SEARCH_TAG).performTextInput("example")
        drag("One", target = "Two")
        release()
        assertTrue(bookmarks.reorders.isEmpty())
    }

    private companion object {
        const val STEPS = 20
    }
}
