package org.iloni.fetch.ui.browser

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.R
import org.iloni.fetch.appicon.AppIcon
import org.iloni.fetch.core.data.shortcuts.PinnedShortcut
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

// No window qualifiers: with them, Robolectric never idles while a dialog holds text fields.
@RunWith(AndroidJUnit4::class)
class NewTabPageTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val shortcuts = FakeShortcutRepository()
    private val opened = mutableListOf<String>()
    private var backgroundTaps = 0
    private var appIcon by mutableStateOf(AppIcon.Stable)
    private val appName get() = compose.activity.getString(R.string.app_name)

    private fun show(isPrivate: Boolean = false) {
        compose.setContent {
            FetchTheme {
                NewTabPage(
                    appIcon = appIcon,
                    shortcuts = shortcuts,
                    searchTemplate = SEARCH,
                    onOpen = { opened += it },
                    isPrivate = isPrivate,
                    onBackgroundTap = { backgroundTaps++ },
                )
            }
        }
    }

    private fun pin(vararg pinned: Pair<String, String>) {
        shortcuts.state.value =
            pinned.mapIndexed { index, (title, url) -> PinnedShortcut(index + 1L, title, url, index) }
    }

    @Test
    fun showsThePinnedShortcutsInOrderUnderTheWordmark() {
        pin("Mail" to "https://mail.example/", "News" to "https://news.example/")
        show()
        compose.onNodeWithTag(WORDMARK_TAG).assertIsDisplayed()
        compose.onNodeWithText("Mail").assertIsDisplayed()
        compose.onNodeWithText("News").assertIsDisplayed()
        val tiles = compose.onAllNodesWithTag(SHORTCUT_TAG).fetchSemanticsNodes()
        assertEquals(2, tiles.size)
        assertTrue(tiles[0].boundsInRoot.left < tiles[1].boundsInRoot.left)
        val wordmark = compose.onNodeWithTag(WORDMARK_TAG).fetchSemanticsNode().boundsInRoot
        assertTrue(wordmark.bottom <= tiles[0].boundsInRoot.top)
    }

    @Test
    fun theWordmarkIsAPictureThatNamesTheApp() {
        show()
        compose.onNodeWithContentDescription(appName).assertIsDisplayed()
        // The channel shows in the icon, and the build in Settings: neither is spelled out here.
        compose.onNodeWithText(appName).assertDoesNotExist()
        compose.onNodeWithText(compose.activity.getString(R.string.channel_dev)).assertDoesNotExist()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theWordmarkWearsTheAppIconInUse() {
        show()
        val colors =
            AppIcon.entries.map { icon ->
                compose.runOnIdle { appIcon = icon }
                iconColor()
            }
        assertEquals("each icon has its own color: $colors", AppIcon.entries.size, colors.toSet().size)
        // From Stable's deep iris over Preview's violet to Dev's sky blue.
        assertEquals("$colors", colors.sortedBy { it.green }, colors)
    }

    /** The icon's tile near its left edge, clear of the drawing on it. */
    private fun iconColor(): Color {
        val pixels = compose.onNodeWithTag(WORDMARK_TAG).captureToImage().toPixelMap()
        val icon = pixels.width / WORDMARK_WIDTH_IN_ICONS
        return pixels[(pixels.width / 2 - icon * 0.45f).toInt(), (icon / 2).toInt()]
    }

    @Test
    fun aTapOpensTheShortcut() {
        pin("Mail" to "https://mail.example/")
        show()
        compose.onNodeWithText("Mail").performClick()
        assertEquals(listOf("https://mail.example/"), opened)
    }

    @Test
    fun aTapOutsideTheShortcutsIsReported() {
        show()
        compose.onNodeWithTag(NEW_TAB_TAG).performTouchInput { click(topLeft + Offset(40f, 40f)) }
        assertEquals(1, backgroundTaps)
        assertTrue(opened.isEmpty())
    }

    @Test
    fun addsAShortcutResolvingItsAddress() {
        show()
        compose.onNodeWithContentDescription("Add a shortcut").performClick()
        compose.onNodeWithTag(SHORTCUT_DIALOG_TAG).assertIsDisplayed()
        compose.onNodeWithText("Save").assertIsNotEnabled()

        compose.onNodeWithTag(SHORTCUT_URL_FIELD_TAG).performTextInput("docs.example/start")
        compose.onNodeWithText("Save").performClick()

        compose.onNodeWithTag(SHORTCUT_DIALOG_TAG).assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(
                listOf("docs.example/start" to "https://docs.example/start"),
                shortcuts.state.value.map {
                    it.title to
                        it.url
                },
            )
        }
        compose.onNodeWithText("docs.example/start").assertIsDisplayed()
    }

    @Test
    fun anAddressThatIsNotAWebPageIsRefused() {
        show()
        compose.onNodeWithContentDescription("Add a shortcut").performClick()
        compose.onNodeWithTag(SHORTCUT_TITLE_FIELD_TAG).performTextInput("Blank")
        compose.onNodeWithTag(SHORTCUT_URL_FIELD_TAG).performTextInput("about:blank")
        compose.onNodeWithText("Enter a web address").assertIsDisplayed()
        compose.onNodeWithText("Save").assertIsNotEnabled()
    }

    @Test
    fun aLongPressEditsOrRemovesTheShortcut() {
        pin("Mail" to "https://mail.example/", "News" to "https://news.example/")
        show()
        compose.onNodeWithText("Mail").performTouchInput { longClick() }
        compose.onNodeWithText("Edit shortcut").assertIsDisplayed()
        compose.onNodeWithTag(SHORTCUT_TITLE_FIELD_TAG).performTextReplacement("Inbox")
        compose.onNodeWithText("Save").performClick()
        compose.runOnIdle {
            assertEquals(listOf("News", "Inbox"), shortcuts.state.value.map { it.title })
            assertEquals(
                "https://mail.example/",
                shortcuts.state.value
                    .last()
                    .url,
            )
        }

        compose.onNodeWithText("News").performTouchInput { longClick() }
        compose.onNodeWithText("Remove").performClick()
        compose.onNodeWithText("News").assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf("Inbox"), shortcuts.state.value.map { it.title }) }
        assertTrue("editing never opens a page", opened.isEmpty())
    }

    @Test
    fun aPrivateTabExplainsItselfAndShowsNoShortcuts() {
        pin("Mail" to "https://mail.example/")
        show(isPrivate = true)
        compose.onNodeWithTag(PRIVATE_NEW_TAB_TAG).assertIsDisplayed()
        compose.onNodeWithText("Private tab").assertIsDisplayed()
        compose.onNodeWithText("Mail").assertDoesNotExist()
        compose.onNodeWithTag(WORDMARK_TAG).assertDoesNotExist()
        compose.onNodeWithTag(ADD_SHORTCUT_TAG).assertDoesNotExist()
        compose.onNodeWithTag(SHORTCUT_GRID_TAG).assertDoesNotExist()
    }

    private companion object {
        /** The lettering, the wordmark's widest part, over the icon's width. */
        const val WORDMARK_WIDTH_IN_ICONS = 1.5f
        const val SEARCH = "https://search.example/?q=%s"
    }
}
