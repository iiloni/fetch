package org.iloni.fetch.ui.library

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertRangeInfoEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.requestFocus
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.core.data.bookmarks.Bookmark
import org.iloni.fetch.core.data.bookmarks.BookmarkFolder
import org.iloni.fetch.core.data.downloads.DownloadStatus
import org.iloni.fetch.core.data.history.HistoryEntry
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.downloads.DownloadItem
import org.iloni.fetch.ui.downloads.DownloadActions
import org.iloni.fetch.ui.downloads.DownloadsSheetContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** How the library sheets move from one state to the next, and what holds while they do. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class LibraryMotionTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val bookmarks =
        FakeBookmarkRepository(
            (1L..4L).map { Bookmark(it, "Page $it", "https://page$it.example/", null, 0, 0) } +
                Bookmark(5, "Inside", "https://inside.example/", WORK, 0, 0) +
                Bookmark(6, "Deepest", "https://deepest.example/", DOCS, 0, 0),
            listOf(
                BookmarkFolder(WORK, "Work", null, 0, 0),
                BookmarkFolder(DOCS, "Docs", WORK, 0, 0),
                BookmarkFolder(HOME, "Home", null, 0, 0),
                BookmarkFolder(TRIPS, "Trips", null, 0, 0),
            ),
        )
    private val history =
        FakeHistoryRepository(
            List(5) { HistoryEntry(it + 1L, "https://site$it.example/", "Entry $it", 1_000_000L - it, 1) },
        )

    private fun showBookmarks(reducedMotion: Boolean = false) {
        compose.setContent {
            FetchTheme(reducedMotion = reducedMotion) {
                BookmarksSheet(bookmarks = bookmarks, shortcuts = FakeShortcutRepository(), onOpen = {})
            }
        }
        compose.waitForIdle()
    }

    private fun showHistory(reducedMotion: Boolean = false) {
        compose.setContent {
            FetchTheme(reducedMotion = reducedMotion) {
                HistorySheet(
                    history = history,
                    cleaner =
                        BrowsingDataCleaner(history, FakeSiteOverrideRepository(), FakeDownloadRepository()) {},
                    onOpen = {},
                )
            }
        }
        compose.waitForIdle()
    }

    private fun folder(name: String) = compose.onNode(hasText(name) and hasTestTag(BOOKMARK_FOLDER_ROW_TAG))

    private fun exists(text: String) =
        compose.onAllNodes(hasText(text) and !hasSetTextAction()).fetchSemanticsNodes().isNotEmpty()

    private fun left(text: String) =
        compose
            .onNodeWithText(text)
            .fetchSemanticsNode()
            .positionInRoot.x

    private fun top(text: String) =
        compose
            .onNodeWithText(text)
            .fetchSemanticsNode()
            .positionInRoot.y

    /** With the clock held, what was just changed is only seen by the next frame once the app is idle. */
    private fun frames(count: Int) =
        repeat(count) {
            compose.waitForIdle()
            compose.mainClock.advanceTimeByFrame()
        }

    /** Where [text] is, frame by frame from where it first shows, until everything has come to rest. */
    private fun follow(read: () -> Float?): List<Float> {
        val seen = mutableListOf<Float>()
        repeat(60) {
            read()?.let { seen += it }
            compose.mainClock.advanceTimeByFrame()
        }
        return seen
    }

    // Folders

    @Test
    fun aFolderComesInFromTheEndAndGoesBackTheOtherWay() {
        showBookmarks()
        compose.mainClock.autoAdvance = false

        folder("Work").performClick()
        val inward = follow { if (exists("Inside")) left("Inside") else null }
        assertTrue("from the end: ${inward.first()} to ${inward.last()}", inward.first() > inward.last() + 10f)
        assertEquals("never past its place", inward.sortedDescending(), inward)

        compose.onNodeWithContentDescription("Back").performClick()
        val outward = follow { if (exists("Page 1")) left("Page 1") else null }
        assertTrue("from the start: ${outward.first()} to ${outward.last()}", outward.first() < outward.last() - 10f)
    }

    @Test
    fun withReducedMotionAFolderIsInItsPlaceAtOnce() {
        showBookmarks(reducedMotion = true)
        compose.mainClock.autoAdvance = false

        folder("Work").performClick()
        val inward = follow { if (exists("Inside")) left("Inside") else null }

        assertEquals(setOf(inward.last()), inward.toSet())
    }

    @Test
    fun theFolderLeftIsOutOfReachWhileItGoes() {
        showBookmarks()
        compose.mainClock.autoAdvance = false

        folder("Work").performClick()
        frames(4)

        assertTrue("the way in is under way", exists("Inside"))
        assertFalse("no longer there for TalkBack or a second tap", exists("Page 1"))
    }

    @Test
    fun backOnTheWayIntoAFolderTurnsAround() {
        showBookmarks()
        compose.mainClock.autoAdvance = false

        folder("Work").performClick()
        frames(4)
        compose.activity.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()

        compose.onNodeWithText("Page 1").assertIsDisplayed()
        assertFalse(exists("Inside"))
        compose.onNodeWithTag(BOOKMARK_PATH_TAG).assertDoesNotExist()
    }

    @Test
    fun twoFoldersOpenedInQuickSuccessionEndInTheSecond() {
        showBookmarks()
        compose.mainClock.autoAdvance = false

        folder("Work").performClick()
        frames(4)
        folder("Docs").performClick()
        frames(2)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()

        compose.onNodeWithText("Deepest").assertIsDisplayed()
        assertFalse(exists("Inside"))
    }

    // The dock

    @Test
    fun addStepsAsideForASearchAndComesBack() {
        showBookmarks()
        compose.onNodeWithContentDescription("Add bookmark").assertIsDisplayed()
        val narrow =
            compose
                .onNodeWithTag(LIBRARY_SEARCH_TAG)
                .fetchSemanticsNode()
                .size.width

        compose.onNodeWithTag(LIBRARY_SEARCH_TAG).performTextInput("page")
        compose.onNodeWithContentDescription("Add bookmark").assertDoesNotExist()
        assertTrue(
            compose
                .onNodeWithTag(LIBRARY_SEARCH_TAG)
                .fetchSemanticsNode()
                .size.width > narrow,
        )

        compose.onNodeWithContentDescription("Clear search").performClick()
        compose.onNodeWithContentDescription("Add bookmark").assertIsDisplayed()
        assertEquals(
            narrow,
            compose
                .onNodeWithTag(LIBRARY_SEARCH_TAG)
                .fetchSemanticsNode()
                .size.width,
        )
    }

    // Rows

    private fun closesUp(reducedMotion: Boolean): List<Float> {
        showHistory(reducedMotion)
        val place = top("Entry 1")
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Remove Entry 1 from history").performClick()
        val way = follow { top("Entry 2") }
        assertEquals("in the place of the one that went", place, way.last(), 1f)
        return way
    }

    @Test
    fun theRowsUnderADeletedOneCloseUp() {
        val way = closesUp(reducedMotion = false)
        assertTrue("by way of the places between: $way", way.toSet().size > 4)
        assertEquals("never past it", way.sortedDescending(), way)
    }

    @Test
    fun withReducedMotionTheyAreThereAtOnce() {
        assertTrue(closesUp(reducedMotion = true).toSet().size <= 2)
    }

    /** Robolectric's window is never in touch mode by itself. */
    private fun showHistoryIn(mode: InputMode) {
        val input =
            object : InputModeManager {
                override val inputMode = mode

                override fun requestInputMode(inputMode: InputMode) = inputMode == mode
            }
        compose.setContent {
            CompositionLocalProvider(LocalInputModeManager provides input) {
                FetchTheme {
                    HistorySheet(
                        history = history,
                        cleaner =
                            BrowsingDataCleaner(history, FakeSiteOverrideRepository(), FakeDownloadRepository()) {},
                        onOpen = {},
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun remove(name: String) {
        compose
            .onNodeWithContentDescription("Remove $name from history")
            .performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    @Test
    fun keyboardFocusGoesToTheNextRowAndFromTheLastToTheOneBefore() {
        showHistoryIn(InputMode.Keyboard)
        remove("Entry 1")
        compose.onNode(hasText("Entry 2")).assertIsFocused()

        remove("Entry 4")
        compose.onNode(hasText("Entry 3")).assertIsFocused()
    }

    @Test
    fun touchLeavesFocusAlone() {
        showHistoryIn(InputMode.Touch)
        remove("Entry 1")
        assertTrue(
            compose.onAllNodes(isFocused() and hasText("Entry", substring = true)).fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun aRowGivenFocusIsBroughtClearOfTheDock() {
        history.state.value =
            List(40) { HistoryEntry(it + 1L, "https://site$it.example/", "Entry $it", 1_000_000L - it, 1) }
        showHistoryIn(InputMode.Keyboard)
        val dock =
            compose
                .onNodeWithTag(LIBRARY_DOCK_TAG)
                .fetchSemanticsNode()
                .boundsInRoot.top
        val behind =
            (0 until 40).first { index ->
                val row = compose.onAllNodes(hasText("Entry $index")).fetchSemanticsNodes().firstOrNull()
                row != null && row.boundsInRoot.bottom > dock
            }

        compose.onNodeWithText("Entry $behind").requestFocus()
        compose.waitForIdle()

        val row =
            compose
                .onNodeWithText("Entry $behind")
                .assertIsFocused()
                .fetchSemanticsNode()
                .boundsInRoot
        assertTrue("row ends at ${row.bottom}, the dock starts at $dock", row.bottom <= dock)
    }

    // Room

    @Test
    @Config(qualifiers = "w800dp-h900dp")
    fun twoFoldersShareARowWhereThereIsRoomAndTheLastFillsIts() {
        showBookmarks()

        fun bounds(name: String) = folder(name).fetchSemanticsNode().boundsInRoot
        val docs = listOf("Home", "Trips", "Work").map(::bounds).sortedWith(compareBy({ it.top }, { it.left }))
        assertEquals(docs[0].top, docs[1].top, 0.5f)
        assertTrue(docs[1].left >= docs[0].right)
        assertTrue(docs[2].top >= docs[0].bottom)
        assertEquals(docs[0].left, docs[2].left, 0.5f)
        assertEquals("the odd one ends where the row above does", docs[1].right, docs[2].right, 0.5f)
    }

    @Test
    fun aGroupIsRoundOnlyAtItsOwnCorners() {
        fun corners(
            index: Int,
            count: Int,
            columns: Int = 1,
        ) = TileCorners.of(index, count, columns).run { listOf(topStart, topEnd, bottomEnd, bottomStart) }

        assertEquals(listOf(true, true, true, true), corners(0, 1))
        assertEquals(listOf(true, true, false, false), corners(0, 3))
        assertEquals(listOf(false, false, false, false), corners(1, 3))
        assertEquals(listOf(false, false, true, true), corners(2, 3))
        assertEquals(listOf(true, false, false, false), corners(0, 4, columns = 2))
        assertEquals(listOf(false, true, false, false), corners(1, 4, columns = 2))
        assertEquals(listOf(false, false, false, true), corners(2, 4, columns = 2))
        assertEquals(listOf(false, false, true, false), corners(3, 4, columns = 2))
        // The last of an odd number spans its row.
        assertEquals(listOf(false, false, true, true), corners(2, 3, columns = 2))
        assertEquals(listOf(true, true, true, true), corners(0, 1, columns = 2))
    }

    // Downloads

    private var items by mutableStateOf(listOf(download(bytes = 1_000_000)))

    private fun download(
        bytes: Long,
        status: DownloadStatus = DownloadStatus.Running,
    ) = DownloadItem(1, "slides.pdf", "application/pdf", status, 4_000_000, bytes)

    private fun showDownloads(reducedMotion: Boolean = false) =
        compose.setContent {
            FetchTheme(reducedMotion = reducedMotion) {
                DownloadsSheetContent(items = items, actions = DownloadActions())
            }
        }

    private val progress = hasText("slides.pdf")

    @Test
    fun aDownloadsProgressIsReadWithItsRow() {
        showDownloads()
        compose.onNode(progress).assertRangeInfoEquals(ProgressBarRangeInfo(0.25f, 0f..1f))

        items = listOf(download(bytes = 3_000_000))
        compose.onNodeWithText("3.0 MB of 4.0 MB · Downloading").assertIsDisplayed()
        compose.onNode(progress).assertRangeInfoEquals(ProgressBarRangeInfo(0.75f, 0f..1f))
    }

    private fun finishes(reducedMotion: Boolean) {
        showDownloads(reducedMotion)
        compose.waitForIdle()
        val tall =
            compose
                .onNode(progress)
                .fetchSemanticsNode()
                .size.height
        compose.mainClock.autoAdvance = false

        items = listOf(download(bytes = -1, status = DownloadStatus.Completed))
        frames(50)
        assertTrue(exists("4.0 MB · Done"))
        assertFalse("a check stands in for the type", exists("PDF"))
        assertTrue(
            "the bar's room is given back",
            compose
                .onNode(progress)
                .fetchSemanticsNode()
                .size.height < tall,
        )
        compose.onNode(hasContentDescription("More options for slides.pdf")).assertExists()

        frames(100)
        assertTrue("and then the type is back", exists("PDF"))
    }

    @Test
    fun aDownloadFinishingInSightIsCheckedOffForAMoment() = finishes(reducedMotion = false)

    @Test
    fun withReducedMotionADownloadFinishesTheSameWay() = finishes(reducedMotion = true)

    @Test
    fun aDownloadThatWasFinishedAlreadyIsNot() {
        items = listOf(download(bytes = -1, status = DownloadStatus.Completed))
        showDownloads()
        assertTrue(exists("PDF"))
    }

    private companion object {
        const val WORK = 10L
        const val DOCS = 11L
        const val HOME = 12L
        const val TRIPS = 13L
    }
}
