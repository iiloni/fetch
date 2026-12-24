package org.iloni.fetch.ui.summary

import android.content.ClipboardManager
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.PageText
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.summary.FakeSummarizer
import org.iloni.fetch.summary.OnDeviceSummarizers
import org.iloni.fetch.summary.PageSummaries
import org.iloni.fetch.summary.SummaryException
import org.iloni.fetch.summary.SummaryMethod
import org.iloni.fetch.summary.SummaryProblem
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.browser.BrowserScreen
import org.iloni.fetch.ui.browser.MENU_TAG
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Summarizing a page from the menu, with a made-up model. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class SummaryScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller = testBrowserController(engine, scope)
    private val model = FakeSummarizer()
    private var hasModel = true
    private val summaries by lazy {
        PageSummaries(
            scope,
            controller.tabs,
            OnDeviceSummarizers(listOf(model, FakeSummarizer(SummaryMethod.Prompt))) { hasModel },
        )
    }

    @After
    fun stop() = scope.cancel()

    private fun show(
        isPrivate: Boolean = false,
        available: Boolean = true,
    ) {
        compose.setContent {
            FetchTheme {
                BrowserScreen(
                    controller = controller,
                    settings = FakeSettingsRepository(),
                    window = WindowGeometry(widthDp = 411f, heightDp = 914f),
                    shortcuts = FakeShortcutRepository(),
                    library = fakeLibrary(),
                    summaries = summaries.takeIf { available },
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

    private fun summarize() {
        openMenu()
        compose.onNodeWithTag(MENU_SUMMARIZE_TAG, useUnmergedTree = true).performScrollTo().performClick()
        compose.onNodeWithTag(SUMMARY_SHEET_TAG).assertIsDisplayed()
    }

    @Test
    fun aPageIsSummarizedAfterTheNotice() {
        show()
        summarize()
        assertEquals("nothing ran yet", 0, model.opened)

        compose.onNodeWithTag(SUMMARY_CONTINUE_TAG).performClick()

        compose.onNodeWithText("Second").assertIsDisplayed()
        compose.onNodeWithTag(SUMMARY_DETAILS_TAG).assertTextContains("200 words read", substring = true)
        compose.onNodeWithTag(SUMMARY_DETAILS_TAG).assertTextContains("fake-model", substring = true)
        compose.onNodeWithTag(SUMMARY_COPY_TAG).performScrollTo().performClick()
        val clipboard = compose.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        assertEquals(
            "• First\n• Second",
            clipboard.primaryClip
                ?.getItemAt(0)
                ?.text
                .toString(),
        )
    }

    @Test
    fun aPrivateTabHasNoRow() {
        show(isPrivate = true)
        openMenu()

        compose.onNodeWithTag(MENU_SUMMARIZE_TAG, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun aPhoneWithoutTheModelHasNoRow() {
        hasModel = false
        show()
        openMenu()

        compose.onNodeWithTag(MENU_SUMMARIZE_TAG, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun aChannelWithoutSummariesHasNoRow() {
        show(available = false)
        openMenu()

        compose.onNodeWithTag(MENU_SUMMARIZE_TAG, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun closingTheSheetStopsTheModel() {
        model.gate = CompletableDeferred()
        show()
        summarize()
        compose.onNodeWithTag(SUMMARY_CONTINUE_TAG).performClick()
        compose.onNodeWithText("First").assertIsDisplayed()

        compose.onNodeWithTag(SUMMARY_CLOSE_TAG).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()

        compose.onNodeWithTag(SUMMARY_SHEET_TAG).assertDoesNotExist()
        assertEquals(1, model.cancelled)
    }

    @Test
    fun backClosesTheSheet() {
        show()
        summarize()

        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()

        assertNull(summaries.card.value)
        compose.onNodeWithTag(SUMMARY_SHEET_TAG).assertDoesNotExist()
        assertEquals("the page is still there", URL, engine.session.state.value.url)
    }

    @Test
    fun aReachedLimitIsExplained() {
        model.problem = SummaryException(SummaryProblem.LimitReached)
        show()
        summarize()
        compose.onNodeWithTag(SUMMARY_CONTINUE_TAG).performClick()

        compose.onNodeWithTag(SUMMARY_STATUS_TAG).assertTextContains("limits how much", substring = true)
    }

    private companion object {
        const val URL = "https://a.example/story"
    }
}
