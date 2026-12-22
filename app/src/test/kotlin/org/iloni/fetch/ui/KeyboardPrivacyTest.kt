package org.iloni.fetch.ui

import android.view.inputmethod.EditorInfo
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.core.data.bookmarks.BookmarkTree
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.testing.editorInfo
import org.iloni.fetch.testing.keyboardMayLearn
import org.iloni.fetch.ui.library.BOOKMARKS_NEW_FOLDER_TAG
import org.iloni.fetch.ui.library.BOOKMARK_FOLDER_FIELD_TAG
import org.iloni.fetch.ui.library.BOOKMARK_TITLE_FIELD_TAG
import org.iloni.fetch.ui.library.BOOKMARK_URL_FIELD_TAG
import org.iloni.fetch.ui.library.BookmarkActions
import org.iloni.fetch.ui.library.BookmarksSheetContent
import org.iloni.fetch.ui.library.FOLDER_NAME_TAG
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** What the wrapper tells the keyboard, by mode, kind of field and window. */
@RunWith(AndroidJUnit4::class)
class KeyboardPrivacyTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var isPrivate by mutableStateOf(false)

    private fun show(content: @Composable () -> Unit) =
        compose.setContent { FetchTheme { KeyboardPrivacy(isPrivate, content) } }

    private fun focus(tag: String = FIELD) = compose.onNodeWithTag(tag).performClick()

    @Composable
    private fun Field(tag: String = FIELD) {
        var text by remember { mutableStateOf("") }
        BasicTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.testTag(tag),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        )
    }

    @Test
    fun onlyAPrivateFieldAsksTheKeyboardNotToLearn() {
        show { Field() }
        assertNull(compose.editorInfo())
        focus()
        assertTrue(compose.keyboardMayLearn())
    }

    @Test
    fun aPrivateFieldKeepsItsOwnOptions() {
        isPrivate = true
        show { Field() }
        focus()
        assertFalse(compose.keyboardMayLearn())
        val action = compose.editorInfo()!!.imeOptions and EditorInfo.IME_MASK_ACTION
        assertEquals(EditorInfo.IME_ACTION_SEARCH, action)
    }

    @Test
    fun aFieldInUseFollowsTheModeAndKeepsItsText() {
        show { Field() }
        focus()
        compose.onNodeWithTag(FIELD).performTextInput("typed")
        for (mode in listOf(true, false, true)) {
            compose.runOnIdle { isPrivate = mode }
            compose.onNodeWithTag(FIELD).assertIsFocused()
            assertEquals(!mode, compose.keyboardMayLearn())
        }
        compose.onNodeWithText("typed").assertExists()
    }

    @Test
    fun everyKindOfFieldIsCovered() {
        isPrivate = true
        show {
            Column {
                Field("value")
                BasicTextField(state = rememberTextFieldState(), modifier = Modifier.testTag("state"))
                OutlinedSecureTextField(state = rememberTextFieldState(), modifier = Modifier.testTag("secure"))
            }
        }
        for (tag in listOf("value", "state", "secure")) {
            focus(tag)
            assertFalse(tag, compose.keyboardMayLearn())
        }
    }

    @Test
    fun itReachesFieldsInDialogs() {
        isPrivate = true
        show { Dialog(onDismissRequest = {}) { Field() } }
        focus()
        assertFalse(compose.keyboardMayLearn())
    }

    @Test
    fun itReachesFieldsInPopups() {
        isPrivate = true
        show { Popup(properties = PopupProperties(focusable = true)) { Field() } }
        focus()
        assertFalse(compose.keyboardMayLearn())
    }

    @Test
    fun itReachesTheBookmarkEditor() {
        isPrivate = true
        show {
            BookmarksSheetContent(tree = BookmarkTree.Empty, pinnedUrls = emptySet(), actions = BookmarkActions())
        }
        compose.onNodeWithContentDescription("Add bookmark").performClick()
        for (tag in listOf(BOOKMARK_TITLE_FIELD_TAG, BOOKMARK_URL_FIELD_TAG)) {
            focus(tag)
            assertFalse(tag, compose.keyboardMayLearn())
        }

        // A folder made on the way: a dialog over a dialog over the bookmark's.
        focus(BOOKMARK_FOLDER_FIELD_TAG)
        compose.onNodeWithText("New folder").performClick()
        focus(FOLDER_NAME_TAG)
        assertFalse(compose.keyboardMayLearn())
    }

    @Test
    fun itReachesABookmarkFoldersName() {
        isPrivate = true
        show {
            BookmarksSheetContent(tree = BookmarkTree.Empty, pinnedUrls = emptySet(), actions = BookmarkActions())
        }
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithTag(BOOKMARKS_NEW_FOLDER_TAG).performClick()
        focus(FOLDER_NAME_TAG)
        assertFalse(compose.keyboardMayLearn())
    }

    private companion object {
        const val FIELD = "field"
    }
}
