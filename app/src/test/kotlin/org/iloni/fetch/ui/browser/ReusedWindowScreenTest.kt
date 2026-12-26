package org.iloni.fetch.ui.browser

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.EngineEvent
import org.iloni.fetch.core.engine.EnginePromptRequest
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.ADDRESS_TAG
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.bar.TAB_COUNT_TAG
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** A window that its page calls to the front comes up over that page alone, not over what the user has open there. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class ReusedWindowScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)
    private val window = FakeEngineSession()
    private lateinit var page: FakeEngineSession
    private lateinit var opener: String

    @After
    fun stopController() {
        scope.cancel()
    }

    /** The browser at a page that has a window open. */
    private fun show() {
        val shortcuts = FakeShortcutRepository()
        val library = fakeLibrary()
        compose.setContent {
            FetchTheme {
                BrowserScreen(
                    controller = controller,
                    settings = FakeSettingsRepository(),
                    window = WindowGeometry(widthDp = 411f, heightDp = 914f),
                    shortcuts = shortcuts,
                    library = library,
                )
            }
        }
        compose.runOnIdle {
            controller.openSession().loadUrl(PAGE)
            page = engine.session
            page.finishLoading(title = "News")
            opener = checkNotNull(controller.tabs.value.activeTabId)
            page.openInNewTab("https://accounts.example/", window = window)
            window.finishLoading(title = "Sign in")
        }
        compose.waitForIdle()
        compose.runOnIdle { controller.selectTab(opener) }
        compose.waitForIdle()
    }

    private fun call() {
        compose.runOnIdle { window.emit(EngineEvent.WindowCalled(sentFrom = PAGE)) }
        compose.waitForIdle()
    }

    private fun assertStaysUnder(
        what: String,
        open: () -> Unit,
    ) {
        show()
        open()
        compose.waitForIdle()
        call()
        assertEquals(what, opener, compose.runOnIdle { controller.tabs.value.activeTabId })
    }

    @Test
    fun itComesUpOverItsPage() {
        show()
        call()
        assertEquals(window, compose.runOnIdle { controller.session.value })
    }

    @Test
    fun notOverTheAddressBeingEdited() =
        assertStaysUnder("the address") { compose.onNodeWithTag(ADDRESS_TAG).performClick() }

    @Test
    fun notOverTheTabSwitcher() =
        assertStaysUnder("the switcher") { compose.onNodeWithTag(TAB_COUNT_TAG).performClick() }

    @Test
    fun notOverTheMenu() = assertStaysUnder("the menu") { compose.onNodeWithTag(MENU_BUTTON_TAG).performClick() }

    @Test
    fun notOverAPreview() =
        assertStaysUnder("a preview") { compose.runOnIdle { controller.peekAt("https://story.example/") } }

    @Test
    fun notWhileThePageWaitsForAnAnswer() =
        assertStaysUnder("a question") {
            compose.runOnIdle { page.showPrompt(EnginePromptRequest.Alert("", "Wait", onDismiss = {})) }
        }

    private companion object {
        const val PAGE = "https://news.example/"
    }
}
