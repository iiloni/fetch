package org.iloni.fetch.ui.browser

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.browser.SplitSlot
import org.iloni.fetch.browser.tabsOf
import org.iloni.fetch.core.data.settings.BarAction
import org.iloni.fetch.core.data.settings.BarButtons
import org.iloni.fetch.core.data.settings.BarForm
import org.iloni.fetch.core.data.settings.BarGestures
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.SwipeUp
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.ADDRESS_FIELD_TAG
import org.iloni.fetch.ui.bar.BAR_TAG
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.bar.TAB_COUNT_TAG
import org.iloni.fetch.ui.bar.TAB_STRIP_NEW_TAG
import org.iloni.fetch.ui.bar.TAB_STRIP_TAG
import org.iloni.fetch.ui.bar.barButtonTag
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.iloni.fetch.ui.split.SPLIT_DIVIDER_TAG
import org.iloni.fetch.ui.tabs.TABS_EMPTY_TAG
import org.iloni.fetch.ui.tabs.TAB_NEW_TAG
import org.iloni.fetch.ui.tabs.TAB_SEGMENT_PRIVATE_TAG
import org.iloni.fetch.ui.tabs.TAB_SWITCHER_TAG
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Every way of asking for a new tab shows the one that is open already (spec: New tab page). */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w448dp-h914dp")
class NewTabReuseScreenTest {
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

    private fun show(
        window: WindowGeometry = PHONE,
        browserSettings: BrowserSettings = BrowserSettings(),
    ) {
        settings.current.value = browserSettings
        compose.setContent {
            FetchTheme {
                BrowserScreen(
                    controller = controller,
                    settings = settings,
                    window = window,
                    shortcuts = FakeShortcutRepository(),
                    library = fakeLibrary(),
                )
            }
        }
    }

    private val tabs get() = controller.tabs.value

    /** A new tab page, then a page beside it that is on screen. Returns the new tab's id. */
    private fun openPageAfterANewTab(isPrivate: Boolean = false): String {
        lateinit var blank: String
        compose.runOnIdle {
            blank = controller.openNewTabPage(isPrivate)
            controller.openTab("https://one.example/", isPrivate = isPrivate)
            engine.session.finishLoading(title = "One")
        }
        compose.waitForIdle()
        assertNotEquals(blank, tabs.activeTabId)
        return blank
    }

    private fun assertShows(
        blank: String,
        isPrivate: Boolean = false,
    ) {
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertDoesNotExist()
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertIsFocused()
        compose.onNodeWithTag(NEW_TAB_TAG).assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(isPrivate, tabs.isPrivate)
            assertEquals(blank, tabs.activeTabId)
            assertEquals("last, and the only one", blank, tabs.tabsOf(isPrivate).last().id)
            assertEquals(2, tabs.tabsOf(isPrivate).size)
        }
    }

    private fun tap(tag: String) = compose.onNodeWithTag(tag).performClick()

    private fun swipeUpAndHold(tag: String) =
        compose.onNodeWithTag(tag).performTouchInput {
            down(center)
            repeat(5) { moveBy(Offset(0f, -20.dp.toPx())) }
            advanceEventTime(1_000)
            move()
            up()
        }

    /** Each way in turn, for a set of its own: regular tabs, then private ones. */
    private fun assertEachShowsIt(ask: () -> Unit) {
        for (isPrivate in listOf(false, true)) {
            val blank = openPageAfterANewTab(isPrivate)
            ask()
            assertShows(blank, isPrivate)
        }
    }

    @Test
    fun theMenuShowsIt() {
        show()
        val blank = openPageAfterANewTab()
        val secret = openPageAfterANewTab(isPrivate = true)
        // From private tabs to a regular one, and the other way around.
        tap(MENU_BUTTON_TAG)
        tap(MENU_NEW_TAB_TAG)
        assertShows(blank)
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        tap(MENU_BUTTON_TAG)
        tap(MENU_NEW_PRIVATE_TAB_TAG)
        assertShows(secret, isPrivate = true)
    }

    @Test
    fun aButtonOnTheBarShowsIt() {
        val buttons = BarButtons(after = listOf(BarAction.NewTab, BarAction.Tabs, BarAction.Menu))
        show(browserSettings = BrowserSettings(customBarButtons = mapOf(BarForm.Pill to buttons)))
        val blank = openPageAfterANewTab()
        tap(barButtonTag(BarAction.NewTab))
        assertShows(blank)
    }

    @Test
    fun holdingTheTabCountShowsIt() {
        show()
        assertEachShowsIt { compose.onNodeWithTag(TAB_COUNT_TAG).performTouchInput { longClick() } }
    }

    @Test
    fun aSwipeUpShowsIt() {
        show(browserSettings = BrowserSettings(gestures = BarGestures(swipeUp = SwipeUp.NewTab)))
        assertEachShowsIt {
            compose.onNodeWithTag(BAR_TAG).performTouchInput { swipeUp(startY = bottom, endY = top - 200f) }
        }
    }

    @Test
    fun aHeldSwipeUpShowsIt() {
        val gestures = BarGestures(swipeUp = SwipeUp.TabSwitcher, swipeUpHold = SwipeUp.NewTab)
        show(browserSettings = BrowserSettings(gestures = gestures))
        assertEachShowsIt { swipeUpAndHold(BAR_TAG) }
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun theStripsPlusShowsIt() {
        show(TABLET)
        assertEachShowsIt { tap(TAB_STRIP_NEW_TAG) }
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun aSwipeUpOnTheStripShowsIt() {
        show(TABLET, BrowserSettings(gestures = BarGestures(swipeUp = SwipeUp.NewTab)))
        assertEachShowsIt {
            compose.onNodeWithTag(TAB_STRIP_TAG).performTouchInput { swipeUp(startY = bottom, endY = top - 200f) }
        }
    }

    @Test
    fun theSwitchersButtonShowsIt() {
        show()
        assertEachShowsIt {
            tap(TAB_COUNT_TAG)
            tap(TAB_NEW_TAG)
        }
    }

    @Test
    fun theSwitcherShowsThePrivateOneFromRegularTabs() {
        show()
        val secret = openPageAfterANewTab(isPrivate = true)
        compose.runOnIdle { controller.switchPrivateMode(isPrivate = false) }
        tap(TAB_COUNT_TAG)
        tap(TAB_SEGMENT_PRIVATE_TAG)
        tap(TAB_NEW_TAG)
        assertShows(secret, isPrivate = true)
    }

    @Test
    fun askingOnOneOnlyStartsEditing() {
        show()
        val blank = tabs.activeTabId
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertDoesNotExist()
        tap(MENU_BUTTON_TAG)
        tap(MENU_NEW_TAB_TAG)
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertIsFocused()
        compose.runOnIdle { assertEquals(listOf(blank), tabs.normalTabs.map { it.id }) }
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun askingBesideOneMovesToItsPane() {
        show(TABLET)
        val blank = openPageAfterANewTab()
        val page = tabs.activeTabId!!
        compose.runOnIdle {
            controller.openInSplit(blank, SplitSlot.Second)
            controller.selectTab(page)
        }
        compose.waitForIdle()
        tap(TAB_STRIP_NEW_TAG)
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertIsFocused()
        compose.onNodeWithTag(SPLIT_DIVIDER_TAG).assertExists()
        compose.runOnIdle {
            assertEquals(blank, tabs.activeTabId)
            assertEquals(page, tabs.pairedTab?.id)
        }
    }

    // Tabs closed in the switcher that can still come back

    @Test
    fun aClosedNewTabIsNotTheOneToShow() {
        show()
        val blank = openPageAfterANewTab()
        tap(TAB_COUNT_TAG)
        compose.onNodeWithContentDescription("Close New tab").performClick()
        tap(TAB_NEW_TAG)
        compose.runOnIdle {
            assertEquals(2, tabs.normalTabs.size)
            assertTrue(tabs.activeTab!!.isBlank)
            assertNotEquals(blank, tabs.activeTabId)
        }
    }

    @Test
    fun closingTheOnlyNewTabAndAskingForOneLeavesOne() {
        show()
        val blank = tabs.activeTabId
        tap(TAB_COUNT_TAG)
        compose.onNodeWithContentDescription("Close New tab").performClick()
        compose.onNodeWithTag(TABS_EMPTY_TAG).assertIsDisplayed()
        tap(TAB_NEW_TAG)
        compose.runOnIdle {
            assertEquals(1, tabs.normalTabs.size)
            assertTrue(tabs.activeTab!!.isBlank)
            assertNotEquals(blank, tabs.activeTabId)
        }
    }

    @Test
    fun closingAPageAndAskingForANewTabKeepsTheOneThatIsOpen() {
        show()
        val blank = openPageAfterANewTab()
        tap(TAB_COUNT_TAG)
        compose.onNodeWithContentDescription("Close One").performClick()
        tap(TAB_NEW_TAG)
        compose.runOnIdle { assertEquals(listOf(blank), tabs.normalTabs.map { it.id }) }
    }

    private companion object {
        val PHONE = WindowGeometry(widthDp = 448f, heightDp = 914f)
        val TABLET = WindowGeometry(widthDp = 1280f, heightDp = 800f)
    }
}
