package org.iloni.fetch.ui.library

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.core.data.bookmarks.Bookmark
import org.iloni.fetch.core.design.FetchTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BookmarksSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private val bookmarks =
        FakeBookmarkRepository(
            listOf(
                Bookmark(1, "Mozilla", "https://www.mozilla.org/", null, 0, 0),
                Bookmark(2, "Kotlin docs", "https://kotlinlang.org/docs/", "Work", 0, 0),
                Bookmark(3, "Weather", "https://weather.example/", "Home", 0, 0),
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

    @Test
    fun listsBookmarksInFolderSections() {
        showSheet()

        compose.onNodeWithText("Unfiled").assertIsDisplayed()
        compose.onNodeWithText("Mozilla").assertIsDisplayed()
        compose.onNodeWithTag(BOOKMARK_LIST_TAG).performScrollToNode(hasText("kotlinlang.org/docs"))
        compose.onNodeWithText("kotlinlang.org/docs").assertIsDisplayed()
        // "Work" and "Home" appear as a filter chip and as a section header.
        compose.onAllNodesWithText("Work").assertCountEquals(2)
    }

    @Test
    fun tappingABookmarkOpensIt() {
        showSheet()

        compose.onNodeWithTag(BOOKMARK_LIST_TAG).performScrollToNode(hasText("Weather"))
        compose.onNodeWithText("Weather").performClick()

        assertEquals(listOf("https://weather.example/"), opened)
    }

    @Test
    fun addsABookmarkPinnedToTheNewTabPage() {
        showSheet()

        compose.onNodeWithContentDescription("Add bookmark").performClick()
        compose.onNodeWithText("Save").assertIsNotEnabled()
        compose.onNodeWithTag(BOOKMARK_TITLE_FIELD_TAG).performTextInput("Gecko")
        compose.onNodeWithTag(BOOKMARK_URL_FIELD_TAG).performTextInput("mozilla.github.io/geckoview/")
        compose.onNodeWithTag(BOOKMARK_FOLDER_FIELD_TAG).performTextInput("Work")
        compose.onNodeWithText("Pin to New Tab Page").performClick()
        compose.onNodeWithText("Save").performClick()
        compose.waitForIdle()

        val added = bookmarks.state.value.single { it.title == "Gecko" }
        assertEquals("https://mozilla.github.io/geckoview/", added.url)
        assertEquals("Work", added.folderName)
        assertEquals(listOf("https://mozilla.github.io/geckoview/"), shortcuts.state.value.map { it.url })
        compose.onNodeWithTag(BOOKMARK_LIST_TAG).performScrollToNode(hasText("Gecko"))
        compose.onNodeWithText("Gecko").assertIsDisplayed()
    }

    @Test
    fun editsABookmark() {
        showSheet()

        compose.onNodeWithContentDescription("Edit Mozilla").performClick()
        compose.onNodeWithTag(BOOKMARK_TITLE_FIELD_TAG).performTextReplacement("Mozilla Foundation")
        compose.onNodeWithTag(BOOKMARK_FOLDER_FIELD_TAG).performTextReplacement("Home")
        compose.onNodeWithText("Save").performClick()
        compose.waitForIdle()

        val edited = bookmarks.state.value.single { it.id == 1L }
        assertEquals("Mozilla Foundation", edited.title)
        assertEquals("Home", edited.folderName)
        compose.onNodeWithText("Mozilla Foundation").assertIsDisplayed()
    }

    @Test
    fun deletesABookmarkFromItsDialog() {
        showSheet()

        compose.onNodeWithTag(BOOKMARK_LIST_TAG).performScrollToNode(hasContentDescription("Edit Weather"))
        compose.onNodeWithContentDescription("Edit Weather").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.waitForIdle()

        assertTrue(bookmarks.state.value.none { it.title == "Weather" })
        compose.onNodeWithText("Weather").assertDoesNotExist()
    }

    @Test
    fun filtersByFolderAndSearch() {
        showSheet()

        compose.onAllNodesWithText("Work")[0].performClick()
        compose.onNodeWithText("Kotlin docs").assertIsDisplayed()
        compose.onNodeWithText("Mozilla").assertDoesNotExist()
        compose.onNodeWithText("Weather").assertDoesNotExist()

        compose.onNodeWithText("All").performClick()
        compose.onNodeWithTag(LIBRARY_SEARCH_TAG).performTextInput("WEATH")
        compose.onNodeWithText("Weather").assertIsDisplayed()
        compose.onNodeWithText("Mozilla").assertDoesNotExist()

        compose.onNodeWithTag(LIBRARY_SEARCH_TAG).performTextReplacement("nothing like this")
        compose.onNodeWithText("No bookmarks match").assertIsDisplayed()

        compose.onNodeWithContentDescription("Clear search").performClick()
        compose.onNodeWithText("Mozilla").assertIsDisplayed()
    }

    @Test
    fun pinsAndUnpinsFromTheList() {
        showSheet()

        compose.onNodeWithContentDescription("Pin Mozilla to New Tab Page").performClick()
        compose.waitForIdle()
        assertEquals(listOf("https://www.mozilla.org/"), shortcuts.state.value.map { it.url })

        compose.onNodeWithContentDescription("Unpin Mozilla from New Tab Page").performClick()
        compose.waitForIdle()
        assertTrue(shortcuts.state.value.isEmpty())
    }

    @Test
    fun aPinMovesWithAnEditedAddress() {
        showSheet()
        compose.onNodeWithContentDescription("Pin Mozilla to New Tab Page").performClick()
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
                    bookmarks = listOf(Bookmark(1, "Mozilla", "https://www.mozilla.org/", null, 0, 0)),
                    pinnedUrls = null,
                    onOpen = {},
                    onSave = { _, _ -> },
                    onDelete = {},
                    onPinChange = { _, _ -> },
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
        showSheet()

        compose.onNodeWithText("No bookmarks yet").assertIsDisplayed()
    }

    @Test
    fun controlsAreFullTouchTargets() {
        showSheet()

        compose.onNodeWithContentDescription("Add bookmark").assertHeightIsAtLeast(48.dp)
        compose.onNodeWithContentDescription("Edit Mozilla").assertHeightIsAtLeast(48.dp)
        compose.onNodeWithContentDescription("Pin Mozilla to New Tab Page").assertHeightIsAtLeast(48.dp)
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
}
