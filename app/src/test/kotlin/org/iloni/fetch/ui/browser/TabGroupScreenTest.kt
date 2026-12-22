package org.iloni.fetch.ui.browser

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.core.data.tabs.TabGroupColor
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.testing.BackGestures
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.TAB_CHIP_TAG
import org.iloni.fetch.ui.bar.TAB_COUNT_TAG
import org.iloni.fetch.ui.bar.TAB_STRIP_GROUP_TAG
import org.iloni.fetch.ui.library.FakeBookmarkRepository
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.iloni.fetch.ui.tabs.TAB_BULK_BAR_TAG
import org.iloni.fetch.ui.tabs.TAB_BULK_BOOKMARK_TAG
import org.iloni.fetch.ui.tabs.TAB_CARD_TAG
import org.iloni.fetch.ui.tabs.TAB_DOCK_TAG
import org.iloni.fetch.ui.tabs.TAB_GROUP_DIALOG_TAG
import org.iloni.fetch.ui.tabs.TAB_GROUP_EDIT_TAG
import org.iloni.fetch.ui.tabs.TAB_GROUP_HEADER_TAG
import org.iloni.fetch.ui.tabs.TAB_GROUP_NAME_TAG
import org.iloni.fetch.ui.tabs.TAB_GROUP_SAVE_TAG
import org.iloni.fetch.ui.tabs.TAB_GROUP_UNGROUP_TAG
import org.iloni.fetch.ui.tabs.TAB_SELECT_ALL_TAG
import org.iloni.fetch.ui.tabs.TAB_SELECT_TAG
import org.iloni.fetch.ui.tabs.TAB_SWITCHER_TAG
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Tab groups and the switcher's selection on the whole screen, in both tiers. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class TabGroupScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val back = BackGestures(compose)
    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)
    private val bookmarks = FakeBookmarkRepository()

    @After
    fun stopController() {
        scope.cancel()
    }

    /** Three tabs, One and Two in Work and Three on screen. Returns the group. */
    private fun show(window: WindowGeometry = PHONE): String {
        val library = fakeLibrary(bookmarks = bookmarks)
        compose.setContent {
            FetchTheme {
                BrowserScreen(
                    controller = controller,
                    settings = FakeSettingsRepository(),
                    window = window,
                    shortcuts = FakeShortcutRepository(),
                    library = library,
                )
            }
        }
        var group = ""
        compose.runOnIdle {
            controller.submit("https://one.example/", "https://search.example/?q=%s")
            engine.session.finishLoading(title = "One")
            for (name in listOf("Two", "Three")) {
                controller.openTab("https://${name.lowercase()}.example/")
                engine.session.finishLoading(title = name)
            }
            group = controller.groupTabs(tabs.normalTabs.take(2).map { it.id }, "Work", TabGroupColor.Teal)!!
        }
        compose.waitForIdle()
        return group
    }

    private val tabs get() = controller.tabs.value

    private fun tap(tag: String) = compose.onNodeWithTag(tag).performClick()

    @Test
    fun backLeavesTheSelectionBeforeTheSwitcher() {
        show()
        tap(TAB_COUNT_TAG)
        tap(TAB_SELECT_TAG)
        compose.onNodeWithTag(TAB_BULK_BAR_TAG).assertIsDisplayed()

        back.swipe(0.5f)
        back.commit()
        compose.waitForIdle()
        compose.onNodeWithTag(TAB_BULK_BAR_TAG).assertDoesNotExist()
        compose.onNodeWithTag(TAB_DOCK_TAG).assertIsDisplayed()

        back.commit()
        compose.waitForIdle()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertDoesNotExist()
    }

    @Test
    fun aBackGestureCalledOffKeepsTheSelection() {
        show()
        tap(TAB_COUNT_TAG)
        tap(TAB_SELECT_TAG)
        back.swipe(0.5f)
        back.cancel()
        compose.waitForIdle()
        compose.onNodeWithTag(TAB_BULK_BAR_TAG).assertIsDisplayed()
    }

    @Test
    fun aGroupIsRenamedAndUngroupedFromTheSwitcher() {
        val group = show()
        tap(TAB_COUNT_TAG)
        tap(TAB_GROUP_EDIT_TAG)
        compose.onNodeWithTag(TAB_GROUP_NAME_TAG).performTextReplacement("Trip")
        tap(TAB_GROUP_SAVE_TAG)
        compose.waitForIdle()
        compose.onNodeWithTag(TAB_GROUP_DIALOG_TAG).assertDoesNotExist()
        assertEquals("Trip", tabs.findGroup(group)!!.name)
        compose.onNodeWithText("Trip").assertIsDisplayed()

        tap(TAB_GROUP_EDIT_TAG)
        tap(TAB_GROUP_UNGROUP_TAG)
        compose.waitForIdle()
        compose.onNodeWithTag(TAB_GROUP_HEADER_TAG).assertDoesNotExist()
        compose.onAllNodesWithTag(TAB_CARD_TAG).assertCountEquals(3)
        assertEquals(3, tabs.normalTabs.size)
    }

    @Test
    fun chosenPagesAreBookmarkedOnceEach() {
        show()
        compose.runOnIdle { controller.openTab() }
        compose.runOnIdle { controller.openTab("https://one.example/", select = false) }
        tap(TAB_COUNT_TAG)
        repeat(2) {
            tap(TAB_SELECT_TAG)
            tap(TAB_SELECT_ALL_TAG)
            tap(TAB_BULK_BOOKMARK_TAG)
            compose.waitForIdle()
            // A new tab has nothing to bookmark, and nothing is bookmarked twice.
            assertEquals(
                listOf("https://one.example/", "https://two.example/", "https://three.example/"),
                bookmarks.state.value.map { it.url },
            )
        }
        assertEquals(
            listOf("One", "Two", "Three"),
            bookmarks.state.value.map { it.title },
        )
    }

    // The Expanded tier's strip

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun aTapOnTheStripsLabelFoldsItsChipsAway() {
        val group = show(TABLET)
        compose.onAllNodesWithTag(TAB_CHIP_TAG).assertCountEquals(3)
        assertEquals("In group Work", chipState("One"))

        tap(TAB_STRIP_GROUP_TAG)
        compose.waitForIdle()
        assertTrue(tabs.findGroup(group)!!.isCollapsed)
        compose.onAllNodesWithTag(TAB_CHIP_TAG).assertCountEquals(1)
        compose.onNodeWithTag(TAB_STRIP_GROUP_TAG).assertIsDisplayed()

        // A tab of it that comes on screen shows.
        compose.runOnIdle { controller.selectTab(tabs.normalTabs.first().id) }
        compose.onAllNodesWithTag(TAB_CHIP_TAG).assertCountEquals(2)
        tap(TAB_STRIP_GROUP_TAG)
        compose.waitForIdle()
        compose.onAllNodesWithTag(TAB_CHIP_TAG).assertCountEquals(3)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun holdingTheStripsLabelOpensItsNameAndColor() {
        val group = show(TABLET)
        compose.onNodeWithTag(TAB_STRIP_GROUP_TAG).performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithTag(TAB_GROUP_NAME_TAG).performTextReplacement("Trip")
        tap(TAB_GROUP_SAVE_TAG)
        compose.waitForIdle()
        assertEquals("Trip", tabs.findGroup(group)!!.name)
        assertEquals("the tap that held it folded nothing", false, tabs.findGroup(group)!!.isCollapsed)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun aSwipeUpOnALabelStillOpensTheSwitcherWithTheSameGroups() {
        show(TABLET)
        compose.onNodeWithTag(TAB_STRIP_GROUP_TAG).performTouchInput { swipeUp(endY = top - height * 4) }
        compose.waitForIdle()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertIsDisplayed()
        compose.onNodeWithTag(TAB_GROUP_HEADER_TAG).assertIsDisplayed()
    }

    private fun chipState(title: String): String? =
        compose
            .onNode(hasText(title) and hasTestTag(TAB_CHIP_TAG))
            .fetchSemanticsNode()
            .config
            .getOrElseNullable(SemanticsProperties.StateDescription) { null }

    private companion object {
        val PHONE = WindowGeometry(widthDp = 411f, heightDp = 914f)
        val TABLET = WindowGeometry(widthDp = 1280f, heightDp = 800f)
    }
}
