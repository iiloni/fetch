package org.iloni.fetch.ui.browser

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.ReleaseChannel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.EngineFindState
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.ADDRESS_TAG
import org.iloni.fetch.ui.bar.FIND_CLOSE_TAG
import org.iloni.fetch.ui.bar.FIND_COUNT_TAG
import org.iloni.fetch.ui.bar.FIND_FIELD_TAG
import org.iloni.fetch.ui.bar.FIND_NEXT_TAG
import org.iloni.fetch.ui.bar.FIND_PREVIOUS_TAG
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.bar.TAB_STRIP_TAG
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Find in page (spec: The bar), from the menu through the pill and back out. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class FindInPageScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)

    @After
    fun stopController() {
        scope.cancel()
    }

    private fun show(window: WindowGeometry = PHONE) {
        compose.setContent {
            FetchTheme {
                BrowserScreen(
                    controller = controller,
                    settings = FakeSettingsRepository(),
                    engine = engine.info,
                    channel = ReleaseChannel.Dev,
                    window = window,
                    shortcuts = FakeShortcutRepository(),
                    library = fakeLibrary(),
                )
            }
        }
    }

    private fun load(
        url: String,
        text: String = PAGE_TEXT,
    ): FakeEngineSession {
        lateinit var session: FakeEngineSession
        compose.runOnIdle {
            controller.openSession().loadUrl(url)
            session = engine.session
            session.pageText = text
            session.finishLoading(title = url)
        }
        return session
    }

    private fun openFind() {
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        compose.onNodeWithTag(MENU_FIND_TAG).performClick()
    }

    private fun back() = compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }

    @Test
    fun theMenuOpensFindWithTheFieldFocused() {
        show()
        load("https://example.com/")
        openFind()

        compose.onNodeWithTag(FIND_FIELD_TAG).assertIsDisplayed().assertIsFocused()
        compose.onNodeWithTag(ADDRESS_TAG).assertDoesNotExist()
        // Nothing typed: no count, and nothing to step through.
        compose.onNodeWithTag(FIND_COUNT_TAG).assertDoesNotExist()
        compose.onNodeWithTag(FIND_NEXT_TAG).assertIsNotEnabled()
    }

    @Test
    fun typingSearchesAndShowsTheCount() {
        show()
        val session = load("https://example.com/")
        openFind()

        compose.onNodeWithTag(FIND_FIELD_TAG).performTextInput("fetch")
        assertEquals("fetch", session.findState.value.query)
        compose.onNodeWithTag(FIND_COUNT_TAG).assertTextEquals("1/3")

        compose.onNodeWithTag(FIND_NEXT_TAG).assertIsEnabled().performClick()
        compose.onNodeWithTag(FIND_COUNT_TAG).assertTextEquals("2/3")
        compose.onNodeWithTag(FIND_PREVIOUS_TAG).performClick()
        compose.onNodeWithTag(FIND_PREVIOUS_TAG).performClick()
        compose.onNodeWithTag(FIND_COUNT_TAG).assertTextEquals("3/3")

        // The keyboard's search action moves to the next match.
        compose.onNodeWithTag(FIND_FIELD_TAG).performImeAction()
        compose.onNodeWithTag(FIND_COUNT_TAG).assertTextEquals("1/3")
    }

    @Test
    fun noMatchShowsZeroOfZeroAndDisablesStepping() {
        show()
        load("https://example.com/")
        openFind()

        compose.onNodeWithTag(FIND_FIELD_TAG).performTextInput("gecko")
        compose.onNodeWithTag(FIND_COUNT_TAG).assertTextEquals("0/0")
        compose.onNodeWithTag(FIND_NEXT_TAG).assertIsNotEnabled()
        compose.onNodeWithTag(FIND_PREVIOUS_TAG).assertIsNotEnabled()

        // Clearing the field ends the search.
        compose.onNodeWithTag(FIND_FIELD_TAG).performTextReplacement("")
        compose.onNodeWithTag(FIND_COUNT_TAG).assertDoesNotExist()
    }

    @Test
    fun closingClearsTheHighlightsAndRestoresBrowsing() {
        show()
        val session = load("https://example.com/")
        openFind()
        compose.onNodeWithTag(FIND_FIELD_TAG).performTextInput("fetch")

        compose.onNodeWithTag(FIND_CLOSE_TAG).performClick()
        compose.onNodeWithTag(FIND_FIELD_TAG).assertDoesNotExist()
        compose.onNodeWithTag(ADDRESS_TAG).assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(EngineFindState(), session.findState.value)
            assertEquals(1, session.findClears)
        }
    }

    @Test
    fun backClosesFindBeforeGoingBackInThePage() {
        show()
        load("https://one.example/")
        val session = load("https://two.example/")
        openFind()
        compose.onNodeWithTag(FIND_FIELD_TAG).performTextInput("fetch")

        back()
        compose.onNodeWithTag(FIND_FIELD_TAG).assertDoesNotExist()
        compose.runOnIdle {
            assertEquals("https://two.example/", session.state.value.url)
            assertEquals(1, session.findClears)
        }

        back()
        compose.runOnIdle { assertEquals("https://one.example/", session.state.value.url) }
    }

    @Test
    fun switchingTabsEndsFindAndClearsTheOldTab() {
        show()
        val first = load("https://one.example/")
        val firstId = controller.tabs.value.activeTabId!!
        compose.runOnIdle { controller.openTab("https://two.example/") }
        compose.runOnIdle { controller.selectTab(firstId) }
        openFind()
        compose.onNodeWithTag(FIND_FIELD_TAG).performTextInput("fetch")

        compose.runOnIdle { controller.selectAdjacentTab(1) }
        compose.onNodeWithTag(FIND_FIELD_TAG).assertDoesNotExist()
        compose.onNodeWithTag(ADDRESS_TAG).assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(1, first.findClears)
            assertEquals(EngineFindState(), first.findState.value)
        }
    }

    @Test
    fun aNewPageEndsFind() {
        show()
        val session = load("https://one.example/")
        openFind()
        compose.onNodeWithTag(FIND_FIELD_TAG).performTextInput("fetch")

        compose.runOnIdle { session.loadUrl("https://two.example/") }
        compose.onNodeWithTag(FIND_FIELD_TAG).assertDoesNotExist()
        compose.runOnIdle { assertEquals(1, session.findClears) }
    }

    @Test
    fun aNavigationWhileStillLoadingEndsFindButAFragmentDoesNot() {
        show()
        val session = load("https://one.example/")
        compose.runOnIdle { session.update { it.copy(isLoading = true) } }
        openFind()
        compose.onNodeWithTag(FIND_FIELD_TAG).performTextInput("fetch")

        compose.runOnIdle { session.update { it.copy(url = "https://one.example/#section") } }
        compose.onNodeWithTag(FIND_FIELD_TAG).assertIsDisplayed()

        compose.runOnIdle { session.update { it.copy(url = "https://one.example/next") } }
        compose.onNodeWithTag(FIND_FIELD_TAG).assertDoesNotExist()
    }

    @Test
    fun aBlankPageHasNothingToFind() {
        show()
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        compose.onNodeWithTag(MENU_FIND_TAG).assertIsNotEnabled()
    }

    @Test
    fun theExpandedTierFindsInPlaceOfTheTabStrip() {
        show(window = TABLET)
        load("https://example.com/")
        compose.onNodeWithTag(TAB_STRIP_TAG).assertIsDisplayed()
        openFind()

        compose.onNodeWithTag(FIND_FIELD_TAG).assertIsDisplayed()
        compose.onNodeWithTag(TAB_STRIP_TAG).assertDoesNotExist()
        compose.onNodeWithTag(FIND_FIELD_TAG).performTextInput("browser")
        compose.onNodeWithTag(FIND_COUNT_TAG).assertTextEquals("1/1")

        compose.onNodeWithTag(FIND_CLOSE_TAG).performClick()
        compose.onNodeWithTag(TAB_STRIP_TAG).assertIsDisplayed()
    }

    private companion object {
        const val PAGE_TEXT = "Fetch fetches pages. FETCH is a browser."
        val PHONE = WindowGeometry(widthDp = 411f, heightDp = 914f)
        val TABLET = WindowGeometry(widthDp = 1280f, heightDp = 800f)
    }
}
