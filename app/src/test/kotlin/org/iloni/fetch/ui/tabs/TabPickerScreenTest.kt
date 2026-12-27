package org.iloni.fetch.ui.tabs

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsNotEnabled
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
import org.iloni.fetch.browser.SplitPair
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.testing.testDownloadManager
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.ADDRESS_TAG
import org.iloni.fetch.ui.bar.BAR_TAG
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.bar.TAB_COUNT_TAG
import org.iloni.fetch.ui.browser.BrowserScreen
import org.iloni.fetch.ui.browser.MENU_SPLIT_TAG
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.iloni.fetch.ui.split.SPLIT_DIVIDER_TAG
import org.iloni.fetch.ui.split.SPLIT_FIRST_TAG
import org.iloni.fetch.ui.split.SPLIT_SECOND_TAG
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Choosing the tab that goes beside the page (spec: Split view): Split view in the menu, on the screen as a whole. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h892dp")
class TabPickerScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)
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
        val settings = FakeSettingsRepository()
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

    private fun openSplitView() {
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(MENU_SPLIT_TAG).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun assertOver(active: String) {
        compose.waitForIdle()
        assertFalse(exists(TAB_SWITCHER_TAG))
        assertFalse(exists(TAB_PICK_BAR_TAG))
        assertFalse(exists(TAB_HERO_TAG))
        assertTrue("the bar is back", exists(BAR_TAG))
        assertNull(tabs.split)
        assertEquals(active, tabs.activeTabId)
    }

    private fun assertNothingReloaded() =
        assertTrue(
            engine.sessions.filter { it.loadedUrls.isNotEmpty() }.all {
                !it.isClosed && it.loadedUrls.size == 1 && it.reloads == 0
            },
        )

    @Test
    fun thePageKeepsItsHalfAndTheOthersAreBelowIt() {
        show()
        val ids = openTabs("One", "Two", "Three")
        openSplitView()
        assertTrue(exists(TAB_PICK_BAR_TAG))
        assertNull("nothing has changed among the tabs", tabs.split)
        assertEquals(ids.last(), tabs.activeTabId)
        val page = bounds(TAB_PICK_PAGE_TAG)
        assertTrue("$page", page.height in 300f..500f)
        assertEquals("without the page's own", 2, cards().size)
        for (card in cards()) assertTrue("under the page", card.positionInRoot.y >= page.bottom - 1f)
        assertFalse(exists(SPLIT_DIVIDER_TAG))
    }

    @Test
    fun itsDockIsTheSwitchersWithOtherWordsOnIt() {
        show()
        openTabs("One", "Two")
        choose(TAB_COUNT_TAG)
        val pieces = listOf(TAB_SEGMENTS_TAG, TAB_NEW_TAG, TAB_DONE_TAG).map(::bounds)
        choose(TAB_DONE_TAG)
        openSplitView()
        assertEquals(pieces, listOf(TAB_SEGMENTS_TAG, TAB_NEW_TAG, TAB_PICK_CANCEL_TAG).map(::bounds))
        assertEquals("only the toggle's glass", bounds(TAB_SEGMENTS_TAG), bounds(TAB_DOCK_SHELL_TAG))
        val words = compose.onNodeWithText("Choose the other tab").fetchSemanticsNode().boundsInRoot
        assertTrue("$words", pieces.first().let { words.left >= it.left && words.right <= it.right })
        assertFalse("no other set to show", exists(TAB_SEGMENT_PRIVATE_TAG))
    }

    @Test
    fun theOneChosenGoesBesideItWithTheFocus() {
        show()
        val (one, _, three) = openTabs("One", "Two", "Three")
        openSplitView()
        val half = bounds(TAB_PICK_PAGE_TAG)
        card("One").performClick()
        compose.waitForIdle()
        assertEquals(SplitPair(three, one), tabs.split)
        assertEquals(one, tabs.activeTabId)
        assertFalse(exists(TAB_SWITCHER_TAG))
        val upper = bounds(SPLIT_FIRST_TAG)
        assertEquals("where it was", half.bottom, upper.bottom, 1f)
        assertTrue(upper.bottom < bounds(SPLIT_SECOND_TAG).top)
        assertTrue(exists(SPLIT_DIVIDER_TAG))
        assertNothingReloaded()
    }

    @Test
    fun aNewTabGoesThereReadyForItsAddress() {
        show()
        val (_, two) = openTabs("One", "Two")
        openSplitView()
        choose(TAB_NEW_TAG)
        assertEquals(3, tabs.tabs.size)
        assertEquals(two, tabs.split?.firstId)
        assertEquals(tabs.activeTabId, tabs.split?.secondId)
        assertFalse(exists(TAB_SWITCHER_TAG))
        assertFalse("the address is being edited", exists(ADDRESS_TAG))
    }

    @Test
    fun withNoOtherTabItIsANewOneAtOnce() {
        show()
        val (one) = openTabs("One")
        openSplitView()
        assertFalse(exists(TAB_PICK_BAR_TAG))
        assertEquals(2, tabs.tabs.size)
        assertEquals(one, tabs.split?.firstId)
        assertEquals(tabs.activeTabId, tabs.split?.secondId)
    }

    @Test
    fun cancelBackAndATapOnThePageLeaveEverythingAsItWas() {
        show()
        val (_, two) = openTabs("One", "Two")
        openSplitView()
        choose(TAB_PICK_CANCEL_TAG)
        assertOver(active = two)

        openSplitView()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        assertOver(active = two)

        openSplitView()
        choose(TAB_PICK_PAGE_TAG)
        assertOver(active = two)
        assertNothingReloaded()
    }

    @Test
    fun calledOffOnItsWayItGoesBackFromThere() {
        show()
        val (_, two) = openTabs("One", "Two")
        choose(MENU_BUTTON_TAG)
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(MENU_SPLIT_TAG).performScrollTo().performClick()
        repeat(10) { compose.mainClock.advanceTimeByFrame() }
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.mainClock.autoAdvance = true
        assertOver(active = two)
    }

    @Test
    fun aFoldMovesTheTwoHalves() {
        show()
        val (one, two) = openTabs("One", "Two")
        openSplitView()
        window = SIDEWAYS
        compose.waitForIdle()
        assertTrue(exists(TAB_PICK_BAR_TAG))
        card("One").performClick()
        compose.waitForIdle()
        assertEquals(SplitPair(two, one), tabs.split)
        assertNothingReloaded()
    }

    @Test
    fun aWindowThatLosesItsRoomEndsIt() {
        show()
        val (_, two) = openTabs("One", "Two")
        openSplitView()
        window = WindowGeometry(widthDp = 412f, heightDp = 440f)
        assertOver(active = two)
        assertNothingReloaded()
    }

    @Test
    fun whateverElseBecomesOfThePageEndsIt() {
        show()
        val (one, two) = openTabs("One", "Two")
        openSplitView()
        compose.runOnIdle { controller.selectTab(one) }
        assertOver(active = one)

        openSplitView()
        compose.runOnIdle { controller.closeTab(one) }
        assertOver(active = two)
    }

    @Test
    fun aLinkFromAnotherAppEndsIt() {
        show()
        openTabs("One", "Two")
        openSplitView()
        compose.runOnIdle { controller.openFromApp("https://app.example/") }
        compose.waitForIdle()
        assertOver(active = tabs.activeTabId!!)
        assertEquals("https://app.example/", tabs.activeTab?.url)
    }

    @Test
    fun withReducedMotionItIsAllThereAtOnce() {
        show(reducedMotion = true)
        val (one, two) = openTabs("One", "Two")
        openSplitView()
        assertTrue(bounds(TAB_PICK_PAGE_TAG).height in 300f..500f)
        choose(TAB_PICK_CANCEL_TAG)
        assertOver(active = two)
        openSplitView()
        card("One").performClick()
        compose.waitForIdle()
        assertEquals(SplitPair(two, one), tabs.split)
        assertFalse(exists(TAB_SWITCHER_TAG))
    }

    @Test
    fun onlyTheTabsOfItsOwnKindAreOffered() {
        show()
        openTabs("One", "Two")
        compose.runOnIdle {
            for (name in listOf("three", "four")) {
                controller.openTab("https://$name.example/", isPrivate = true)
                engine.session.finishLoading(title = name)
            }
        }
        compose.waitForIdle()
        openSplitView()
        assertEquals(1, cards().size)
        card("three").performClick()
        compose.waitForIdle()
        assertTrue(tabs.activeTab!!.isPrivate && tabs.pairedTab!!.isPrivate)
    }

    @Test
    fun assistiveTechnologyIsToldWhatEachThingDoes() {
        show()
        openTabs("One", "Two")
        openSplitView()
        val card = card("One").fetchSemanticsNode().config
        assertEquals("Open in split view", card[SemanticsActions.OnClick].label)
        assertNull(
            "nothing else to do with it",
            card.getOrNull(SemanticsActions.CustomActions)?.takeIf { it.isNotEmpty() },
        )
        val page = compose.onNodeWithTag(TAB_PICK_PAGE_TAG).fetchSemanticsNode().config
        assertEquals("Back to the full page", page[SemanticsProperties.ContentDescription].single())
    }

    @Test
    fun inASplitViewTheSameEndsIt() {
        show()
        val (one, two) = openTabs("One", "Two")
        compose.runOnIdle { controller.openPair(one, two) }
        compose.waitForIdle()
        openSplitView()
        assertOver(active = one)
    }

    @Test
    @Config(qualifiers = "w412dp-h440dp")
    fun aWindowWithoutRoomForTwoHasNoSplitView() {
        show(geometry = WindowGeometry(widthDp = 412f, heightDp = 440f))
        openTabs("One", "Two")
        choose(MENU_BUTTON_TAG)
        compose.onNodeWithTag(MENU_SPLIT_TAG).performScrollTo().assertIsNotEnabled()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun onALargeScreenTheTabShownLastGoesBesideIt() {
        show(geometry = TABLET)
        val (one, two, three) = openTabs("One", "Two", "Three")
        compose.runOnIdle { controller.selectTab(one) }
        compose.waitForIdle()
        openSplitView()
        assertFalse(exists(TAB_PICK_BAR_TAG))
        assertEquals(SplitPair(one, three), tabs.split)
        assertTrue(two !in listOf(tabs.split?.firstId, tabs.split?.secondId))
    }

    private companion object {
        val PHONE = WindowGeometry(widthDp = 412f, heightDp = 892f)
        val SIDEWAYS = WindowGeometry(widthDp = 892f, heightDp = 412f)
        val TABLET = WindowGeometry(widthDp = 1280f, heightDp = 800f)
    }
}
