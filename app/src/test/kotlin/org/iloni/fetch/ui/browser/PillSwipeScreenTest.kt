package org.iloni.fetch.ui.browser

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.ADDRESS_FIELD_TAG
import org.iloni.fetch.ui.bar.ADDRESS_TAG
import org.iloni.fetch.ui.bar.BAR_TAG
import org.iloni.fetch.ui.bar.TAB_COUNT_TAG
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.iloni.fetch.ui.tabs.TAB_SWITCHER_TAG
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Swipes on the Compact pill (spec: The bar, Gestures), end to end on the screen. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class PillSwipeScreenTest {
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
                    window = window,
                    shortcuts = FakeShortcutRepository(),
                    library = fakeLibrary(),
                )
            }
        }
    }

    /** Three regular tabs with pages, the middle one showing. Returns their ids in order. */
    private fun threeTabs(): List<String> {
        val ids = mutableListOf<String>()
        compose.runOnIdle {
            listOf("https://one.example/", "https://two.example/", "https://three.example/").forEach { url ->
                controller.openTab(url)
                engine.session.finishLoading(title = url)
                ids += controller.tabs.value.activeTabId!!
            }
            // The blank tab the controller starts with is dropped from the count by closing it.
            controller.tabs.value.normalTabs
                .filter { it.id !in ids }
                .forEach { controller.closeTab(it.id) }
            controller.selectTab(ids[1])
        }
        return ids
    }

    private val activeTabId get() = controller.tabs.value.activeTabId

    @Test
    fun swipingLeftShowsTheNextTabAndRightThePrevious() {
        show()
        val ids = threeTabs()

        compose.onNodeWithTag(BAR_TAG).performTouchInput { swipeLeft() }
        compose.runOnIdle { assertEquals(ids[2], activeTabId) }

        compose.onNodeWithTag(BAR_TAG).performTouchInput { swipeRight() }
        compose.onNodeWithTag(BAR_TAG).performTouchInput { swipeRight() }
        compose.runOnIdle { assertEquals(ids[0], activeTabId) }
    }

    @Test
    fun swipingPastTheLastTabStaysOnIt() {
        show()
        val ids = threeTabs()
        compose.runOnIdle { controller.selectTab(ids[2]) }

        compose.onNodeWithTag(BAR_TAG).performTouchInput { swipeLeft() }
        compose.runOnIdle { assertEquals(ids[2], activeTabId) }
        compose.onNodeWithTag(BAR_TAG).assertIsDisplayed()
    }

    @Test
    fun aShortSlowDragLeavesTheTabAsItWas() {
        show()
        val ids = threeTabs()

        compose.onNodeWithTag(BAR_TAG).performTouchInput {
            swipeLeft(startX = centerX, endX = centerX - 24.dp.toPx(), durationMillis = 1_000)
        }
        compose.runOnIdle { assertEquals(ids[1], activeTabId) }
    }

    @Test
    fun aSwipeThatStartsOnTheAddressSwitchesTabsWithoutEditing() {
        show()
        val ids = threeTabs()

        compose.onNodeWithTag(ADDRESS_TAG).performTouchInput { swipeLeft() }
        compose.runOnIdle { assertEquals(ids[2], activeTabId) }
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertDoesNotExist()
    }

    @Test
    fun swipingUpOpensTheTabSwitcher() {
        show()
        threeTabs()

        compose.onNodeWithTag(BAR_TAG).performTouchInput { swipeUp(startY = bottom, endY = top - 200f) }
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertIsDisplayed()
    }

    @Test
    fun byDefaultASwipeDownDoesNothingNotEvenEdit() {
        show()
        val ids = threeTabs()

        // From the address and still on it, where a tap would edit.
        compose.onNodeWithTag(ADDRESS_TAG).performTouchInput { swipe(topCenter, bottomCenter, durationMillis = 200) }
        compose.onNodeWithTag(BAR_TAG).performTouchInput { swipeDown() }
        compose.onNodeWithTag(ADDRESS_TAG).assertIsDisplayed()
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertDoesNotExist()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertDoesNotExist()
        compose.runOnIdle { assertEquals(ids[1], activeTabId) }
    }

    @Test
    fun tapsStillReachTheControlsInThePill() {
        show()
        threeTabs()

        compose.onNodeWithTag(ADDRESS_TAG).performClick()
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertIsDisplayed()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }

        compose.onNodeWithTag(TAB_COUNT_TAG).performClick()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertIsDisplayed()
    }

    @Test
    fun aShortQuickFlickSwitchesTabs() {
        show()
        val ids = threeTabs()

        compose.onNodeWithTag(BAR_TAG).performTouchInput {
            swipeLeft(startX = centerX, endX = centerX - 40.dp.toPx(), durationMillis = 30)
        }
        compose.runOnIdle { assertEquals(ids[2], activeTabId) }
    }

    @Test
    fun theSwipesAreReachableWithoutTheGesture() {
        show()
        val ids = threeTabs()

        val actions =
            compose
                .onNodeWithTag(ADDRESS_TAG)
                .fetchSemanticsNode()
                .config[SemanticsActions.CustomActions]
        compose.runOnIdle { actions.single { it.label == "Next tab" }.action() }
        compose.runOnIdle { assertEquals(ids[2], activeTabId) }
    }

    @Test
    fun theExpandedTiersFullBarSwipesUpButNotSideways() {
        show(window = TABLET)
        val ids = threeTabs()

        compose.onNodeWithTag(BAR_TAG).performTouchInput { swipeLeft() }
        compose.runOnIdle { assertEquals(ids[1], activeTabId) }

        compose.onNodeWithTag(BAR_TAG).performTouchInput { swipeUp(startY = bottom, endY = top - 200f) }
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertIsDisplayed()
    }

    private companion object {
        val PHONE = WindowGeometry(widthDp = 411f, heightDp = 914f)
        val TABLET = WindowGeometry(widthDp = 1280f, heightDp = 800f)
    }
}
