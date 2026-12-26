package org.iloni.fetch.ui.browser

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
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
import org.iloni.fetch.browser.SplitSlot
import org.iloni.fetch.core.data.settings.BarGestures
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.CollapseStrategy
import org.iloni.fetch.core.data.settings.ExpandedBarStyle
import org.iloni.fetch.core.data.settings.SideSwipe
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.ADDRESS_TAG
import org.iloni.fetch.ui.bar.BAR_TAG
import org.iloni.fetch.ui.bar.MINI_PILL_TAG
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.iloni.fetch.ui.tabs.TAB_SWITCHER_TAG
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Sideways swipes on the Expanded tier's small bar, which stays small (spec: The bar, Gestures). */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w1280dp-h800dp")
class SmallBarSwipeScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)
    private val settings = FakeSettingsRepository()

    @After
    fun stopController() {
        scope.cancel()
    }

    private val tabs get() = controller.tabs.value

    private fun show(browserSettings: BrowserSettings = BrowserSettings()) {
        settings.current.value = browserSettings
        compose.setContent {
            FetchTheme {
                BrowserScreen(
                    controller = controller,
                    settings = settings,
                    window = WindowGeometry(widthDp = 1280f, heightDp = 800f),
                    shortcuts = FakeShortcutRepository(),
                    library = fakeLibrary(),
                )
            }
        }
    }

    /** Three tabs with pages, the middle one showing. */
    private fun threeTabs(): List<String> {
        val ids = mutableListOf<String>()
        compose.runOnIdle {
            for (name in listOf("one", "two", "three")) {
                controller.openTab("https://$name.example/")
                engine.session.finishLoading(title = name)
                ids += tabs.activeTabId!!
            }
            tabs.normalTabs.filter { it.id !in ids }.forEach { controller.closeTab(it.id) }
            controller.selectTab(ids[1])
        }
        compose.waitForIdle()
        return ids
    }

    private val session get() = controller.session.value as FakeEngineSession

    private fun collapse() {
        for (y in listOf(200, 600, 1_200)) compose.runOnIdle { session.scrollTo(y) }
        compose.waitForIdle()
        assertSmall()
    }

    private fun mini() =
        compose.onNode(
            SemanticsMatcher("the mini-pill") {
                it.config.getOrNull(SemanticsActions.OnClick)?.label == "Show the address bar"
            },
        )

    private fun toNext() = mini().performTouchInput { swipeLeft(startX = centerX, endX = centerX - 120.dp.toPx()) }

    private fun toPrevious() = mini().performTouchInput { swipeRight(startX = centerX, endX = centerX + 120.dp.toPx()) }

    private fun assertSmall() {
        compose.onNodeWithTag(MINI_PILL_TAG, useUnmergedTree = true).assertExists()
        compose.onNodeWithTag(ADDRESS_TAG).assertDoesNotExist()
    }

    private fun assertFull() = compose.onNodeWithTag(ADDRESS_TAG).assertIsDisplayed()

    private fun assertActive(id: String) = compose.runOnIdle { assertEquals(id, tabs.activeTabId) }

    private fun offered(): List<String> =
        mini()
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsActions.CustomActions)
            .orEmpty()
            .map { it.label }

    private fun assertSwitchesTabs(browserSettings: BrowserSettings) {
        show(browserSettings)
        val ids = threeTabs()
        collapse()
        toNext()
        assertActive(ids[2])
        assertSmall()
        // There is none after it.
        toNext()
        assertActive(ids[2])
        toPrevious()
        toPrevious()
        assertActive(ids[0])
        assertSmall()
    }

    @Test
    fun aSwipeSwitchesTabsAndTheBarStaysSmall() = assertSwitchesTabs(BrowserSettings())

    @Test
    fun soItDoesWithTwoRows() = assertSwitchesTabs(BrowserSettings(expandedBarStyle = ExpandedBarStyle.TwoRows))

    @Test
    fun collapsedToTheSideItStaysThere() {
        assertSwitchesTabs(BrowserSettings(collapseStrategy = CollapseStrategy.Side))
        assertEquals(
            1280f - 16f,
            compose
                .onNodeWithTag(BAR_TAG, useUnmergedTree = true)
                .getBoundsInRoot()
                .right.value,
            1.5f,
        )
    }

    @Test
    fun itStaysSmallWhileThePageLoadsAndIsPutInPlace() {
        show()
        val ids = threeTabs()
        compose.runOnIdle {
            controller.selectTab(ids[2])
            session.loadUrl("https://three.example/more")
            controller.selectTab(ids[1])
        }
        collapse()
        toNext()
        assertActive(ids[2])
        compose.runOnIdle {
            session.placeAt(0)
            session.requestToolbar()
        }
        assertSmall()
        compose.runOnIdle { session.finishLoading(title = "More") }
        compose.waitForIdle()
        compose.runOnIdle { session.placeAt(700) }
        assertSmall()

        // The page that a link opens there is one as any other.
        compose.runOnIdle { session.loadUrl("https://three.example/last") }
        assertFull()
    }

    @Test
    fun aTapOrScrollingUpStillBringsItBack() {
        show()
        threeTabs()
        collapse()
        toNext()
        mini().performClick()
        assertFull()
        collapse()
        toPrevious()
        compose.runOnIdle { session.scrollTo(1_100) }
        assertFull()
    }

    @Test
    fun aSwipeCanGoThroughTheHistory() {
        show(BrowserSettings(gestures = BarGestures(sideSwipe = SideSwipe.History)))
        val ids = threeTabs()
        compose.runOnIdle {
            session.loadUrl("https://two.example/more")
            session.finishLoading(title = "More")
        }
        collapse()
        assertTrue("Back" in offered())
        toPrevious()
        compose.runOnIdle { assertEquals("https://two.example/", session.state.value.url) }
        assertSmall()
        compose.runOnIdle { session.finishLoading(title = "two") }
        toNext()
        compose.runOnIdle { assertEquals("https://two.example/more", session.state.value.url) }
        assertSmall()
        assertActive(ids[1])
    }

    @Test
    fun offItDoesNothingNotEvenATap() {
        show(BrowserSettings(gestures = BarGestures(sideSwipe = SideSwipe.Off)))
        val ids = threeTabs()
        collapse()
        toNext()
        // Short enough to end on the pill, where a tap would bring the bar back.
        mini().performTouchInput { swipeLeft(startX = centerX, endX = centerX - 30.dp.toPx()) }
        assertActive(ids[1])
        assertSmall()
        assertTrue(offered().none { it == "Next tab" || it == "Previous tab" })
    }

    @Test
    fun assistiveTechnologySwitchesTabsTooAndASwipeUpStillShowsThem() {
        show()
        val ids = threeTabs()
        collapse()
        val actions = mini().fetchSemanticsNode().config[SemanticsActions.CustomActions]
        compose.runOnIdle { actions.single { it.label == "Next tab" }.action() }
        assertActive(ids[2])
        assertSmall()
        mini().performTouchInput { swipeUp(startY = centerY, endY = top - 200f) }
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertIsDisplayed()
    }

    @Test
    fun inSplitViewItGoesByTheStripsOrderAsPickingATabThereDoes() {
        show()
        val ids = threeTabs()
        compose.runOnIdle { controller.openInSplit(ids[0], SplitSlot.First) }
        compose.waitForIdle()
        val pair = tabs.split
        assertNotNull(pair)
        collapse()

        // The next tab is in the other pane: that has the focus, and neither tab moves.
        toNext()
        assertActive(ids[1])
        assertEquals(pair, tabs.split)
        assertSmall()
        // The one after it shows alone, and the way back leads to the pair.
        toNext()
        assertActive(ids[2])
        assertNull(tabs.split)
        assertSmall()
        toPrevious()
        assertActive(ids[1])
        assertEquals(pair, tabs.split)
        assertSmall()
    }
}
