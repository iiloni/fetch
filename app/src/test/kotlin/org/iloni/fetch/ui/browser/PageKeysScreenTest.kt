package org.iloni.fetch.ui.browser

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.requestFocus
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.ENGINE_SURFACE_TAG
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.ADDRESS_FIELD_TAG
import org.iloni.fetch.ui.bar.ADDRESS_TAG
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The page that the bar shows has the focus, and so a keyboard's keys, unless something else has a use for them. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class PageKeysScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)
    private var covered by mutableStateOf(false)

    @After
    fun stopController() = scope.cancel()

    private fun show() =
        compose.setContent {
            FetchTheme {
                BrowserScreen(
                    controller = controller,
                    settings = FakeSettingsRepository(),
                    window = PHONE,
                    shortcuts = FakeShortcutRepository(),
                    library = fakeLibrary(),
                    covered = covered,
                )
            }
        }

    /** As a link from another app does. Returns the tab. */
    private fun open(title: String): String {
        compose.runOnIdle {
            controller.openFromApp("https://example.com/$title")
            engine.session.finishLoading(title = title)
        }
        compose.waitForIdle()
        return controller.tabs.value.activeTabId!!
    }

    private fun back() {
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    /** Whether the only page there has the focus. */
    private fun pageHasKeys(): Boolean {
        val pages = compose.onAllNodesWithTag(ENGINE_SURFACE_TAG, useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals("pages on screen", 1, pages.size)
        return pages.single().config.getOrNull(SemanticsProperties.Focused) == true
    }

    @Test
    fun eachPageThatComesUpHasThem() {
        show()
        val one = open("One")
        val first = engine.session
        assertTrue("the first", pageHasKeys())
        val two = open("Two")
        assertTrue("another app's", pageHasKeys())
        compose.runOnIdle { controller.selectTab(one) }
        compose.waitForIdle()
        assertTrue("another tab", pageHasKeys())
        assertEquals("each time with no keyboard for a field in it", 2, first.keyboardHolds)
        compose.runOnIdle { controller.closeTab(one) }
        compose.waitForIdle()
        assertEquals(two, controller.tabs.value.activeTabId)
        assertTrue("the one beside a closed tab", pageHasKeys())
    }

    @Test
    fun theAddressFieldKeepsThemUntilItCloses() {
        show()
        open("One")
        compose.onNodeWithTag(ADDRESS_TAG).performClick()
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertIsFocused()
        assertFalse(pageHasKeys())
        back()
        assertTrue(pageHasKeys())
    }

    @Test
    fun settingsKeepThemUntilTheyClose() {
        show()
        open("One")
        compose.runOnIdle { covered = true }
        compose.waitForIdle()
        assertFalse(pageHasKeys())
        compose.runOnIdle { covered = false }
        compose.waitForIdle()
        assertTrue(pageHasKeys())
    }

    @Test
    fun aPageThatComesUpUnderTheMenuWaitsForIt() {
        show()
        val one = open("One")
        open("Two")
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        compose.runOnIdle { controller.selectTab(one) }
        compose.waitForIdle()
        assertFalse(pageHasKeys())
        back()
        assertTrue(pageHasKeys())
    }

    @Test
    fun aPreviewThatHadThemGivesThemBackAsItCloses() {
        show()
        open("One")
        compose.runOnIdle { controller.peekAt("https://example.com/two", null) }
        compose.waitForIdle()
        compose.onAllNodesWithTag(ENGINE_SURFACE_TAG, useUnmergedTree = true).onLast().requestFocus()
        compose.waitForIdle()
        back()
        assertTrue(pageHasKeys())
    }

    @Test
    fun talkBackIsLeftWhereItIs() {
        val manager = compose.activity.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        shadowOf(manager).setTouchExplorationEnabled(true)
        show()
        open("One")
        assertFalse(pageHasKeys())
    }

    private companion object {
        val PHONE = WindowGeometry(widthDp = 411f, heightDp = 914f)
    }
}
