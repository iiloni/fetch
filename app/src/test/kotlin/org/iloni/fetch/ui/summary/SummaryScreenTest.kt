package org.iloni.fetch.ui.summary

import android.content.ClipboardManager
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.update
import org.iloni.fetch.ai.AiAnswer
import org.iloni.fetch.ai.AiEnd
import org.iloni.fetch.ai.AiProblem
import org.iloni.fetch.ai.FakeAiClient
import org.iloni.fetch.ai.FakeAiRepository
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.PageText
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.summary.PageSummaries
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.browser.BrowserScreen
import org.iloni.fetch.ui.browser.LIBRARY_SCRIM_TAG
import org.iloni.fetch.ui.browser.LibrarySheet
import org.iloni.fetch.ui.browser.LibrarySheetHost
import org.iloni.fetch.ui.browser.MENU_SETTINGS_TAG
import org.iloni.fetch.ui.browser.MENU_SPLIT_TAG
import org.iloni.fetch.ui.browser.MENU_TAG
import org.iloni.fetch.ui.browser.MENU_TRANSLATE_TAG
import org.iloni.fetch.ui.devconsole.MENU_DEV_CONSOLE_TAG
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.iloni.fetch.ui.settings.SettingsPage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Summarizing a page from the menu, by a made-up provider. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class SummaryScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller = testBrowserController(engine, scope)
    private val repository = FakeAiRepository.ready()
    private val client = FakeAiClient()
    private val summaries by lazy { PageSummaries(scope, controller.tabs, repository, client) }
    private val settingsOpened = mutableListOf<SettingsPage>()

    @After
    fun stop() = scope.cancel()

    private fun show(
        isPrivate: Boolean = false,
        settings: BrowserSettings = BrowserSettings(),
    ) {
        compose.setContent {
            FetchTheme {
                BrowserScreen(
                    controller = controller,
                    settings = FakeSettingsRepository(settings),
                    window = WindowGeometry(widthDp = 411f, heightDp = 914f),
                    shortcuts = FakeShortcutRepository(),
                    library = fakeLibrary(),
                    summaries = summaries,
                    onOpenSettings = { settingsOpened += it },
                )
            }
        }
        compose.runOnIdle {
            controller.openTab(URL, isPrivate = isPrivate)
            engine.session.readableText = PageText("A sentence of a page. ".repeat(40), language = "en")
            engine.session.finishLoading("Story")
        }
        compose.waitForIdle()
    }

    private fun openMenu() {
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        compose.onNodeWithTag(MENU_TAG).assertIsDisplayed()
    }

    private val item get() = compose.onNodeWithTag(MENU_SUMMARIZE_TAG, useUnmergedTree = true)

    private fun summarize() {
        openMenu()
        item.performClick()
        compose.onNodeWithTag(SUMMARY_SHEET_TAG).assertIsDisplayed()
    }

    @Test
    fun aPageIsSummarizedAfterTheNotice() {
        show()
        summarize()
        compose.onNodeWithTag(SUMMARY_STATUS_TAG).assertTextContains("sends its text to Anthropic", substring = true)
        compose.onNodeWithTag(SUMMARY_BY_TAG).assertTextContains("Anthropic \u00B7 m-1")
        assertTrue("nothing is sent yet", client.asked.isEmpty())

        compose.onNodeWithTag(SUMMARY_CONTINUE_TAG).performClick()

        compose.onNodeWithText("Second").assertIsDisplayed()
        compose.onNodeWithTag(SUMMARY_BY_TAG).assertTextContains("Anthropic \u00B7 m-1")
        compose.onNodeWithTag(SUMMARY_COPY_TAG).performScrollTo().performClick()
        val clipboard = compose.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        assertEquals(
            "\u2022 First\n\u2022 Second",
            clipboard.primaryClip
                ?.getItemAt(0)
                ?.text
                .toString(),
        )
    }

    @Test
    fun withoutAProviderThereIsNoSummarize() {
        repository.settings.update { it.copy(provider = null) }
        show()
        openMenu()

        compose.onNodeWithTag(MENU_TRANSLATE_TAG, useUnmergedTree = true).assertExists()
        item.assertDoesNotExist()
    }

    @Test
    fun aPrivateTabHasNoSummarize() {
        show(isPrivate = true)
        openMenu()

        item.assertDoesNotExist()
    }

    /** It has no session yet that would say it is private. */
    @Test
    fun aNewPrivateTabHasNoSummarize() {
        show()
        compose.runOnIdle { controller.openNewTabPage(isPrivate = true) }
        openMenu()

        item.assertDoesNotExist()
    }

    /** Seven icons, which a line has no room for. */
    @Test
    fun besideTheDevConsoleTheMenuHasTwoLinesOfIcons() {
        show(settings = BrowserSettings(developerMode = true, devConsoleEnabled = true))
        openMenu()

        fun place(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        val lines =
            listOf(MENU_SPLIT_TAG, MENU_TRANSLATE_TAG, MENU_SUMMARIZE_TAG, MENU_DEV_CONSOLE_TAG, MENU_SETTINGS_TAG)
                .groupBy { place(it).top }
        assertEquals(
            listOf(
                listOf(MENU_SPLIT_TAG, MENU_TRANSLATE_TAG),
                listOf(MENU_SUMMARIZE_TAG, MENU_DEV_CONSOLE_TAG, MENU_SETTINGS_TAG),
            ),
            lines.values.toList(),
        )
        assertTrue(lines.values.flatten().all { place(it).width >= 48 * compose.density.density })
    }

    @Test
    fun aPageThatIsLoadingHasToWait() {
        show()
        compose.runOnIdle { engine.session.reload() }
        openMenu()

        compose.onNodeWithTag(MENU_SUMMARIZE_TAG).assertIsNotEnabled()
    }

    @Test
    fun closingTheSheetEndsIt() {
        client.gate = CompletableDeferred()
        show()
        summarize()
        compose.onNodeWithTag(SUMMARY_CONTINUE_TAG).performClick()
        compose.onNodeWithText("First").assertIsDisplayed()

        compose.onNodeWithTag(LIBRARY_SCRIM_TAG).performClick()
        compose.waitForIdle()

        compose.onNodeWithTag(SUMMARY_SHEET_TAG).assertDoesNotExist()
        assertNull(summaries.card.value)
    }

    @Test
    fun theSheetGoesWithItsPage() {
        show()
        summarize()

        compose.runOnIdle { engine.session.reload() }
        compose.waitForIdle()

        compose.onNodeWithTag(SUMMARY_SHEET_TAG).assertDoesNotExist()
    }

    @Test
    fun aProblemWithTheKeyLeadsToSettings() {
        client.problem = AiProblem.WrongKey
        show()
        summarize()
        compose.onNodeWithTag(SUMMARY_CONTINUE_TAG).performClick()
        compose
            .onNodeWithTag(SUMMARY_STATUS_TAG)
            .assertTextContains("Anthropic doesn\u2019t accept your API key", substring = true)

        compose.onNodeWithTag(SUMMARY_SETTINGS_TAG).performClick()
        assertEquals(listOf(SettingsPage.Ai), settingsOpened)

        client.problem = null
        compose.onNodeWithTag(SUMMARY_RETRY_TAG).performClick()
        compose.onNodeWithText("Second").assertIsDisplayed()
    }

    /** As after Android has ended Fetch: the screen remembers the sheet, but nobody asked for a summary now. */
    @Test
    fun aSheetWithoutACardCloses() {
        var sheet by mutableStateOf<LibrarySheet?>(LibrarySheet.Summary)
        compose.setContent {
            FetchTheme {
                LibrarySheetHost(
                    sheet = sheet,
                    library = fakeLibrary(),
                    shortcuts = FakeShortcutRepository(),
                    onOpen = {},
                    onDismiss = { sheet = null },
                    summaries = summaries,
                )
            }
        }
        compose.waitForIdle()

        assertNull(sheet)
        assertTrue(client.asked.isEmpty())
    }

    /** What a page has the model write is only text here. */
    @Test
    fun linksAndMarkupAreText() {
        client.answers = listOf(AiAnswer("* [Win](https://a.example) <b>now</b>", AiEnd.Complete))
        show()
        summarize()
        compose.onNodeWithTag(SUMMARY_CONTINUE_TAG).performClick()

        compose.onNodeWithText("[Win](https://a.example) <b>now</b>").assertIsDisplayed()
    }

    private companion object {
        const val URL = "https://a.example/story"
    }
}
