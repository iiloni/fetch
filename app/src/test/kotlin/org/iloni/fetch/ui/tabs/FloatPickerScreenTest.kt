package org.iloni.fetch.ui.tabs

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.browser.FloatingTab
import org.iloni.fetch.browser.ScreenSide
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.FloatedPageChoice
import org.iloni.fetch.core.data.settings.FloatingSide
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.testing.testDownloadManager
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.bar.TAB_COUNT_TAG
import org.iloni.fetch.ui.browser.BrowserScreen
import org.iloni.fetch.ui.browser.FLOATING_PAGE_TAG
import org.iloni.fetch.ui.browser.MENU_FLOATING_TAG
import org.iloni.fetch.ui.floating.FLOATING_ROW_TAG
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Choosing the tab that a page is to float over on a phone (spec: Floating tabs), on the screen as a whole. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h892dp")
class FloatPickerScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)
    private val settings = FakeSettingsRepository()
    private var window by mutableStateOf(PHONE)

    @After
    fun stopController() {
        scope.cancel()
    }

    private val tabs get() = controller.tabs.value

    private fun show(
        geometry: WindowGeometry = PHONE,
        reducedMotion: Boolean = false,
    ) {
        window = geometry
        val shortcuts = FakeShortcutRepository()
        val library = fakeLibrary()
        val downloads = testDownloadManager(scope)
        compose.setContent {
            FetchTheme(reducedMotion = reducedMotion) {
                BrowserScreen(
                    controller = controller,
                    settings = settings,
                    window = window,
                    shortcuts = shortcuts,
                    library = library,
                    downloads = downloads,
                )
            }
        }
    }

    /** Regular tabs with a page each, the last of them on screen. */
    private fun openTabs(vararg titles: String): List<String> {
        val ids = mutableListOf<String>()
        compose.runOnIdle {
            titles.forEach { title ->
                controller.openTab("https://${title.lowercase()}.example/")
                engine.session.finishLoading(title = title)
                ids += tabs.activeTabId!!
            }
            tabs.tabs.filter { it.id !in ids }.forEach { controller.closeTab(it.id) }
        }
        compose.waitForIdle()
        return ids
    }

    private fun bounds(tag: String) =
        compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun exists(tag: String) =
        compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun choose(tag: String) {
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
    }

    private fun card(title: String) = compose.onNode(hasText(title) and hasTestTag(TAB_CARD_TAG))

    private fun cards() = compose.onAllNodesWithTag(TAB_CARD_TAG).fetchSemanticsNodes()

    private fun float() {
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(MENU_FLOATING_TAG).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun assertNothingReloaded() =
        assertTrue(
            engine.sessions.filter { it.loadedUrls.isNotEmpty() }.all {
                !it.isClosed && it.loadedUrls.size == 1 && it.reloads == 0
            },
        )

    @Test
    fun thePageStandsWhereItsWindowWillBeWithTheOthersBelowIt() {
        show()
        val ids = openTabs("One", "Two", "Three")
        float()
        compose.onNodeWithText("Choose a tab to show here").fetchSemanticsNode()
        assertNull("nothing has changed among the tabs", tabs.floating)
        assertEquals(ids.last(), tabs.activeTabId)
        val page = bounds(TAB_PICK_PAGE_TAG)
        assertEquals("without the page's own", 2, cards().size)
        for (card in cards()) assertTrue("under the page", card.positionInRoot.y >= page.bottom - 1f)
        assertFalse("nothing to park over yet", exists(FLOATING_ROW_TAG))

        card("One").performClick()
        compose.waitForIdle()
        val (row, window) = bounds(FLOATING_ROW_TAG) to bounds(FLOATING_PAGE_TAG)
        assertEquals("it stays where it was", page.top, window.top, 1f)
        assertEquals(page.left, window.left, 1f)
        assertEquals("the row at its foot", page.bottom, row.bottom, 1f)
    }

    @Test
    fun itFloatsAtTheRememberedSideOnceTheTabBehindItIsChosen() {
        settings.current.value = settings.current.value.copy(floatingSide = FloatingSide.Right)
        show()
        openTabs("One", "Two", "Three")
        float()
        card("One").performClick()
        compose.waitForIdle()
        assertEquals(ScreenSide.Right, tabs.floating?.side)
    }

    @Test
    fun theOneChosenComesUpBehindItWithTheFocus() {
        show()
        val (one, _, three) = openTabs("One", "Two", "Three")
        float()
        card("One").performClick()
        compose.waitForIdle()
        assertEquals(FloatingTab(three, ScreenSide.Left, hasFocus = false), tabs.floating)
        assertEquals(one, tabs.stageTabId)
        assertEquals(one, tabs.activeTabId)
        assertFalse(exists(TAB_SWITCHER_TAG))
        assertNothingReloaded()
    }

    @Test
    fun aNewTabComesUpBehindItToo() {
        show()
        val (_, two) = openTabs("One", "Two")
        float()
        choose(TAB_NEW_TAG)
        assertEquals(3, tabs.tabs.size)
        assertEquals(two, tabs.floating?.tabId)
        assertTrue(tabs.stageTab!!.isBlank)
        assertEquals(tabs.stageTabId, tabs.activeTabId)
        assertFalse(exists(TAB_SWITCHER_TAG))
        assertTrue("the window stays in sight", exists(FLOATING_ROW_TAG))
    }

    @Test
    fun withNoOtherTabItFloatsOverANewOneAtOnce() {
        show()
        val (one) = openTabs("One")
        float()
        assertFalse(exists(TAB_PICK_BAR_TAG))
        assertEquals(2, tabs.tabs.size)
        assertEquals(one, tabs.floating?.tabId)
    }

    @Test
    fun cancelBackAndATapOnThePageLeaveEverythingAsItWas() {
        show()
        val (_, two) = openTabs("One", "Two")
        for (end in listOf({ choose(TAB_PICK_CANCEL_TAG) }, ::back, { choose(TAB_PICK_PAGE_TAG) })) {
            float()
            assertTrue(exists(TAB_PICK_BAR_TAG))
            end()
            assertFalse(exists(TAB_SWITCHER_TAG))
            assertNull(tabs.floating)
            assertEquals(two, tabs.activeTabId)
        }
        assertNothingReloaded()
    }

    @Test
    fun theFloatingTabCanBeChosenAndLeavesItsWindow() {
        show()
        val (one, _, three) = openTabs("One", "Two", "Three")
        compose.runOnIdle {
            controller.floatTab(one, ScreenSide.Left)
            controller.selectTab(three)
            controller.parkFloating()
        }
        compose.waitForIdle()
        // The menu would bring the parked one back.
        choose(TAB_COUNT_TAG)
        floatCard("Three")
        assertTrue("whatever way it is floated", exists(TAB_PICK_BAR_TAG))
        card("One").performClick()
        compose.waitForIdle()
        assertEquals(three, tabs.floating?.tabId)
        assertEquals(one, tabs.stageTabId)
        assertFalse(exists(TAB_SWITCHER_TAG))
    }

    @Test
    fun aTabFromTheBackgroundHasAPageToFloatOver() {
        show()
        val (one, two) = openTabs("One", "Two")
        choose(TAB_COUNT_TAG)
        floatCard("One")
        assertFalse(exists(TAB_PICK_BAR_TAG))
        assertEquals(one, tabs.floating?.tabId)
        assertEquals(two, tabs.stageTabId)
    }

    @Test
    fun soDoesAPane() {
        show()
        val (one, two) = openTabs("One", "Two")
        compose.runOnIdle { controller.openPair(one, two) }
        compose.waitForIdle()
        float()
        assertFalse(exists(TAB_PICK_BAR_TAG))
        assertEquals(one, tabs.floating?.tabId)
        assertEquals(two, tabs.stageTabId)
    }

    @Test
    fun withShowTheLastTabItIsThereAtOnceAndTheWindowKeepsTheFocus() {
        settings.current.value = BrowserSettings(floatedPage = FloatedPageChoice.LastTab)
        show()
        val (one, _, three) = openTabs("One", "Two", "Three")
        compose.runOnIdle {
            controller.selectTab(one)
            controller.selectTab(three)
        }
        compose.waitForIdle()
        float()
        assertFalse(exists(TAB_PICK_BAR_TAG))
        assertEquals(three, tabs.activeTabId)
        assertEquals(three, tabs.floating?.tabId)
        assertEquals(one, tabs.stageTabId)
    }

    @Test
    fun aTurnMovesThePageToTheSideAndTheCardsBesideIt() {
        show()
        val (one, two) = openTabs("One", "Two")
        float()
        window = SIDEWAYS
        compose.waitForIdle()
        assertTrue(exists(TAB_PICK_BAR_TAG))
        card("One").performClick()
        compose.waitForIdle()
        assertEquals(two, tabs.floating?.tabId)
        assertEquals(one, tabs.stageTabId)
        assertNothingReloaded()
    }

    @Test
    @Config(qualifiers = "w892dp-h412dp")
    fun onItsSideTheCardsAreRightOfThePage() {
        show(geometry = SIDEWAYS)
        val (one) = openTabs("One", "Two")
        float()
        val page = bounds(TAB_PICK_PAGE_TAG)
        assertTrue("$page", page.width in 300f..500f)
        for (card in cards()) assertTrue("beside the page", card.positionInRoot.x >= page.right - 1f)
        card("One").performClick()
        compose.waitForIdle()
        assertEquals(one, tabs.stageTabId)
        assertEquals("it stays where it was", page.left, bounds(FLOATING_PAGE_TAG).left, 1f)
        assertEquals(page.right, bounds(FLOATING_PAGE_TAG).right, 1f)
    }

    @Test
    fun whateverElseBecomesOfThePageEndsIt() {
        show()
        val (one, two) = openTabs("One", "Two")
        float()
        compose.runOnIdle { controller.closeTab(two) }
        compose.waitForIdle()
        assertFalse(exists(TAB_SWITCHER_TAG))
        assertEquals(one, tabs.activeTabId)
        assertNull(tabs.floating)
    }

    @Test
    fun withReducedMotionItIsAllThereAtOnce() {
        show(reducedMotion = true)
        val (one, two) = openTabs("One", "Two")
        float()
        assertTrue(bounds(TAB_PICK_PAGE_TAG).height in 200f..500f)
        choose(TAB_PICK_CANCEL_TAG)
        assertFalse(exists(TAB_SWITCHER_TAG))
        float()
        card("One").performClick()
        compose.waitForIdle()
        assertEquals(two, tabs.floating?.tabId)
        assertEquals(one, tabs.stageTabId)
        assertFalse(exists(TAB_SWITCHER_TAG))
    }

    @Test
    fun aPrivatePageIsOfferedPrivateTabsAlone() {
        show()
        openTabs("One", "Two")
        compose.runOnIdle {
            for (name in listOf("three", "four")) {
                controller.openTab("https://$name.example/", isPrivate = true)
                engine.session.finishLoading(title = name)
            }
        }
        compose.waitForIdle()
        float()
        assertEquals(1, cards().size)
        card("three").performClick()
        compose.waitForIdle()
        assertTrue(tabs.activeTab!!.isPrivate && tabs.find(tabs.floating!!.tabId)!!.isPrivate)
        assertNull(tabs.normalFloating)
    }

    @Test
    fun assistiveTechnologyIsToldWhatEachThingDoes() {
        show()
        openTabs("One", "Two")
        float()
        val card = card("One").fetchSemanticsNode().config
        assertEquals("Show behind the floating window", card[SemanticsActions.OnClick].label)
        val page = compose.onNodeWithTag(TAB_PICK_PAGE_TAG).fetchSemanticsNode().config
        assertEquals("Back to the full page", page[SemanticsProperties.ContentDescription].single())
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun onALargeScreenTheTabShownLastIsBehindIt() {
        show(geometry = TABLET)
        val (one, _, three) = openTabs("One", "Two", "Three")
        compose.runOnIdle { controller.selectTab(one) }
        compose.waitForIdle()
        float()
        assertFalse(exists(TAB_PICK_BAR_TAG))
        assertEquals(one, tabs.floating?.tabId)
        assertEquals(three, tabs.stageTabId)
    }

    /** As TalkBack's action on a card. */
    private fun floatCard(title: String) {
        val actions = card(title).fetchSemanticsNode().config[SemanticsActions.CustomActions]
        compose.runOnIdle { actions.single { it.label == "Open in floating window" }.action() }
        compose.waitForIdle()
    }

    private companion object {
        val PHONE = WindowGeometry(widthDp = 412f, heightDp = 892f)
        val SIDEWAYS = WindowGeometry(widthDp = 892f, heightDp = 412f)
        val TABLET = WindowGeometry(widthDp = 1280f, heightDp = 800f)
    }
}
