package org.iloni.fetch.ui.library

import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.core.data.bookmarks.Bookmark
import org.iloni.fetch.core.data.bookmarks.BookmarkFolder
import org.iloni.fetch.core.data.bookmarks.BookmarkOrder
import org.iloni.fetch.core.design.FetchTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.shadows.ShadowDialog

@RunWith(AndroidJUnit4::class)
class AddedBookmarkEditorTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val page = Bookmark(1, "A page", "https://example.com/", null, 5, 5)
    private val bookmarks = FakeBookmarkRepository(listOf(page), listOf(BookmarkFolder(10, "Work", null, 0, 0)))
    private val shortcuts = FakeShortcutRepository()
    private var id by mutableStateOf<Long?>(page.id)

    private fun show() {
        compose.setContent {
            FetchTheme { AddedBookmarkEditor(id, bookmarks, shortcuts, BookmarkOrder.Own, onClose = { id = null }) }
        }
    }

    @Test
    fun doneWithoutAChangeLeavesTheBookmarkAsItIs() {
        show()
        compose.onNodeWithText("Bookmark added").assertIsDisplayed()
        compose.onNodeWithTag(BOOKMARK_SAVE_TAG).performClick()
        compose.runOnIdle {
            assertNull(id)
            assertEquals(listOf(page), bookmarks.state.value)
        }
    }

    @Test
    fun backKeepsTheBookmarkButNotWhatWasTyped() {
        show()
        compose.onNodeWithTag(BOOKMARK_TITLE_FIELD_TAG).performTextReplacement("Other")
        compose.runOnIdle {
            (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed()
        }
        compose.runOnIdle {
            assertNull(id)
            assertEquals(listOf(page), bookmarks.state.value)
        }
    }

    @Test
    fun itGoesInAFolder() {
        show()
        compose.onNodeWithTag(BOOKMARK_FOLDER_FIELD_TAG).performClick()
        compose.onNode(hasText("Work") and hasAnyAncestor(hasTestTag(FOLDER_PICKER_LIST_TAG))).performClick()
        compose.onNodeWithTag(BOOKMARK_SAVE_TAG).performClick()
        compose.runOnIdle {
            assertEquals(
                10L,
                bookmarks.state.value
                    .single()
                    .folderId,
            )
        }
    }

    @Test
    fun oneDeletedElsewhereClosesIt() {
        show()
        compose.runOnIdle { bookmarks.state.value = emptyList() }
        compose.onNodeWithTag(BOOKMARK_ADDED_TAG).assertDoesNotExist()
        compose.runOnIdle { assertNull(id) }
    }
}
