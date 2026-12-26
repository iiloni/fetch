package org.iloni.fetch.ui.browser

import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.rememberFetchPageEdge
import org.iloni.fetch.core.engine.ENGINE_SURFACE_TAG
import org.iloni.fetch.core.engine.RenderBackend
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.ui.tabs.TabPictures
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Which keyboard a page makes room for, and how much. */
@RunWith(AndroidJUnit4::class)
class PageKeyboardTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val inPage = FocusRequester()
    private val inBar = FocusRequester()
    private var isFinding by mutableStateOf(false)

    @Test
    fun aPageEndsAboveTheKeyboardWhileItHasTheFocus() {
        show()
        keyboard(300)
        assertEquals("nobody is typing in the page", 0, missing())
        focus(inPage)
        assertEquals(300, missing())
        keyboard(200)
        assertEquals("another keyboard", 200, missing())
        focus(inBar)
        assertEquals("the bar's keyboard only covers it", 0, missing())
        focus(inPage)
        keyboard(0)
        assertEquals(0, missing())
    }

    @Test
    fun findInPageKeepsWhatItFindsAboveItsKeyboard() {
        show()
        focus(inBar)
        keyboard(300)
        assertEquals(0, missing())
        compose.runOnIdle { isFinding = true }
        assertEquals(300, missing())
    }

    @Test
    fun aPageGivesUpOnlyWhatTheKeyboardHasOfIt() {
        assertEquals(
            "a pane that ends above the window's foot",
            280,
            keyboardOver(keyboard = 300, below = 20, height = 900),
        )
        assertEquals("one the keyboard does not reach", 0, keyboardOver(keyboard = 300, below = 500, height = 900))
        assertEquals("one all behind it", 250, keyboardOver(keyboard = 300, below = 20, height = 250))
        assertEquals("one not laid out yet", 0, keyboardOver(keyboard = 300, below = 0, height = 0))
    }

    private fun show() {
        val content =
            PageContent("a", FakeEngineSession(), isPrivate = false, showsNewTabPage = true, opening = false)
        compose.setContent {
            FetchTheme {
                Column {
                    Box(Modifier.size(1.dp).focusRequester(inBar).focusable())
                    PageStage(
                        stack = rememberPageStack(content, cut = false),
                        pictures = NoPictures,
                        backend = RenderBackend.Default,
                        edge = rememberFetchPageEdge(),
                        pictureInPicture = false,
                        onPull = { false },
                        onPullEnd = {},
                        onCover = {},
                        // Stands in for the engine's view, which has the focus while the user types in the page.
                        newTabPage = { _, _ -> Box(Modifier.fillMaxSize().focusRequester(inPage).focusable()) },
                        isFinding = isFinding,
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun focus(on: FocusRequester) {
        compose.runOnIdle { on.requestFocus() }
        compose.waitForIdle()
    }

    /** How much shorter the page is than the room it has. */
    private fun missing(): Int {
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val page = compose.onNodeWithTag(ENGINE_SURFACE_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        return (root.bottom - page.bottom).toInt()
    }

    private fun keyboard(height: Int) {
        compose.runOnUiThread {
            val ime = WindowInsetsCompat.Type.ime()
            val insets =
                WindowInsetsCompat
                    .Builder()
                    .setInsets(ime, Insets.of(0, 0, 0, height))
                    .setVisible(ime, height > 0)
                    .build()
            ViewCompat.dispatchApplyWindowInsets(host(), insets)
        }
        compose.waitForIdle()
    }

    private fun host(): View = compose.activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)

    private object NoPictures : TabPictures {
        override val changes: StateFlow<Long> = MutableStateFlow(0L)

        override suspend fun load(tabId: String): ImageBitmap? = null
    }
}
