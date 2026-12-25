package org.iloni.fetch.ui.browser

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.core.data.settings.BarGestures
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.SwipeUp
import org.iloni.fetch.core.data.tabs.TabGroupColor
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.PageHold
import org.iloni.fetch.core.engine.PageLink
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.testing.testDownloadManager
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.ADDRESS_FIELD_TAG
import org.iloni.fetch.ui.bar.ADDRESS_TAG
import org.iloni.fetch.ui.bar.BAR_TAG
import org.iloni.fetch.ui.bar.FIND_FIELD_TAG
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.bar.TAB_COUNT_TAG
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.iloni.fetch.ui.peek.LINK_MENU_TAG
import org.iloni.fetch.ui.peek.PEEK_WINDOW_TAG
import org.iloni.fetch.ui.tabs.TAB_BULK_BAR_TAG
import org.iloni.fetch.ui.tabs.TAB_CLOSE_ALL_TAG
import org.iloni.fetch.ui.tabs.TAB_CLOSE_PRIVATE_DIALOG_TAG
import org.iloni.fetch.ui.tabs.TAB_GROUP_DIALOG_TAG
import org.iloni.fetch.ui.tabs.TAB_GROUP_EDIT_TAG
import org.iloni.fetch.ui.tabs.TAB_HERO_TAG
import org.iloni.fetch.ui.tabs.TAB_SEGMENT_PRIVATE_TAG
import org.iloni.fetch.ui.tabs.TAB_SELECT_TAG
import org.iloni.fetch.ui.tabs.TAB_SWITCHER_TAG
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** A link from another app shows its page, whatever Fetch had open (spec: Links open where Android sends them). */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class AppArrivalScreenTest {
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

    /** The browser with a page open. */
    private fun show(reducedMotion: Boolean = false) {
        val shortcuts = FakeShortcutRepository()
        val library = fakeLibrary()
        val downloads = testDownloadManager(scope)
        compose.setContent {
            FetchTheme(reducedMotion = reducedMotion) {
                BrowserScreen(
                    controller = controller,
                    settings = settings,
                    window = WindowGeometry(widthDp = 411f, heightDp = 914f),
                    shortcuts = shortcuts,
                    library = library,
                    downloads = downloads,
                )
            }
        }
        compose.runOnIdle {
            controller.openSession().loadUrl("https://one.example/")
            engine.session.finishLoading(title = "One")
        }
        compose.waitForIdle()
    }

    private fun open(
        name: String,
        isPrivate: Boolean = false,
    ) {
        compose.runOnIdle {
            controller.openTab("https://$name.example/", isPrivate = isPrivate)
            engine.session.finishLoading(title = name)
        }
        compose.waitForIdle()
    }

    private fun exists(tag: String) =
        compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
    }

    private fun fromMenu(tag: String) {
        tap(MENU_BUTTON_TAG)
        compose.onNodeWithTag(tag).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun arrive() {
        compose.runOnIdle { controller.openFromApp(LINK) }
        compose.waitForIdle()
    }

    /** [tag] is open until the link arrives, and then its page has the screen. */
    private fun assertGivesWay(tag: String) {
        assertTrue("$tag is open", exists(tag))
        arrive()
        assertFalse("$tag is still there", exists(tag))
        assertShowsLink()
    }

    private fun assertShowsLink() {
        assertEquals(LINK, tabs.activeTab?.url)
        assertFalse(tabs.isPrivate)
        compose.onNodeWithTag(ADDRESS_TAG).assertIsDisplayed()
        compose.onNodeWithText("shared.example").assertIsDisplayed()
    }

    @Test
    fun theTabSwitcherGivesWay() {
        show()
        tap(TAB_COUNT_TAG)
        assertGivesWay(TAB_SWITCHER_TAG)

        // And comes back as ever.
        tap(TAB_COUNT_TAG)
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertIsDisplayed()
        assertFalse(exists(TAB_HERO_TAG))
    }

    @Test
    fun theTabSwitcherIsGoneAtOnce() {
        show()
        tap(TAB_COUNT_TAG)
        assertGoneInAFrame()
    }

    @Test
    fun withReducedMotionTooTheTabSwitcherIsGoneAtOnce() {
        show(reducedMotion = true)
        tap(TAB_COUNT_TAG)
        assertGoneInAFrame()
    }

    @Test
    fun aTabSwitcherOnItsWayInIsGoneAtOnce() {
        show()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(TAB_COUNT_TAG).performClick()
        compose.mainClock.advanceTimeBy(150)
        compose.waitForIdle()
        assertTrue(exists(TAB_HERO_TAG))
        assertGoneInAFrame()
    }

    private fun assertGoneInAFrame() {
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { controller.openFromApp(LINK) }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        assertFalse(exists(TAB_SWITCHER_TAG))
        assertFalse(exists(TAB_HERO_TAG))
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertFalse(exists(TAB_SWITCHER_TAG))
        assertShowsLink()
    }

    @Test
    fun aSelectionOfTabsEndsWithTheSwitcher() {
        show()
        tap(TAB_COUNT_TAG)
        tap(TAB_SELECT_TAG)
        assertGivesWay(TAB_BULK_BAR_TAG)
        assertFalse(exists(TAB_SWITCHER_TAG))
        tap(TAB_COUNT_TAG)
        assertFalse("nothing is selected any more", exists(TAB_BULK_BAR_TAG))
    }

    @Test
    fun theSwitchersPrivateTabsGiveWay() {
        show()
        open("secret", isPrivate = true)
        tap(TAB_COUNT_TAG)
        assertGivesWay(TAB_SWITCHER_TAG)
        assertEquals(1, tabs.privateTabs.size)
    }

    @Test
    fun askingToClosePrivateTabsGivesWayAndClosesNone() {
        show()
        open("secret", isPrivate = true)
        open("hidden", isPrivate = true)
        tap(TAB_COUNT_TAG)
        tap(TAB_SEGMENT_PRIVATE_TAG)
        tap(TAB_CLOSE_ALL_TAG)
        assertGivesWay(TAB_CLOSE_PRIVATE_DIALOG_TAG)
        assertFalse(exists(TAB_SWITCHER_TAG))
        assertEquals(2, tabs.privateTabs.size)
    }

    @Test
    fun aGroupsNameGivesWay() {
        show()
        open("two")
        compose.runOnIdle { controller.groupTabs(tabs.normalTabs.map { it.id }, "Work", TabGroupColor.Teal) }
        tap(TAB_COUNT_TAG)
        tap(TAB_GROUP_EDIT_TAG)
        assertGivesWay(TAB_GROUP_DIALOG_TAG)
        assertFalse(exists(TAB_SWITCHER_TAG))
        assertEquals("Work", tabs.normalGroups.single().name)
    }

    @Test
    fun aTabClosedInTheSwitcherIsClosedForGood() {
        show()
        open("two")
        tap(TAB_COUNT_TAG)
        compose.onNodeWithContentDescription("Close two").performClick()
        compose.waitForIdle()
        assertEquals("until its undo is over", 2, tabs.normalTabs.size)
        assertGivesWay(TAB_SWITCHER_TAG)
        assertEquals(listOf("https://one.example/", LINK), tabs.normalTabs.map { it.url })
    }

    @Test
    fun aPageOnItsWayIntoTheSwitcherIsLetGoOf() {
        settings.current.value = BrowserSettings(gestures = BarGestures(swipeUp = SwipeUp.DragToTabs))
        show()
        compose.onNodeWithTag(BAR_TAG).performTouchInput {
            down(center)
            repeat(10) { moveBy(Offset(0f, -16.dp.toPx()), delayMillis = 40) }
        }
        compose.waitForIdle()
        assertGivesWay(TAB_HERO_TAG)

        // Whatever the finger still does.
        compose.onNodeWithTag(BAR_TAG).performTouchInput {
            moveBy(Offset(0f, -100.dp.toPx()), delayMillis = 40)
            up()
        }
        compose.waitForIdle()
        assertFalse(exists(TAB_SWITCHER_TAG))
        assertShowsLink()
    }

    @Test
    fun theMenuGivesWay() {
        show()
        tap(MENU_BUTTON_TAG)
        assertGivesWay(MENU_TAG)
    }

    @Test
    fun bookmarksGiveWay() {
        show()
        fromMenu(MENU_BOOKMARKS_TAG)
        assertGivesWay(BOOKMARKS_SHEET_TAG)
    }

    @Test
    fun historyGivesWay() {
        show()
        fromMenu(MENU_HISTORY_TAG)
        assertGivesWay(HISTORY_SHEET_TAG)
    }

    @Test
    fun downloadsGiveWay() {
        show()
        fromMenu(MENU_DOWNLOADS_TAG)
        assertGivesWay(DOWNLOADS_SHEET_TAG)
    }

    @Test
    fun siteSettingsGiveWay() {
        show()
        fromMenu(MENU_SITE_TAG)
        assertGivesWay(SITE_SHEET_TAG)
    }

    @Test
    fun aHeldLinksMenuGivesWay() {
        show()
        compose.runOnIdle {
            (controller.session.value as FakeEngineSession)
                .longPress(PageHold(PageLink("https://link.example/", "A link"), x = 200f, y = 400f))
        }
        compose.waitForIdle()
        assertGivesWay(LINK_MENU_TAG)
        assertNull(controller.linkMenu.value)
    }

    @Test
    fun aLinkPreviewGivesWay() {
        show()
        compose.runOnIdle { controller.peekAt("https://link.example/") }
        compose.waitForIdle()
        assertGivesWay(PEEK_WINDOW_TAG)
        assertNull(controller.peek.value)
    }

    @Test
    fun findInPageGivesWay() {
        show()
        fromMenu(MENU_FIND_TAG)
        assertGivesWay(FIND_FIELD_TAG)
    }

    @Test
    fun theAddressBeingTypedGivesWay() {
        show()
        tap(ADDRESS_TAG)
        assertGivesWay(ADDRESS_FIELD_TAG)
    }

    @Test
    fun aRefusedAddressChangesNothing() {
        show()
        tap(TAB_COUNT_TAG)
        tap(TAB_SELECT_TAG)
        compose.runOnIdle { assertNull(controller.openFromApp("file:///sdcard/page.html")) }
        compose.waitForIdle()
        assertTrue(exists(TAB_SWITCHER_TAG))
        assertTrue(exists(TAB_BULK_BAR_TAG))
        assertEquals(1, tabs.normalTabs.size)
    }

    private companion object {
        const val LINK = "https://shared.example/post"
    }
}
