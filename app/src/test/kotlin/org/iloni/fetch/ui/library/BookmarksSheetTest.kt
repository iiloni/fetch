package org.iloni.fetch.ui.library

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.core.data.bookmarks.Bookmark
import org.iloni.fetch.core.data.bookmarks.BookmarkFolder
import org.iloni.fetch.core.data.bookmarks.BookmarkTree
import org.iloni.fetch.core.design.FetchTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
class BookmarksSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private val bookmarks =
        FakeBookmarkRepository(
            listOf(
                Bookmark(1, "Mozilla", "https://www.mozilla.org/", null, 0, 0),
                Bookmark(2, "Kotlin docs", "https://kotlinlang.org/docs/", DOCS, 0, 0),
                Bookmark(3, "Weather", "https://weather.example/", HOME, 0, 0),
            ),
            listOf(
                BookmarkFolder(WORK, "Work", null, 0, 0),
                BookmarkFolder(DOCS, "Docs", WORK, 0, 0),
                BookmarkFolder(HOME, "Home", null, 0, 0),
            ),
        )
    private val shortcuts = FakeShortcutRepository()
    private val opened = mutableListOf<String>()

    private fun showSheet() {
        compose.setContent {
            FetchTheme {
                BookmarksSheet(bookmarks = bookmarks, shortcuts = shortcuts, onOpen = { opened += it })
            }
        }
    }

    private fun folder(name: String) = bookmarks.folders.value.single { it.name == name }

    private fun row(name: String) = compose.onNode(hasText(name) and hasTestTag(BOOKMARK_FOLDER_ROW_TAG))

    private fun menu(tag: String) {
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithTag(tag).performClick()
    }

    /** Picks [name] in the folder picker, which is open or opens from the dialog's folder field. */
    private fun pick(name: String) {
        compose.onNodeWithTag(BOOKMARK_FOLDER_FIELD_TAG).performClick()
        choice(name).performClick()
        compose.waitForIdle()
    }

    private fun choice(name: String) =
        compose.onNode(hasText(name) and hasAnyAncestor(hasTestTag(FOLDER_PICKER_LIST_TAG)))

    @Test
    fun showsOneFolderAtATimeAndTheWayBack() {
        showSheet()

        compose.onNodeWithText("Mozilla").assertIsDisplayed()
        row("Work").assert(hasText("1 folder and 1 bookmark"))
        row("Home").assert(hasText("1 bookmark"))
        row("Docs").assertDoesNotExist()
        compose.onNodeWithText("Kotlin docs").assertDoesNotExist()
        compose.onNodeWithTag(BOOKMARK_PATH_TAG).assertDoesNotExist()

        row("Work").performClick()
        compose.onNodeWithText("Mozilla").assertDoesNotExist()
        row("Docs").performClick()
        compose.onNodeWithText("kotlinlang.org/docs").assertIsDisplayed()

        // Up one, by the header, then all the way, by the path.
        compose.onNodeWithContentDescription("Back").performClick()
        row("Docs").assertIsDisplayed()
        row("Docs").performClick()
        compose.onNode(hasText("Bookmarks") and hasAnyAncestor(hasTestTag(BOOKMARK_PATH_TAG))).performClick()
        compose.onNodeWithText("Mozilla").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").assertDoesNotExist()
    }

    @Test
    fun tappingABookmarkOpensIt() {
        showSheet()

        row("Home").performClick()
        compose.onNodeWithText("Weather").performClick()

        assertEquals(listOf("https://weather.example/"), opened)
    }

    @Test
    fun addsABookmarkToTheOpenFolderPinnedToTheNewTabPage() {
        showSheet()

        row("Work").performClick()
        compose.onNodeWithContentDescription("Add bookmark").performClick()
        compose.onNodeWithText("Save").assertIsNotEnabled()
        compose.onNodeWithTag(BOOKMARK_TITLE_FIELD_TAG).performTextInput("Gecko")
        compose.onNodeWithTag(BOOKMARK_URL_FIELD_TAG).performTextInput("mozilla.github.io/geckoview/")
        compose.onNodeWithTag(BOOKMARK_FOLDER_FIELD_TAG).assert(hasText("Work"))
        compose.onNodeWithText("Pin to new tab page").performClick()
        compose.onNodeWithText("Save").performClick()
        compose.waitForIdle()

        val added = bookmarks.state.value.single { it.title == "Gecko" }
        assertEquals("https://mozilla.github.io/geckoview/", added.url)
        assertEquals(WORK, added.folderId)
        assertEquals(listOf("https://mozilla.github.io/geckoview/"), shortcuts.state.value.map { it.url })
        compose.onNodeWithText("Gecko").assertIsDisplayed()
    }

    @Test
    fun editsABookmarkAndMovesItToAnotherFolder() {
        showSheet()

        compose.onNodeWithContentDescription("Edit Mozilla").performClick()
        compose.onNodeWithTag(BOOKMARK_TITLE_FIELD_TAG).performTextReplacement("Mozilla Foundation")
        pick("Docs")
        compose.onNodeWithTag(BOOKMARK_FOLDER_FIELD_TAG).assert(hasText("Work › Docs"))
        compose.onNodeWithText("Save").performClick()
        compose.waitForIdle()

        val edited = bookmarks.state.value.single { it.id == 1L }
        assertEquals("Mozilla Foundation", edited.title)
        assertEquals(DOCS, edited.folderId)
        compose.onNodeWithText("Mozilla Foundation").assertDoesNotExist()
        row("Work").assert(hasText("1 folder and 2 bookmarks"))
    }

    @Test
    fun aBookmarkMovesIntoAFolderMadeOnTheWay() {
        showSheet()

        compose.onNodeWithContentDescription("Edit Mozilla").performClick()
        pick("Home")
        compose.onNodeWithTag(BOOKMARK_FOLDER_FIELD_TAG).performClick()
        choice("New folder").performClick()
        compose.onNodeWithText("New folder in Home").assertIsDisplayed()
        compose.onNodeWithTag(FOLDER_NAME_TAG).performTextInput("Browsers")
        compose.onNodeWithTag(FOLDER_SAVE_TAG).performClick()
        compose.waitForIdle()

        compose.onNodeWithTag(BOOKMARK_FOLDER_FIELD_TAG).assert(hasText("Home › Browsers"))
        compose.onNodeWithText("Save").performClick()
        compose.waitForIdle()
        assertEquals(HOME, folder("Browsers").parentId)
        assertEquals(
            folder("Browsers").id,
            bookmarks.state.value
                .single { it.id == 1L }
                .folderId,
        )
    }

    @Test
    fun deletesABookmarkFromItsDialog() {
        showSheet()

        row("Home").performClick()
        compose.onNodeWithContentDescription("Edit Weather").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.waitForIdle()

        assertTrue(bookmarks.state.value.none { it.title == "Weather" })
        compose.onNodeWithText("Weather").assertDoesNotExist()
        compose.onNodeWithText("This folder is empty").assertIsDisplayed()
    }

    @Test
    fun aNewFolderGoesInTheOpenOne() {
        showSheet()

        row("Work").performClick()
        menu(BOOKMARKS_NEW_FOLDER_TAG)
        compose.onNodeWithTag(FOLDER_SAVE_TAG).assertIsNotEnabled()
        compose.onNodeWithTag(FOLDER_NAME_TAG).performTextInput("  Later ")
        compose.onNodeWithTag(FOLDER_SAVE_TAG).performClick()
        compose.waitForIdle()

        assertEquals(WORK, folder("Later").parentId)
        row("Later").assert(hasText("Empty"))
    }

    @Test
    fun aFolderIsRenamedAndMovedButNeverIntoItself() {
        showSheet()

        compose.onNodeWithContentDescription("Edit folder Work").performClick()
        compose.onNodeWithTag(FOLDER_NAME_TAG).performTextReplacement("Old work")
        compose.onNodeWithTag(BOOKMARK_FOLDER_FIELD_TAG).performClick()
        choice("Home").assertIsDisplayed()
        choice("Work").assertDoesNotExist()
        choice("Docs").assertDoesNotExist()
        choice("Home").performClick()
        compose.onNodeWithTag(FOLDER_SAVE_TAG).performClick()
        compose.waitForIdle()

        val moved = bookmarks.folders.value.single { it.id == WORK }
        assertEquals("Old work", moved.name)
        assertEquals(HOME, moved.parentId)
        row("Old work").assertDoesNotExist()
        row("Home").assert(hasText("2 folders and 2 bookmarks"))
    }

    @Test
    fun deletingAFolderSaysWhatGoesWithItAndGoesUp() {
        showSheet()

        row("Work").performClick()
        menu(BOOKMARKS_EDIT_FOLDER_TAG)
        compose.onNodeWithTag(FOLDER_DELETE_TAG).performClick()
        compose.onNodeWithText("Delete Work?").assertIsDisplayed()
        compose.onNodeWithText("1 folder and 1 bookmark", substring = true).assertIsDisplayed()
        assertEquals("nothing goes before it is confirmed", 3, bookmarks.folders.value.size)
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(3, bookmarks.folders.value.size)

        menu(BOOKMARKS_EDIT_FOLDER_TAG)
        compose.onNodeWithTag(FOLDER_DELETE_TAG).performClick()
        compose.onNodeWithTag(FOLDER_DELETE_CONFIRM_TAG).performClick()
        compose.waitForIdle()

        assertEquals(listOf("Home"), bookmarks.folders.value.map { it.name })
        assertEquals(listOf("Mozilla", "Weather"), bookmarks.state.value.map { it.title })
        compose.onNodeWithText("Mozilla").assertIsDisplayed()
    }

    @Test
    fun anEmptyFolderGoesWithoutAsking() {
        bookmarks.folders.value += BookmarkFolder(40, "Bare", null, 0, 0)
        showSheet()

        compose.onNodeWithContentDescription("Edit folder Bare").performClick()
        compose.onNodeWithTag(FOLDER_DELETE_TAG).performClick()
        compose.waitForIdle()

        compose.onNodeWithTag(FOLDER_DELETE_DIALOG_TAG).assertDoesNotExist()
        assertTrue(bookmarks.folders.value.none { it.name == "Bare" })
    }

    @Test
    fun aFolderWithoutANameIsShownAndCanBeNamed() {
        bookmarks.folders.value += BookmarkFolder(40, "  ", null, 0, 0)
        showSheet()

        row("Unnamed folder").assertIsDisplayed()
        compose.onNodeWithContentDescription("Edit folder Unnamed folder").performClick()
        compose.onNodeWithTag(FOLDER_SAVE_TAG).assertIsNotEnabled()
        compose.onNodeWithTag(FOLDER_NAME_TAG).performTextReplacement("Named")
        compose.onNodeWithTag(FOLDER_SAVE_TAG).performClick()
        compose.waitForIdle()
        row("Named").assertIsDisplayed()
    }

    @Test
    fun aFolderDeletedElsewhereClosesToTheTopLevel() {
        showSheet()

        row("Home").performClick()
        bookmarks.state.value = bookmarks.state.value.filterNot { it.folderId == HOME }
        bookmarks.folders.value = bookmarks.folders.value.filterNot { it.id == HOME }
        compose.waitForIdle()

        compose.onNodeWithText("Mozilla").assertIsDisplayed()
    }

    @Test
    fun searchReachesEveryFolderAndSaysWhere() {
        showSheet()

        row("Home").performClick()
        compose.onNodeWithTag(LIBRARY_SEARCH_TAG).performTextInput("DOCS")
        compose.onNodeWithText("Work › Docs · kotlinlang.org/docs").assertIsDisplayed()
        row("Docs").assert(hasText("Work · 1 bookmark"))
        compose.onNodeWithText("Weather").assertDoesNotExist()

        compose.onNodeWithTag(LIBRARY_SEARCH_TAG).performTextReplacement("nothing like this")
        compose.onNodeWithText("No bookmarks match").assertIsDisplayed()

        compose.onNodeWithContentDescription("Clear search").performClick()
        compose.onNodeWithText("Weather").assertIsDisplayed()

        // A folder found opens, and the search is over.
        compose.onNodeWithTag(LIBRARY_SEARCH_TAG).performTextInput("docs")
        row("Docs").performClick()
        compose.onNodeWithTag(BOOKMARK_PATH_TAG).assertIsDisplayed()
        compose.onNodeWithText("kotlinlang.org/docs").assertIsDisplayed()
    }

    @Test
    fun backLeavesTheResultsBeforeTheFolder() {
        showSheet()
        row("Work").performClick()
        row("Docs").performClick()
        compose.onNodeWithTag(LIBRARY_SEARCH_TAG).performTextInput("weather")
        compose.onNodeWithText("Weather").assertIsDisplayed()

        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Weather").assertDoesNotExist()
        compose.onNodeWithText("kotlinlang.org/docs").assertIsDisplayed()

        compose.onNodeWithContentDescription("Back").performClick()
        row("Docs").assertIsDisplayed()
    }

    @Test
    fun aSearchStartsAtTheTopOfWhatItFinds() {
        bookmarks.state.value =
            (10..99).map { Bookmark(it.toLong(), "Page $it", "https://$it.example/", null, 0, 0) }
        showSheet()
        val search = compose.onNodeWithTag(LIBRARY_SEARCH_TAG)

        search.performTextInput("page")
        compose.onNodeWithTag(BOOKMARK_LIST_TAG).performScrollToIndex(80)
        compose.onNodeWithText("Page 10").assertDoesNotExist()
        search.performTextReplacement("example")
        compose.onNodeWithText("Page 10").assertIsDisplayed()

        compose.onNodeWithTag(BOOKMARK_LIST_TAG).performScrollToIndex(80)
        compose.onNodeWithContentDescription("Clear search").performClick()
        search.performTextInput("page")
        compose.onNodeWithText("Page 10").assertIsDisplayed()
    }

    // Only native graphics measure text as a device does.
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun aFolderWithAnEndlessNameCanStillBeDeleted() {
        val name = "Endless ".repeat(500).trim()
        bookmarks.folders.value += BookmarkFolder(900, name, null, 0, 0)
        bookmarks.folders.value += BookmarkFolder(901, "Inside", 900, 0, 0)
        showSheet()
        row(name).performClick()

        menu(BOOKMARKS_EDIT_FOLDER_TAG)
        compose.onNodeWithTag(FOLDER_DELETE_TAG).performClick()
        compose.onNodeWithTag(FOLDER_DELETE_CONFIRM_TAG).assertIsDisplayed().performClick()

        assertTrue(bookmarks.folders.value.none { it.id >= 900 })
    }

    @Test
    fun pinsAndUnpinsFromTheList() {
        showSheet()

        compose.onNodeWithContentDescription("Pin Mozilla to new tab page").performClick()
        compose.waitForIdle()
        assertEquals(listOf("https://www.mozilla.org/"), shortcuts.state.value.map { it.url })

        compose.onNodeWithContentDescription("Unpin Mozilla from new tab page").performClick()
        compose.waitForIdle()
        assertTrue(shortcuts.state.value.isEmpty())
    }

    @Test
    fun aPinMovesWithAnEditedAddress() {
        showSheet()
        compose.onNodeWithContentDescription("Pin Mozilla to new tab page").performClick()
        compose.waitForIdle()

        compose.onNodeWithContentDescription("Edit Mozilla").performClick()
        compose.onNodeWithTag(BOOKMARK_URL_FIELD_TAG).performTextReplacement("https://foundation.mozilla.org/")
        compose.onNodeWithText("Save").performClick()
        compose.waitForIdle()

        assertEquals(listOf("https://foundation.mozilla.org/"), shortcuts.state.value.map { it.url })
    }

    @Test
    fun theEditorClosesWhenItsBookmarkIsDeletedElsewhere() {
        showSheet()

        compose.onNodeWithContentDescription("Edit Mozilla").performClick()
        compose.onNodeWithText("Edit bookmark").assertIsDisplayed()
        bookmarks.state.value = bookmarks.state.value.filterNot { it.id == 1L }
        compose.waitForIdle()

        compose.onNodeWithText("Edit bookmark").assertDoesNotExist()
        compose.onNodeWithText("Add bookmark").assertDoesNotExist()
    }

    @Test
    fun nothingShowsUntilBookmarksAndPinsLoad() {
        compose.setContent {
            FetchTheme {
                BookmarksSheetContent(
                    tree =
                        BookmarkTree(
                            emptyList(),
                            listOf(Bookmark(1, "Mozilla", "https://www.mozilla.org/", null, 0, 0)),
                        ),
                    pinnedUrls = null,
                    actions = BookmarkActions(),
                )
            }
        }

        compose.onNodeWithText("Bookmarks").assertIsDisplayed()
        compose.onNodeWithText("Mozilla").assertDoesNotExist()
        compose.onNodeWithText("No bookmarks yet").assertDoesNotExist()
    }

    @Test
    fun anEmptyLibrarySaysSo() {
        bookmarks.state.value = emptyList()
        bookmarks.folders.value = emptyList()
        showSheet()

        compose.onNodeWithText("No bookmarks yet").assertIsDisplayed()
    }

    @Test
    fun controlsAreFullTouchTargets() {
        showSheet()

        compose.onNodeWithContentDescription("Add bookmark").assertHeightIsAtLeast(48.dp)
        compose.onNodeWithContentDescription("Edit Mozilla").assertHeightIsAtLeast(48.dp)
        compose.onNodeWithContentDescription("Pin Mozilla to new tab page").assertHeightIsAtLeast(48.dp)
        compose.onNodeWithContentDescription("Edit folder Work").assertHeightIsAtLeast(48.dp)
        compose.onNodeWithContentDescription("More options").assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag(LIBRARY_SEARCH_TAG).assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun typedAddressesGetAScheme() {
        assertEquals("https://example.com", normalizeUrlInput(" example.com "))
        assertEquals("http://localhost:8080/", normalizeUrlInput("http://localhost:8080/"))
        assertEquals("about:config", normalizeUrlInput("about:config"))
        assertEquals("mailto:someone@example.com", normalizeUrlInput("mailto:someone@example.com"))
        assertEquals("https://localhost:8080/", normalizeUrlInput("localhost:8080/"))
        assertEquals(
            "https://example.com/login?next=https://example.com/home",
            normalizeUrlInput("example.com/login?next=https://example.com/home"),
        )
        assertEquals("example.com/docs", displayUrl("https://www.example.com/docs/"))
    }

    private companion object {
        const val WORK = 10L
        const val DOCS = 11L
        const val HOME = 12L
    }
}
