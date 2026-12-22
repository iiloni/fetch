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
import org.iloni.fetch.core.data.tabs.TabGroupColor
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.keyboardMayLearn
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.ADDRESS_FIELD_TAG
import org.iloni.fetch.ui.bar.ADDRESS_TAG
import org.iloni.fetch.ui.bar.FIND_FIELD_TAG
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.bar.TAB_COUNT_TAG
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.LIBRARY_SEARCH_TAG
import org.iloni.fetch.ui.library.fakeLibrary
import org.iloni.fetch.ui.tabs.TAB_BULK_GROUP_TAG
import org.iloni.fetch.ui.tabs.TAB_GROUP_EDIT_TAG
import org.iloni.fetch.ui.tabs.TAB_GROUP_NAME_TAG
import org.iloni.fetch.ui.tabs.TAB_SEGMENT_PRIVATE_TAG
import org.iloni.fetch.ui.tabs.TAB_SELECT_ALL_TAG
import org.iloni.fetch.ui.tabs.TAB_SELECT_TAG
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The keyboard is asked not to learn from Fetch's own fields in private browsing, and only there. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class PrivateTypingScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)

    @After
    fun stopController() {
        scope.cancel()
    }

    /** A regular tab and a private one, each with a page. The private one is on screen. */
    private fun show() {
        val library = fakeLibrary()
        compose.setContent {
            FetchTheme {
                BrowserScreen(
                    controller = controller,
                    settings = FakeSettingsRepository(),
                    window = WindowGeometry(widthDp = 411f, heightDp = 914f),
                    shortcuts = FakeShortcutRepository(),
                    library = library,
                )
            }
        }
        compose.runOnIdle {
            controller.submit("https://regular.example/", "https://search.example/?q=%s")
            engine.session.finishLoading(title = "Regular")
            controller.openTab("https://private.example/", isPrivate = true)
            engine.session.finishLoading(title = "Private")
        }
        compose.waitForIdle()
    }

    private val tabs get() = controller.tabs.value

    private fun tap(tag: String) = compose.onNodeWithTag(tag).performClick()

    private fun back() {
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    /** Runs [check] with a private tab on screen, a regular one and the private one again. */
    private fun inEachMode(check: (isPrivate: Boolean) -> Unit) {
        for (isPrivate in listOf(true, false, true)) {
            compose.runOnIdle {
                controller.selectTab((if (isPrivate) tabs.privateTabs else tabs.normalTabs).first().id)
            }
            compose.waitForIdle()
            assertEquals(isPrivate, tabs.isPrivate)
            check(isPrivate)
        }
    }

    @Test
    fun theAddressFollowsTheTabsMode() {
        show()
        inEachMode { isPrivate ->
            tap(ADDRESS_TAG)
            compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertExists()
            assertEquals(!isPrivate, compose.keyboardMayLearn())
            back()
        }
    }

    @Test
    fun aNewPrivateTabOpensWithAPrivateField() {
        show()
        compose.runOnIdle { controller.selectTab(tabs.normalTabs.first().id) }
        tap(MENU_BUTTON_TAG)
        tap(MENU_NEW_PRIVATE_TAB_TAG)
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertExists()
        assertFalse(compose.keyboardMayLearn())
    }

    @Test
    fun findInPageFollowsTheTabsMode() {
        show()
        inEachMode { isPrivate ->
            tap(MENU_BUTTON_TAG)
            tap(MENU_FIND_TAG)
            compose.onNodeWithTag(FIND_FIELD_TAG).assertExists()
            assertEquals(!isPrivate, compose.keyboardMayLearn())
            back()
        }
    }

    @Test
    fun theLibrarysSearchFollowsTheTabsMode() {
        show()
        for (sheet in listOf(MENU_BOOKMARKS_TAG, MENU_HISTORY_TAG)) {
            inEachMode { isPrivate ->
                tap(MENU_BUTTON_TAG)
                tap(sheet)
                tap(LIBRARY_SEARCH_TAG)
                assertEquals(sheet, !isPrivate, compose.keyboardMayLearn())
                back()
            }
        }
    }

    /** By the tabs it is for: the switcher shows either set, whichever has the active tab. */
    @Test
    fun aNewGroupsNameFollowsTheSetShowing() {
        show()
        compose.runOnIdle { controller.selectTab(tabs.normalTabs.first().id) }
        tap(TAB_COUNT_TAG)
        tap(TAB_SELECT_TAG)
        tap(TAB_SELECT_ALL_TAG)
        tap(TAB_BULK_GROUP_TAG)
        compose.onNodeWithTag(TAB_GROUP_NAME_TAG).performClick()
        assertTrue(compose.keyboardMayLearn())
    }

    @Test
    fun aNewPrivateGroupsNameIsPrivateBesideARegularTab() {
        show()
        compose.runOnIdle { controller.selectTab(tabs.normalTabs.first().id) }
        tap(TAB_COUNT_TAG)
        tap(TAB_SEGMENT_PRIVATE_TAG)
        tap(TAB_SELECT_TAG)
        tap(TAB_SELECT_ALL_TAG)
        tap(TAB_BULK_GROUP_TAG)
        compose.onNodeWithTag(TAB_GROUP_NAME_TAG).performClick()
        assertFalse(tabs.isPrivate)
        assertFalse(compose.keyboardMayLearn())
    }

    @Test
    fun aPrivateGroupsNameIsPrivateBesideARegularTab() {
        show()
        compose.runOnIdle {
            controller.groupTabs(tabs.privateTabs.map { it.id }, "Trip", TabGroupColor.Teal)
            controller.selectTab(tabs.normalTabs.first().id)
        }
        tap(TAB_COUNT_TAG)
        tap(TAB_SEGMENT_PRIVATE_TAG)
        tap(TAB_GROUP_EDIT_TAG)
        tap(TAB_GROUP_NAME_TAG)
        assertFalse(tabs.isPrivate)
        assertFalse(compose.keyboardMayLearn())
    }

    @Test
    fun aRegularGroupsNameIsNot() {
        show()
        compose.runOnIdle {
            controller.groupTabs(tabs.normalTabs.map { it.id }, "Work", TabGroupColor.Teal)
            controller.selectTab(tabs.normalTabs.first().id)
        }
        tap(TAB_COUNT_TAG)
        tap(TAB_GROUP_EDIT_TAG)
        tap(TAB_GROUP_NAME_TAG)
        assertTrue(compose.keyboardMayLearn())
    }
}
