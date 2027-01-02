package org.iloni.fetch.ui.library

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.core.data.bookmarks.Bookmark
import org.iloni.fetch.core.data.bookmarks.BookmarkFolder
import org.iloni.fetch.core.design.FetchTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h891dp")
class BookmarkSelectionTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val bookmarks =
        FakeBookmarkRepository(
            listOf(
                Bookmark(1, "Mozilla", "https://www.mozilla.org/", null, 0, 0),
                Bookmark(2, "Kotlin docs", "https://kotlinlang.org/docs/", DOCS, 0, 0),
                Bookmark(3, "News", "https://news.example/", null, 0, 0),
            ),
            listOf(
                BookmarkFolder(WORK, "Work", null, 0, 0),
                BookmarkFolder(DOCS, "Docs", WORK, 0, 0),
                BookmarkFolder(HOME, "Home", null, 0, 0),
            ),
        )
    private val opened = mutableListOf<String>()
    private val openedInTabs = mutableListOf<List<String>>()

    private fun showSheet() {
        compose.setContent {
            FetchTheme {
                BookmarksSheet(
                    bookmarks = bookmarks,
                    shortcuts = FakeShortcutRepository(),
                    onOpen = { opened += it },
                    onOpenTabs = { openedInTabs += it },
                )
            }
        }
    }

    private fun row(name: String) =
        compose.onNode(hasText(name) and (hasTestTag(BOOKMARK_ROW_TAG) or hasTestTag(BOOKMARK_FOLDER_ROW_TAG)))

    private fun hold(name: String) {
        row(name).performTouchInput { longClick() }
        compose.waitForIdle()
    }

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
    }

    private fun titles() = bookmarks.state.value.map { it.title }

    private fun back() {
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    @Test
    fun holdingARowStartsSelectingAndTapsChooseMore() {
        showSheet()

        hold("Mozilla")
        compose.onNodeWithText("1 selected").assertIsDisplayed()
        row("Mozilla").assertIsOn()
        row("News").assertIsOff()
        compose.onNodeWithTag(LIBRARY_DOCK_TAG).assertDoesNotExist()
        compose.onNodeWithContentDescription("Edit Mozilla").assertDoesNotExist()

        // A folder is chosen too, rather than opened.
        row("Work").performClick()
        row("News").performClick()
        compose.onNodeWithText("3 selected").assertIsDisplayed()
        row("News").performClick()
        compose.onNodeWithText("2 selected").assertIsDisplayed()
        assertTrue(opened.isEmpty())

        // Back ends that before anything else.
        back()
        compose.onNodeWithText("Bookmarks").assertIsDisplayed()
        compose.onNodeWithTag(LIBRARY_DOCK_TAG).assertIsDisplayed()
        assertNull(row("Mozilla").fetchSemanticsNode().config.getOrNull(SemanticsProperties.ToggleableState))
    }

    @Test
    fun theButtonStartsWithNoneAndSelectAllTakesEveryRow() {
        showSheet()

        tap(BOOKMARK_SELECT_TAG)
        compose.onNodeWithText("0 selected").assertIsDisplayed()
        for (tag in listOf(BOOKMARK_BULK_MOVE_TAG, BOOKMARK_BULK_OPEN_TAG, BOOKMARK_BULK_DELETE_TAG)) {
            compose.onNodeWithTag(tag).assertIsNotEnabled()
        }

        tap(BOOKMARK_SELECT_ALL_TAG)
        compose.onNodeWithText("4 selected").assertIsDisplayed()
        tap(BOOKMARK_SELECT_ALL_TAG)
        compose.onNodeWithText("0 selected").assertIsDisplayed()

        // Nothing in there to open.
        row("Home").performClick()
        compose.onNodeWithTag(BOOKMARK_BULK_OPEN_TAG).assertIsNotEnabled()
        compose.onNodeWithTag(BOOKMARK_BULK_MOVE_TAG).assertIsEnabled()
        tap(BOOKMARK_SELECT_END_TAG)
        compose.onNodeWithTag(LIBRARY_DOCK_TAG).assertIsDisplayed()
    }

    @Test
    fun whatIsChosenMovesTogetherAndNoFolderIsOfferedItself() {
        showSheet()
        hold("Mozilla")
        row("Work").performClick()

        tap(BOOKMARK_BULK_MOVE_TAG)
        choice("Work").assertDoesNotExist()
        choice("Docs").assertDoesNotExist()
        choice("Home").performClick()
        compose.waitForIdle()

        assertEquals(
            HOME,
            bookmarks.state.value
                .single { it.id == 1L }
                .folderId,
        )
        assertEquals(
            HOME,
            bookmarks.folders.value
                .single { it.id == WORK }
                .parentId,
        )
        row("Mozilla").assertDoesNotExist()
        compose.onNodeWithTag(LIBRARY_DOCK_TAG).assertIsDisplayed()
    }

    @Test
    fun severalMoveIntoAFolderMadeOnTheWay() {
        showSheet()
        hold("Mozilla")
        row("News").performClick()

        tap(BOOKMARK_BULK_MOVE_TAG)
        choice("New folder").performClick()
        compose.onNodeWithTag(FOLDER_NAME_TAG).performTextInput("Later")
        tap(FOLDER_SAVE_TAG)

        val later =
            bookmarks.folders.value
                .single { it.name == "Later" }
                .id
        assertEquals(
            setOf(1L, 3L),
            bookmarks.state.value
                .filter { it.folderId == later }
                .mapTo(mutableSetOf()) { it.id },
        )
    }

    @Test
    fun deletingSeveralAsksAndSaysWhatGoesWithThem() {
        showSheet()
        hold("Mozilla")
        row("Work").performClick()

        tap(BOOKMARK_BULK_DELETE_TAG)
        compose.onNodeWithText("Delete 2 folders and 2 bookmarks?").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(3, titles().size)
        compose.onNodeWithText("2 selected").assertIsDisplayed()

        tap(BOOKMARK_BULK_DELETE_TAG)
        tap(BOOKMARKS_DELETE_CONFIRM_TAG)
        assertEquals(listOf("News"), titles())
        assertEquals(listOf("Home"), bookmarks.folders.value.map { it.name })
        compose.onNodeWithTag(LIBRARY_DOCK_TAG).assertIsDisplayed()
    }

    @Test
    fun aFolderWithThingsInItAsksAndOneBookmarkDoesNot() {
        showSheet()
        hold("Work")
        tap(BOOKMARK_BULK_DELETE_TAG)
        compose.onNodeWithTag(FOLDER_DELETE_DIALOG_TAG).assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        tap(BOOKMARK_SELECT_END_TAG)

        hold("News")
        tap(BOOKMARK_BULK_DELETE_TAG)
        assertEquals(listOf("Mozilla", "Kotlin docs"), titles())
    }

    @Test
    fun aFolderOpensAllThatIsInIt() {
        showSheet()
        hold("News")
        row("Work").performClick()

        tap(BOOKMARK_BULK_OPEN_TAG)

        // As the sheet lists them, the folder first.
        assertEquals(listOf(listOf("https://kotlinlang.org/docs/", "https://news.example/")), openedInTabs)
        assertTrue(opened.isEmpty())
    }

    @Test
    fun manyTabsAreAskedAbout() {
        bookmarks.state.value += (10L..30L).map { Bookmark(it, "Page $it", "https://$it.example/", HOME, 0, 0) }
        showSheet()
        hold("Home")

        tap(BOOKMARK_BULK_OPEN_TAG)
        compose.onNodeWithText("Open 21 tabs?").assertIsDisplayed()
        assertTrue(openedInTabs.isEmpty())
        tap(BOOKMARKS_OPEN_CONFIRM_TAG)
        assertEquals(21, openedInTabs.single().size)
    }

    @Test
    fun addressesAreSharedAsText() {
        showSheet()
        hold("News")
        row("Mozilla").performClick()

        tap(BOOKMARK_BULK_SHARE_TAG)

        val chooser = shadowOf(compose.activity).nextStartedActivity
        val send = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals("https://www.mozilla.org/\nhttps://news.example/", send.getStringExtra(Intent.EXTRA_TEXT))
        assertNull(send.getStringExtra(Intent.EXTRA_SUBJECT))
    }

    @Test
    fun noMoreIsSharedThanAndroidTakes() {
        val urls = (1..10).map { "https://$it.example/".padEnd(30_000, 'a') }
        assertEquals(urls.take(3), sharedUrls(urls))
        assertEquals(urls.take(1), sharedUrls(listOf(urls[0], urls[0])))
        // One that is too long by itself does not keep the others back.
        val tooLong = "data:".padEnd(MAX_SHARED_TEXT, 'a')
        assertEquals(urls.take(3), sharedUrls(listOf(tooLong) + urls))
        assertTrue(sharedUrls(listOf(tooLong)).isEmpty())
    }

    @Test
    fun resultsFromSeveralFoldersCanBeSelected() {
        showSheet()
        compose.onNodeWithTag(LIBRARY_SEARCH_TAG).performTextInput("o")
        hold("Kotlin docs")
        row("Mozilla").performClick()
        compose.onNodeWithText("2 selected").assertIsDisplayed()

        tap(BOOKMARK_BULK_MOVE_TAG)
        choice("Home").performClick()
        compose.waitForIdle()

        assertEquals(
            listOf(1L, 2L),
            bookmarks.state.value
                .filter { it.folderId == HOME }
                .map { it.id },
        )
        // Still the results, with the dock back.
        row("Kotlin docs").assertIsDisplayed()
        compose.onNodeWithTag(LIBRARY_SEARCH_TAG).assertIsDisplayed()
    }

    @Test
    fun leavingAFolderByItsPathEndsTheSelection() {
        showSheet()
        row("Work").performClick()
        hold("Docs")
        compose.onNodeWithText("1 selected").assertIsDisplayed()

        compose
            .onNode(hasText("Bookmarks") and hasAnyAncestor(hasTestTag(BOOKMARK_PATH_TAG)))
            .performClick()
        compose.waitForIdle()

        compose.onNodeWithTag(BOOKMARK_BULK_BAR_TAG).assertDoesNotExist()
        row("Mozilla").assertIsDisplayed()
    }

    private fun choice(name: String) =
        compose.onNode(hasText(name) and hasAnyAncestor(hasTestTag(FOLDER_PICKER_LIST_TAG)))

    private companion object {
        const val WORK = 10L
        const val DOCS = 11L
        const val HOME = 12L
    }
}
