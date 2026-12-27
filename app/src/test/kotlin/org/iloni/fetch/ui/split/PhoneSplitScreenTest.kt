package org.iloni.fetch.ui.split

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.browser.ScreenSide
import org.iloni.fetch.browser.SplitPair
import org.iloni.fetch.browser.SplitSlot
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.ENGINE_SURFACE_TAG
import org.iloni.fetch.core.engine.PageHold
import org.iloni.fetch.core.engine.PageLink
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.testing.testDownloadManager
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.ADDRESS_TAG
import org.iloni.fetch.ui.bar.BAR_TAG
import org.iloni.fetch.ui.bar.TAB_COUNT_TAG
import org.iloni.fetch.ui.browser.BrowserScreen
import org.iloni.fetch.ui.browser.NEW_TAB_TAG
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.iloni.fetch.ui.peek.LINK_PEEK_TAG
import org.iloni.fetch.ui.peek.LINK_SPLIT_TAG
import org.iloni.fetch.ui.peek.PEEK_FLOAT_TAG
import org.iloni.fetch.ui.tabs.TAB_BULK_SPLIT_TAG
import org.iloni.fetch.ui.tabs.TAB_CARD_TAG
import org.iloni.fetch.ui.tabs.TAB_HERO_TAG
import org.iloni.fetch.ui.tabs.TAB_SWITCHER_TAG
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.math.abs

/** The split view on a phone held upright (spec: Split view): one page above the other, over the bar. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h892dp")
class PhoneSplitScreenTest {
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

    private fun show() {
        compose.setContent {
            FetchTheme {
                BrowserScreen(
                    controller = controller,
                    settings = FakeSettingsRepository(),
                    window = window,
                    shortcuts = FakeShortcutRepository(),
                    library = fakeLibrary(),
                    downloads = testDownloadManager(scope),
                )
            }
        }
    }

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

    /** One above Two, with the focus in One. */
    private fun openSplit(): List<String> {
        val ids = openTabs("One", "Two")
        compose.runOnIdle { controller.openPair(ids[0], ids[1]) }
        compose.waitForIdle()
        return ids
    }

    private fun session(title: String) = engine.sessions.last { it.state.value.title == title }

    private fun bounds(tag: String) =
        compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun exists(tag: String) =
        compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun choose(tag: String) {
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
    }

    private fun TouchInjectionScope.dragBy(y: Float) {
        down(center)
        repeat(STEPS) { moveBy(Offset(0f, y / STEPS)) }
        advanceEventTime(200)
        up()
    }

    private fun assertNothingReloaded() =
        assertTrue(
            engine.sessions.filter { it.loadedUrls.isNotEmpty() }.all {
                !it.isClosed && it.loadedUrls.size == 1 && it.reloads == 0 && it.desktopReloads == 0
            },
        )

    @Test
    fun evenPanesShowTheSameOfEachPageAboveTheBar() {
        show()
        openSplit()
        val upper = bounds(SPLIT_FIRST_TAG)
        val lower = bounds(SPLIT_SECOND_TAG)
        assertTrue("$upper $lower", upper.bottom < lower.top)
        assertEquals("as wide as each other", upper.width, lower.width, 1f)
        val bar = bounds(BAR_TAG)
        assertTrue("under the bar to the window's foot: $lower", lower.bottom > bar.bottom)
        val inSight = bar.top - lower.top
        assertTrue("${upper.height} and $inSight", abs(upper.height - inSight) <= BAR_MARGIN_PX + 1f)
        compose.onNodeWithTag(SPLIT_DIVIDER_TAG).assertIsDisplayed()
        assertNothingReloaded()
    }

    @Test
    fun onlyTheLowerPageLeavesRoomForTheBar() {
        show()
        openSplit()
        assertEquals(0, session("One").dynamicToolbarMaxHeight)
        assertTrue(session("Two").dynamicToolbarMaxHeight > 0)
        assertTrue(session("Two").visibleToolbarHeight > 0)

        compose.runOnIdle { controller.swapSplit() }
        compose.waitForIdle()
        assertTrue(session("One").dynamicToolbarMaxHeight > 0)
        assertEquals(0, session("Two").dynamicToolbarMaxHeight)

        compose.runOnIdle { controller.exitSplit() }
        compose.waitForIdle()
        assertTrue(session("One").dynamicToolbarMaxHeight > 0)
    }

    @Test
    fun touchingAPaneGivesItTheFocusAndTheBarFollows() {
        show()
        val (one, two) = openSplit()
        assertEquals(one, tabs.activeTabId)
        compose.onNodeWithTag(SPLIT_SECOND_TAG, useUnmergedTree = true).performTouchInput {
            click(Offset(center.x, 150f))
        }
        compose.waitForIdle()
        assertEquals(two, tabs.activeTabId)
        compose.onNodeWithTag(ADDRESS_TAG).assertTextContains("two.example", substring = true)
        assertEquals(SplitPair(one, two), tabs.split)
    }

    @Test
    fun theDividerResizesBothPanesAndKeepsTheirLeastHeight() {
        show()
        openSplit()
        val before = bounds(SPLIT_FIRST_TAG)
        compose.onNodeWithTag(SPLIT_DIVIDER_TAG).performTouchInput { dragBy(80f) }
        compose.waitForIdle()
        assertEquals(before.height + 80f, bounds(SPLIT_FIRST_TAG).height, 20f)
        assertTrue(bounds(SPLIT_FIRST_TAG).bottom < bounds(SPLIT_SECOND_TAG).top)

        compose.onNodeWithTag(SPLIT_DIVIDER_TAG).performTouchInput { dragBy(-330f) }
        compose.waitForIdle()
        assertNotNull(tabs.split)
        assertEquals("no lower than a page needs", 180f, bounds(SPLIT_FIRST_TAG).height, 2f)
    }

    @Test
    fun theDividerPushedOverAnEdgeLeavesTheOtherPane() {
        show()
        val (one, two) = openSplit()
        compose.onNodeWithTag(SPLIT_DIVIDER_TAG).performTouchInput { dragBy(-360f) }
        compose.waitForIdle()
        assertNull(tabs.split)
        assertEquals(two, tabs.activeTabId)
        assertNotNull(tabs.find(one))

        compose.runOnIdle { controller.openPair(one, two) }
        compose.waitForIdle()
        compose.onNodeWithTag(SPLIT_DIVIDER_TAG).performTouchInput { dragBy(440f) }
        compose.waitForIdle()
        assertNull("over the lower edge, behind the bar", tabs.split)
        assertEquals(one, tabs.activeTabId)
        assertNothingReloaded()
    }

    @Test
    fun theHandleOpensLyingDownIntoSwapAndExit() {
        show()
        val (one, two) = openSplit()
        choose(SPLIT_DIVIDER_TAG)
        val menu = bounds(SPLIT_MENU_TAG)
        assertTrue("lying down: $menu", menu.width > menu.height)
        assertEquals(bounds(SPLIT_SWAP_TAG).center.y, bounds(SPLIT_EXIT_TAG).center.y, 1f)

        choose(SPLIT_SWAP_TAG)
        assertEquals(SplitPair(two, one), tabs.split)
        assertEquals("the focus goes along", one, tabs.activeTabId)

        choose(SPLIT_DIVIDER_TAG)
        choose(SPLIT_EXIT_TAG)
        assertNull(tabs.split)
        assertEquals(one, tabs.activeTabId)
        assertFalse(exists(SPLIT_DIVIDER_TAG))
        assertNothingReloaded()
    }

    @Test
    fun theHandleFloatsTheFocusedPaneOverTheOther() {
        show()
        val (one, two) = openSplit()
        choose(SPLIT_DIVIDER_TAG)
        choose(SPLIT_FLOAT_TAG)
        assertNull(tabs.split)
        assertEquals(one, tabs.floating?.tabId)
        assertEquals("the upper pane is the left one unfolded", ScreenSide.Left, tabs.floating?.side)
        assertEquals(two, tabs.stageTabId)
        assertNothingReloaded()
    }

    @Test
    fun aButtonHeldShowsItsNameOverThePill() {
        show()
        openSplit()
        choose(SPLIT_DIVIDER_TAG)
        val menu = bounds(SPLIT_MENU_TAG)
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(SPLIT_SWAP_TAG).performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(1_500)
        compose.onNodeWithTag(SPLIT_TOOLTIP_TAG).assertTextEquals("Swap panes")
        assertTrue(bounds(SPLIT_TOOLTIP_TAG).bottom <= menu.top)
    }

    @Test
    fun assistiveTechnologyResizesAndSwaps() {
        show()
        val (one, _) = openSplit()
        val divider = compose.onNodeWithTag(SPLIT_DIVIDER_TAG)
        val state = divider.fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        assertEquals("Upper pane 50 percent", state)
        divider.performSemanticsAction(SemanticsActions.SetProgress) { it(0.99f) }
        compose.waitForIdle()
        assertTrue("${tabs.split}", tabs.split!!.ratio in 0.7f..0.8f)
        val actions = divider.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        compose.runOnIdle { actions.single { it.label == "Swap panes" }.action() }
        assertEquals(one, tabs.split?.secondId)
    }

    @Test
    fun aLinkOpensBelowThePageItIsIn() {
        show()
        val (one) = openTabs("One")
        hold()
        choose(LINK_SPLIT_TAG)
        assertEquals(one, tabs.split?.firstId)
        assertEquals(LINK, tabs.pairedTab?.url)
        assertEquals("the page keeps the focus", one, tabs.activeTabId)
        assertTrue(bounds(SPLIT_FIRST_TAG).bottom < bounds(SPLIT_SECOND_TAG).top)
    }

    @Test
    fun aPreviewOpensBelowThePageItIsOver() {
        show()
        val (one) = openTabs("One")
        hold()
        choose(LINK_PEEK_TAG)
        val preview = engine.session
        compose.onNodeWithTag(PEEK_FLOAT_TAG).performTouchInput { longClick() }
        compose.waitForIdle()
        assertEquals(one, tabs.split?.firstId)
        assertEquals(LINK, tabs.pairedTab?.url)
        assertEquals("live, and as it was", 1, preview.loadedUrls.size)
    }

    private fun hold() {
        val hold = PageHold(PageLink(LINK, "The link"), x = 200f, y = 400f)
        compose.runOnIdle { (controller.session.value as FakeEngineSession).longPress(hold) }
        compose.waitForIdle()
    }

    private fun card(title: String) = compose.onNode(hasText(title) and hasTestTag(TAB_CARD_TAG))

    @Test
    fun twoSelectedTabsOpenInTheOrderTheyWereChosen() {
        show()
        val (one, two, three) = openTabs("One", "Two", "Three")
        choose(TAB_COUNT_TAG)
        card("Three").performTouchInput { longClick() }
        compose.onNodeWithTag(TAB_BULK_SPLIT_TAG).assertIsNotEnabled()
        card("One").performClick()
        card("Two").performClick()
        compose.onNodeWithTag(TAB_BULK_SPLIT_TAG).assertIsNotEnabled()
        card("Two").performClick()
        compose.onNodeWithTag(TAB_BULK_SPLIT_TAG).assertIsEnabled()
        choose(TAB_BULK_SPLIT_TAG)

        assertFalse(exists(TAB_SWITCHER_TAG))
        assertEquals(SplitPair(three, one), tabs.split)
        assertEquals("the first chosen has the focus", three, tabs.activeTabId)
        assertEquals("no tab moved", listOf(one, two, three), tabs.normalTabs.map { it.id })
        assertNothingReloaded()
    }

    @Test
    fun aNewTabPageInTheUpperPaneLeavesNoRoomForTheBar() {
        show()
        openSplit()
        compose.runOnIdle {
            val blank = controller.openTab()
            controller.openPair(blank, tabs.normalTabs.first().id)
        }
        compose.waitForIdle()
        val upper = bounds(SPLIT_FIRST_TAG)
        val content = bounds(NEW_TAB_TAG)
        assertEquals("$upper $content", upper.bottom, content.bottom, 1f)
        compose.runOnIdle { controller.swapSplit() }
        compose.waitForIdle()
        assertTrue(bounds(NEW_TAB_TAG).bottom < bounds(BAR_TAG).top)
    }

    @Test
    fun halfOfThePhoneShowsOnlyTheFocusedPageUntilThereIsRoomAgain() {
        show()
        val (one, two) = openSplit()
        compose.runOnIdle { window = PHONE.copy(heightDp = 440f) }
        compose.waitForIdle()
        assertNull(tabs.split)
        assertFalse(exists(SPLIT_DIVIDER_TAG))
        assertFalse(exists(SPLIT_FIRST_TAG))
        assertEquals(1, compose.onAllNodesWithTag(ENGINE_SURFACE_TAG).fetchSemanticsNodes().size)
        hold()
        assertFalse("nor can one be opened", exists(LINK_SPLIT_TAG))
        compose.runOnIdle { controller.dismissLinkMenu() }

        compose.runOnIdle { window = PHONE }
        compose.waitForIdle()
        assertEquals(SplitPair(one, two), tabs.split)
        assertTrue(bounds(SPLIT_FIRST_TAG).bottom < bounds(SPLIT_SECOND_TAG).top)
        assertNothingReloaded()
    }

    @Test
    fun anotherTabShowsAloneAndThePairComesBack() {
        show()
        val (one, two) = openSplit()
        compose.runOnIdle { controller.openTab("https://three.example/") }
        compose.waitForIdle()
        assertFalse(exists(SPLIT_DIVIDER_TAG))
        compose.runOnIdle { controller.selectTab(two) }
        compose.waitForIdle()
        assertEquals(SplitPair(one, two), tabs.split)
        assertEquals(SplitSlot.Second, tabs.split?.slotOf(tabs.activeTabId!!))
        compose.onNodeWithTag(SPLIT_DIVIDER_TAG).assertIsDisplayed()
    }

    @Test
    fun aSwipeOnThePillMovesNoPageTowardThePairOrInIt() {
        show()
        val (one, two) = openSplit()
        compose.runOnIdle { controller.openTab("https://three.example/") }
        compose.waitForIdle()

        val bar = compose.onNodeWithTag(BAR_TAG)
        bar.performTouchInput {
            down(center)
            repeat(STEPS) { moveBy(Offset(10f, 0f)) }
        }
        compose.waitForIdle()
        assertEquals("the page stays put", 0f, bounds(ENGINE_SURFACE_TAG).left, 0.5f)
        bar.performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(two, tabs.activeTabId)
        assertEquals("the pair is back", SplitPair(one, two), tabs.split)

        val upper = bounds(SPLIT_FIRST_TAG)
        bar.performTouchInput { swipeRight() }
        compose.waitForIdle()
        assertEquals("on to the pane above", one, tabs.activeTabId)
        assertEquals(SplitPair(one, two), tabs.split)
        assertEquals(upper, bounds(SPLIT_FIRST_TAG))
    }

    private fun heroes() =
        compose.onAllNodesWithTag(TAB_HERO_TAG, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }

    /** A finger comes down on the pill and goes [dp] up, slowly. */
    private fun lift(dp: Int) {
        compose.onNodeWithTag(BAR_TAG).performTouchInput {
            down(center)
            repeat(STEPS) { moveBy(Offset(0f, -dp.dp.toPx() / STEPS), delayMillis = 40) }
        }
        compose.waitForIdle()
    }

    private fun letGo() {
        compose.onNodeWithTag(BAR_TAG).performTouchInput {
            advanceEventTime(200)
            up()
        }
        compose.waitForIdle()
    }

    @Test
    fun aSwipeUpOnThePillTakesBothPagesIntoTheSwitcherAndBack() {
        show()
        val (one, two) = openSplit()
        val upper = bounds(SPLIT_FIRST_TAG)
        val lower = bounds(SPLIT_SECOND_TAG)
        lift(24)
        compose.onNodeWithTag(BAR_TAG).performTouchInput { moveBy(Offset(0f, 24.dp.toPx())) }
        compose.waitForIdle()
        val first = heroes().sortedBy { it.top }
        assertEquals("both leave from where they are", 2, first.size)
        for ((page, pane) in first zip listOf(upper, lower)) {
            assertTrue("$page from $pane", (page.topLeft - pane.topLeft).getDistance() < 2f)
            assertTrue("$page from $pane", (page.bottomRight - pane.bottomRight).getDistance() < 2f)
        }
        compose.onNodeWithTag(BAR_TAG).performTouchInput { moveBy(Offset(0f, -60.dp.toPx())) }
        compose.waitForIdle()
        assertTrue(heroes().all { it.width < upper.width - 20f })
        letGo()
        assertFalse(exists(TAB_SWITCHER_TAG))
        assertEquals(upper, bounds(SPLIT_FIRST_TAG))
        assertEquals(lower, bounds(SPLIT_SECOND_TAG))

        lift(160)
        letGo()
        assertTrue(exists(TAB_SWITCHER_TAG))
        assertFalse(exists(TAB_HERO_TAG))
        val surfaces = compose.onAllNodesWithTag(ENGINE_SURFACE_TAG).fetchSemanticsNodes()
        assertEquals("the pages keep theirs", 2, surfaces.size)

        compose.mainClock.autoAdvance = false
        // The newer one, which has the focus, is at the left.
        compose.onAllNodesWithTag(TAB_CARD_TAG)[0].performClick()
        compose.mainClock.advanceTimeBy(80)
        compose.waitForIdle()
        assertEquals("both grow back", 2, heroes().size)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertFalse(exists(TAB_SWITCHER_TAG))
        assertEquals(two, tabs.activeTabId)
        assertEquals(SplitPair(one, two), tabs.split)
        assertNothingReloaded()
    }

    @Test
    fun eitherOfThePairPickedAfterAThirdTabGrowsBackWithTheOther() {
        show()
        val (one, two) = openSplit()
        compose.runOnIdle { controller.openTab("https://three.example/") }
        compose.waitForIdle()
        choose(TAB_COUNT_TAG)
        compose.mainClock.autoAdvance = false
        compose.onAllNodesWithTag(TAB_CARD_TAG)[0].performClick()
        compose.mainClock.advanceTimeBy(80)
        compose.waitForIdle()
        assertEquals(2, heroes().size)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(SplitPair(one, two), tabs.split)
        assertEquals(one, tabs.activeTabId)
    }

    @Test
    fun aPageThatClosesUnderTheFingerEndsTheDrag() {
        show()
        val (one, two) = openSplit()
        lift(160)
        assertEquals(2, heroes().size)
        compose.runOnIdle { controller.closeTab(two) }
        compose.waitForIdle()
        assertFalse(exists(TAB_SWITCHER_TAG))
        assertEquals(one, tabs.activeTabId)
        letGo()
        assertFalse(exists(TAB_SWITCHER_TAG))
    }

    private companion object {
        const val STEPS = 12
        const val LINK = "https://link.example/page"

        /** Between the bar and the edge of what it covers. */
        const val BAR_MARGIN_PX = 12f
        val PHONE = WindowGeometry(widthDp = 412f, heightDp = 892f)
    }
}
