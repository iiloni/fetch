package org.iloni.fetch.ui.browser

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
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
import org.iloni.fetch.ReleaseChannel
import org.iloni.fetch.core.data.shortcuts.PinnedShortcut
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.EngineInfo
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// No window qualifiers: with them, Robolectric never idles while a dialog holds text fields.
@RunWith(AndroidJUnit4::class)
class NewTabPageTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val shortcuts = FakeShortcutRepository()
    private val opened = mutableListOf<String>()
    private var backgroundTaps = 0
    private val appName get() = compose.activity.getString(R.string.app_name)

    private fun show(
        isPrivate: Boolean = false,
        channel: ReleaseChannel = ReleaseChannel.Stable,
    ) {
        compose.setContent {
            FetchTheme {
                NewTabPage(
                    engine = EngineInfo(name = "FakeEngine", version = "1.0"),
                    channel = channel,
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
        compose.onNodeWithText(appName).assertIsDisplayed()
        compose.onNodeWithText("Mail").assertIsDisplayed()
        compose.onNodeWithText("News").assertIsDisplayed()
        val tiles = compose.onAllNodesWithTag(SHORTCUT_TAG).fetchSemanticsNodes()
        assertEquals(2, tiles.size)
        assertTrue(tiles[0].boundsInRoot.left < tiles[1].boundsInRoot.left)
        val wordmark = compose.onNodeWithText(appName).fetchSemanticsNode().boundsInRoot
        assertTrue(wordmark.bottom <= tiles[0].boundsInRoot.top)
    }

    @Test
    fun stableShowsOnlyTheWordmark() {
        show()
        compose.onNodeWithText(appName).assertIsDisplayed()
        compose.onNodeWithText("FakeEngine 1.0").assertDoesNotExist()
    }

    @Test
    fun aPreReleaseNamesItsBuild() {
        show(channel = ReleaseChannel.Preview)
        compose.onNodeWithText("Preview").assertIsDisplayed()
        compose.onNodeWithText("FakeEngine 1.0").assertIsDisplayed()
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
        compose.onNodeWithTag(ADD_SHORTCUT_TAG).assertDoesNotExist()
        compose.onNodeWithTag(SHORTCUT_GRID_TAG).assertDoesNotExist()
    }

    private companion object {
        const val SEARCH = "https://search.example/?q=%s"
    }
}
