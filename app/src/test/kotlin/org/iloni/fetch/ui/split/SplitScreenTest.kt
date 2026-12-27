package org.iloni.fetch.ui.split

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.update
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.browser.SplitPair
import org.iloni.fetch.browser.SplitSlot
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.ENGINE_SURFACE_TAG
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.testing.testDownloadManager
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.ADDRESS_TAG
import org.iloni.fetch.ui.bar.MINI_PILL_TAG
import org.iloni.fetch.ui.bar.STRIP_MENU_CLOSE_TAG
import org.iloni.fetch.ui.bar.STRIP_MENU_PIN_TAG
import org.iloni.fetch.ui.bar.TAB_CHIP_CLOSE_TAG
import org.iloni.fetch.ui.bar.TAB_CHIP_EXIT_SPLIT_TAG
import org.iloni.fetch.ui.bar.TAB_CHIP_TAG
import org.iloni.fetch.ui.bar.TAB_STRIP_NEW_TAG
import org.iloni.fetch.ui.bar.TAB_STRIP_TAG
import org.iloni.fetch.ui.browser.BrowserScreen
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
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

/** The split view in the browser (spec: Split view): dragged out of the strip, resized, and left. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w1280dp-h800dp")
class SplitScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)
    private val settings = FakeSettingsRepository()
    private var window by mutableStateOf(TABLET)

    @After
    fun stopController() {
        scope.cancel()
    }

    private val tabs get() = controller.tabs.value

    private fun show(reducedMotion: Boolean = false) {
        compose.setContent {
            FetchTheme(reducedMotion = reducedMotion) {
                BrowserScreen(
                    controller = controller,
                    settings = settings,
                    window = window,
                    shortcuts = FakeShortcutRepository(),
                    library = fakeLibrary(),
                    downloads = testDownloadManager(scope),
                )
            }
        }
    }

    private fun openTabs(
        vararg titles: String,
        isPrivate: Boolean = false,
    ): List<String> {
        val ids = mutableListOf<String>()
        compose.runOnIdle {
            titles.forEach { title ->
                controller.openTab("https://${title.lowercase()}.example/", isPrivate = isPrivate)
                engine.session.finishLoading(title = title)
                ids += tabs.activeTabId!!
            }
            tabs.tabs.filter { it.id !in ids }.forEach { controller.closeTab(it.id) }
        }
        compose.waitForIdle()
        return ids
    }

    private fun back() = compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }

    private fun chip(title: String) = compose.onNode(hasText(title) and hasTestTag(TAB_CHIP_TAG))

    private fun bounds(tag: String) =
        compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun SemanticsNodeInteraction.exists() = runCatching { fetchSemanticsNode() }.isSuccess

    private fun exists(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true).exists()

    /** Holds [title]'s chip and drags it to [to], in the root's pixels, letting go if [release]. */
    private fun drag(
        title: String,
        to: Offset,
        release: Boolean = true,
    ) {
        val from = chip(title).fetchSemanticsNode().boundsInRoot
        chip(title).performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            // The hold is up without the finger moving; then the way to the side, in steps.
            val way = to - from.topLeft - center
            repeat(STEPS) { moveBy(way / STEPS.toFloat()) }
            if (release) up()
        }
        compose.waitForIdle()
        // A finger that stays there has the page make room.
        if (!release) compose.mainClock.advanceTimeBy(300)
        compose.waitForIdle()
    }

    private val root get() = compose.onRoot().fetchSemanticsNode().boundsInRoot
    private val rightSide get() = Offset(root.width * 0.92f, root.height * 0.4f)

    /** Clear of the target at the edge, where a tab floats ([DragToFloatScreenTest]). */
    private val leftSide get() = Offset(root.width * 0.1f, root.height * 0.4f)
    private val middle get() = Offset(root.width * 0.5f, root.height * 0.4f)

    private fun openSplit(vararg titles: String = arrayOf("One", "Two")): List<String> {
        val ids = openTabs(*titles)
        compose.runOnIdle { controller.openInSplit(ids.first(), SplitSlot.First) }
        compose.waitForIdle()
        return ids
    }

    @Test
    fun aTabDraggedToTheRightOpensBesideThePage() {
        show()
        val (one, two) = openTabs("One", "Two")
        drag("One", rightSide)

        assertEquals(two, tabs.split?.firstId)
        assertEquals(one, tabs.split?.secondId)
        assertEquals("the tab dropped has the focus", one, tabs.activeTabId)
        val left = bounds(SPLIT_FIRST_TAG)
        val right = bounds(SPLIT_SECOND_TAG)
        assertTrue("$left $right", left.right < right.left)
        assertEquals(left.width, right.width, 2f)
        compose.onNodeWithTag(SPLIT_DIVIDER_TAG).assertIsDisplayed()
        assertFalse(exists(LIFTED_TAB_TAG))
        assertEquals(
            "both pages are live",
            2,
            compose.onAllNodesWithTag(ENGINE_SURFACE_TAG, useUnmergedTree = true).fetchSemanticsNodes().size,
        )
        assertTrue(
            engine.sessions.filter { it.loadedUrls.isNotEmpty() }.all {
                it.loadedUrls.size == 1 &&
                    it.reloads == 0
            },
        )
    }

    @Test
    fun onTheWayThePageMakesRoomAndTheSideShowsWhereTheTabLands() {
        show()
        openTabs("One", "Two")
        val from = bounds(ENGINE_SURFACE_TAG)
        drag("One", leftSide, release = false)

        compose.onNodeWithTag(LIFTED_TAB_TAG, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag(SPLIT_DROP_ZONE_TAG, useUnmergedTree = true).assertIsDisplayed()
        val zone = bounds(SPLIT_DROP_ZONE_TAG)
        assertTrue("on the left: $zone", zone.center.x < root.center.x)
        assertTrue("the page leans to the right", bounds(ENGINE_SURFACE_TAG).center.x > from.center.x + 100)
        assertNull("nothing opened yet", tabs.split)
    }

    @Test
    fun aFingerOnItsWayOverASideLeavesThePageWhereItIs() {
        show()
        openTabs("One", "Two")
        val page = bounds(ENGINE_SURFACE_TAG)
        drag("One", middle, release = false)
        // Waiting until all is still would have the finger rest, too.
        compose.mainClock.autoAdvance = false
        for (step in 1..6) {
            compose.onRoot().performTouchInput { moveTo(middle + (rightSide - middle) * (step / 6f)) }
            compose.mainClock.advanceTimeBy(100)
            assertEquals("step $step", page, bounds(ENGINE_SURFACE_TAG))
            assertFalse(exists(SPLIT_DROP_ZONE_TAG))
        }
        assertTrue("an outline says where it would land", exists(SPLIT_PASSED_ZONE_TAG))
        compose.mainClock.autoAdvance = true
        compose.mainClock.advanceTimeBy(300)
        compose.waitForIdle()
        assertTrue("once it rests", exists(SPLIT_DROP_ZONE_TAG))
        assertTrue(bounds(ENGINE_SURFACE_TAG).center.x < page.center.x - 100)
    }

    @Test
    fun oneLetGoOnItsWayOpensThereAllTheSame() {
        show()
        val (one, two) = openTabs("One", "Two")
        drag("One", rightSide)
        assertEquals(two, tabs.split?.firstId)
        assertEquals(one, tabs.split?.secondId)
    }

    @Test
    fun theActiveTabTooLandsWhereTheSideShowsIt() {
        show()
        val (one, two) = openTabs("One", "Two")
        drag("Two", leftSide, release = false)
        val zone = bounds(SPLIT_DROP_ZONE_TAG)
        assertTrue("under the finger: $zone", zone.contains(leftSide))
        chipRoot { up() }
        assertEquals(two, tabs.split?.firstId)
        assertEquals(one, tabs.split?.secondId)
    }

    @Test
    fun letGoInTheMiddleEverythingGoesBack() {
        show()
        openTabs("One", "Two")
        val before = tabs
        val page = bounds(ENGINE_SURFACE_TAG)
        drag("One", middle)
        assertEquals(before, tabs)
        assertFalse(exists(LIFTED_TAB_TAG))
        assertFalse(exists(SPLIT_DROP_ZONE_TAG))
        assertEquals(page, bounds(ENGINE_SURFACE_TAG))
    }

    @Test
    fun aDragThatWentToASideAndBackOpensNothing() {
        show()
        openTabs("One", "Two")
        drag("One", rightSide, release = false)
        chipRoot { moveTo(middle) }
        assertFalse(exists(SPLIT_DROP_ZONE_TAG))
        chipRoot { up() }
        assertNull(tabs.split)
        assertFalse(exists(LIFTED_TAB_TAG))
    }

    @Test
    fun aCancelledTouchPutsTheTabBack() {
        show()
        openTabs("One", "Two")
        drag("One", rightSide, release = false)
        chipRoot { cancel() }
        assertNull(tabs.split)
        assertFalse(exists(LIFTED_TAB_TAG))
    }

    /** Goes on with the touch that a [drag] left down, wherever it is now. */
    private fun chipRoot(block: TouchInjectionScope.() -> Unit) {
        compose.onRoot().performTouchInput(block)
        compose.waitForIdle()
    }

    @Test
    fun heldAndLetGoAChipOpensNeitherItsTabNorTheSwitcher() {
        show()
        val (_, two) = openTabs("One", "Two")
        chip("One").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            up()
        }
        compose.waitForIdle()
        assertEquals(two, tabs.activeTabId)
        assertFalse(exists(TAB_SWITCHER_TAG))
        // Its menu instead.
        assertTrue(exists(STRIP_MENU_PIN_TAG))
        chip("One").performClick()
        assertEquals("a tap is still a tap", "One", tabs.activeTab?.title)
    }

    @Test
    fun theMenuOfAHeldChipPinsUnpinsAndCloses() {
        show()
        val (one, two) = openTabs("One", "Two")
        hold(chip("Two"))
        compose.onNodeWithText("Pin tab").performClick()
        compose.waitForIdle()
        assertEquals(listOf(two to true, one to false), tabs.normalTabs.map { it.id to it.isPinned })
        assertFalse(exists(STRIP_MENU_PIN_TAG))

        val icon = compose.onNode(hasContentDescription("Two") and hasTestTag(TAB_CHIP_TAG))
        hold(icon)
        compose.onNodeWithText("Unpin tab").performClick()
        compose.waitForIdle()
        assertFalse(tabs.find(two)!!.isPinned)
        hold(chip("Two"))
        compose.onNodeWithTag(STRIP_MENU_CLOSE_TAG).performClick()
        compose.waitForIdle()
        assertEquals(listOf(one), tabs.normalTabs.map { it.id })
    }

    @Test
    fun aPinnedTabIsDraggedIntoSplitViewLikeAnyOther() {
        show()
        val (one, two) = openTabs("One", "Two")
        compose.runOnIdle { controller.pinTabs(listOf(one)) }
        compose.runOnIdle { settings.current.update { it.copy(pinnedTabsAsIcons = false) } }
        drag("One", rightSide)
        assertEquals(setOf(one, two), setOf(tabs.split?.firstId, tabs.split?.secondId))
        assertTrue(tabs.find(one)!!.isPinned)
        assertFalse(exists(STRIP_MENU_PIN_TAG))
    }

    private fun hold(chip: SemanticsNodeInteraction) {
        chip.performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            up()
        }
        compose.waitForIdle()
    }

    @Test
    fun withReducedMotionTheTabStillOpensOnItsSide() {
        show(reducedMotion = true)
        val (one, two) = openTabs("One", "Two")
        drag("One", rightSide)
        assertEquals(one, tabs.split?.secondId)
        assertEquals(two, tabs.split?.firstId)
        assertTrue(bounds(SPLIT_FIRST_TAG).right < bounds(SPLIT_SECOND_TAG).left)
    }

    @Test
    fun aPrivateTabSplitsWithinPrivateBrowsing() {
        show()
        openTabs("Open")
        val (one, two) = openTabs("Secret", "Hidden", isPrivate = true)
        drag("Secret", rightSide)
        assertEquals(setOf(one, two), setOf(tabs.privateSplit?.firstId, tabs.privateSplit?.secondId))
        assertNull(tabs.normalSplit)
    }

    @Test
    fun touchingAPaneGivesItTheFocusAndTheBarFollows() {
        show()
        val (one, two) = openSplit()
        assertEquals(one, tabs.activeTabId)
        compose.onNodeWithTag(SPLIT_SECOND_TAG, useUnmergedTree = true).performTouchInput { click(center) }
        compose.waitForIdle()
        assertEquals(two, tabs.activeTabId)
        chip("Two").assertIsSelected()
        compose.onNodeWithTag(ADDRESS_TAG).assertTextContains("two.example", substring = true)
        assertNotNull("still side by side", tabs.split)
    }

    @Test
    fun theDividerResizesBothPanes() {
        show()
        openSplit()
        val before = bounds(SPLIT_FIRST_TAG)
        compose.onNodeWithTag(SPLIT_DIVIDER_TAG).performTouchInput { swipeBy(root.width * 0.15f) }
        compose.waitForIdle()
        assertTrue("${tabs.split}", tabs.split!!.ratio in 0.6f..0.68f)
        assertTrue(bounds(SPLIT_FIRST_TAG).width > before.width + 100)
        assertTrue(bounds(SPLIT_FIRST_TAG).right < bounds(SPLIT_SECOND_TAG).left)
    }

    @Test
    fun theDividerPushedOverAnEdgeLeavesTheOtherPane() {
        show()
        val (one, two) = openSplit()
        compose.onNodeWithTag(SPLIT_DIVIDER_TAG).performTouchInput { swipeBy(-root.width * 0.46f) }
        compose.waitForIdle()
        assertNull(tabs.split)
        assertEquals(two, tabs.activeTabId)
        assertNotNull("the tab stays open", tabs.find(one))
        assertFalse(exists(SPLIT_DIVIDER_TAG))
        assertEquals(
            1,
            compose.onAllNodesWithTag(ENGINE_SURFACE_TAG, useUnmergedTree = true).fetchSemanticsNodes().size,
        )
    }

    private fun assertHalves() {
        assertEquals(0.5f, tabs.split!!.ratio)
        val (left, right) = bounds(SPLIT_FIRST_TAG) to bounds(SPLIT_SECOND_TAG)
        assertEquals("$left $right", left.width, right.width, 2f)
        // The panes report where they are laid out; the handle, where they are drawn.
        assertEquals(root.center.x, bounds(SPLIT_DIVIDER_TAG).center.x, 2f)
    }

    @Test
    fun aSplitAfterOnePushedOverTheEdgeStartsInTheMiddle() {
        show()
        val (one, two) = openSplit()
        compose.onNodeWithTag(SPLIT_DIVIDER_TAG).performTouchInput { swipeBy(-root.width * 0.46f) }
        compose.waitForIdle()
        assertNull(tabs.split)
        compose.runOnIdle { controller.openInSplit(one, SplitSlot.First) }
        compose.waitForIdle()
        assertEquals(two, tabs.split?.secondId)
        assertHalves()
    }

    @Test
    fun aFoldWithAFingerOnTheDividerLeavesNothingOfTheDrag() {
        show()
        val (one, _) = openSplit()
        compose.onNodeWithTag(SPLIT_DIVIDER_TAG).performTouchInput {
            down(center)
            repeat(STEPS) { moveBy(Offset(root.width * 0.2f / STEPS, 0f)) }
        }
        window = PHONE
        compose.waitForIdle()
        compose.onRoot().performTouchInput {
            moveBy(Offset(0f, 90f))
            up()
        }
        window = TABLET
        compose.waitForIdle()
        assertEquals(one, tabs.split?.firstId)
        assertHalves()
    }

    private fun TouchInjectionScope.swipeBy(x: Float) {
        down(center)
        repeat(STEPS) { moveBy(Offset(x / STEPS, 0f)) }
        // Let go at rest: where it is counts, not how fast it came.
        advanceEventTime(200)
        up()
    }

    @Test
    fun theHandleStandsClearOfBothPanes() {
        show()
        openSplit()
        val handle = 6 * compose.activity.resources.displayMetrics.density
        val gap = bounds(SPLIT_SECOND_TAG).left - bounds(SPLIT_FIRST_TAG).right
        assertTrue("$gap", gap >= handle * 2)
    }

    @Test
    fun theHandleOpensIntoTwoButtonsThatSwapAndExit() {
        show()
        val (one, two) = openSplit()

        fun choose(tag: String) {
            compose.onNodeWithTag(SPLIT_DIVIDER_TAG).performClick()
            compose.onNodeWithTag(tag).performClick()
            compose.waitForIdle()
            assertFalse(exists(SPLIT_MENU_TAG))
        }
        choose(SPLIT_SWAP_TAG)
        assertEquals(two, tabs.split?.firstId)
        assertEquals(one, tabs.activeTabId)

        choose(SPLIT_EXIT_TAG)
        assertNull(tabs.split)
        assertEquals(one, tabs.activeTabId)
        assertEquals(2, tabs.normalTabs.size)
    }

    @Test
    fun aButtonHeldShowsItsNameAndDoesNothing() {
        show()
        val (one, _) = openSplit()
        compose.onNodeWithTag(SPLIT_DIVIDER_TAG).performClick()
        compose.waitForIdle()
        assertFalse(exists(SPLIT_TOOLTIP_TAG))
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(SPLIT_SWAP_TAG).performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(1_500)
        compose.onNodeWithTag(SPLIT_TOOLTIP_TAG).assertTextEquals("Swap sides")
        compose.onNodeWithTag(SPLIT_SWAP_TAG).performTouchInput { up() }
        compose.mainClock.advanceTimeBy(300)
        assertTrue("long enough to be read", exists(SPLIT_TOOLTIP_TAG))
        compose.mainClock.advanceTimeBy(3_000)
        assertFalse(exists(SPLIT_TOOLTIP_TAG))
        assertTrue("still open", exists(SPLIT_MENU_TAG))
        assertEquals("nothing was swapped", one, tabs.split?.firstId)
    }

    @Test
    fun bothChipsOfTheSplitEndItInsteadOfClosing() {
        for (chip in 0..1) {
            if (chip == 0) show()
            val (one, two) = openSplit()
            val ends = compose.onAllNodesWithTag(TAB_CHIP_EXIT_SPLIT_TAG)
            assertEquals(2, ends.fetchSemanticsNodes().size)
            assertFalse(exists(TAB_CHIP_CLOSE_TAG))
            ends[chip].performClick()
            compose.waitForIdle()
            assertNull(tabs.split)
            assertEquals("the focused tab stays on screen", one, tabs.activeTabId)
            assertEquals(listOf(one, two), tabs.normalTabs.map { it.id })
            assertFalse(exists(TAB_CHIP_EXIT_SPLIT_TAG))
            assertEquals(2, compose.onAllNodesWithTag(TAB_CHIP_CLOSE_TAG).fetchSemanticsNodes().size)
        }
    }

    private fun session(title: String) = engine.sessions.last { it.state.value.title == title }

    private fun scroll(
        title: String,
        vararg positions: Int,
    ) = positions.forEach { y ->
        compose.runOnIdle { session(title).scrollTo(y) }
        compose.waitForIdle()
    }

    private fun touch(pane: String) {
        compose.onNodeWithTag(pane, useUnmergedTree = true).performTouchInput { click(topCenter + Offset(0f, 200f)) }
        compose.waitForIdle()
    }

    @Test
    fun aCollapsedBarStaysCollapsedAsTheFocusMovesBetweenPanes() {
        settings.current.update { it.copy(expandOnlyOnTap = true) }
        show()
        val (one, two) = openSplit()
        scroll("One", 200, 400)
        assertFalse(exists(TAB_STRIP_TAG))

        touch(SPLIT_SECOND_TAG)
        assertEquals(two, tabs.activeTabId)
        assertFalse("the other page is at its top, but nobody scrolled there", exists(TAB_STRIP_TAG))
        scroll("Two", 5, 60, 200)
        assertFalse("scrolling down", exists(TAB_STRIP_TAG))
        scroll("Two", 100)
        assertFalse("up, with Expand only on tap", exists(TAB_STRIP_TAG))
        touch(SPLIT_FIRST_TAG)
        assertEquals(one, tabs.activeTabId)
        assertFalse(exists(TAB_STRIP_TAG))
        scroll("One", 0)
        assertTrue("the top of a page always shows it", exists(TAB_STRIP_TAG))
    }

    @Test
    fun anExpandedBarStaysExpandedAsTheFocusMoves() {
        show()
        openSplit()
        touch(SPLIT_SECOND_TAG)
        assertTrue(exists(TAB_STRIP_TAG))
        scroll("Two", 200)
        assertFalse(exists(TAB_STRIP_TAG))
        compose.runOnIdle { controller.openTab("https://three.example/") }
        compose.waitForIdle()
        assertTrue("another tab's page brings it back", exists(TAB_STRIP_TAG))
    }

    @Test
    fun backClosesTheDividersMenuFirst() {
        show()
        openSplit()
        compose.onNodeWithTag(SPLIT_DIVIDER_TAG).performClick()
        compose.onNodeWithTag(SPLIT_MENU_TAG).assertIsDisplayed()
        back()
        compose.waitForIdle()
        assertFalse(exists(SPLIT_MENU_TAG))
        assertNotNull(tabs.split)
    }

    @Test
    fun aWindowTooSmallForTwoShowsTheFocusedTabAloneWithoutReloading() {
        show()
        val (one, two) = openSplit()
        window = SMALL
        compose.waitForIdle()
        assertNull(tabs.split)
        assertEquals(one, tabs.activeTabId)
        assertEquals(2, tabs.normalTabs.size)
        assertFalse(exists(SPLIT_DIVIDER_TAG))
        assertFalse(exists(SPLIT_FIRST_TAG))
        assertEquals(root.width, bounds(ENGINE_SURFACE_TAG).width, 1f)
        assertTrue(engine.sessions.none { it.isClosed && it.loadedUrls.isNotEmpty() })
        assertTrue(engine.sessions.all { it.reloads == 0 && it.desktopReloads == 0 })

        window = TABLET
        compose.waitForIdle()
        assertEquals("the pair waited", SplitPair(one, two), tabs.split)
        compose.onNodeWithTag(SPLIT_DIVIDER_TAG).assertIsDisplayed()
        assertHalves()
    }

    @Test
    fun aVideoInFullscreenTakesTheWholeScreenAndTheSplitIsBackAfterIt() {
        show()
        openSplit()
        val session = controller.session.value as FakeEngineSession
        compose.runOnIdle { session.update { it.copy(isFullScreen = true) } }
        compose.waitForIdle()
        assertFalse(exists(SPLIT_DIVIDER_TAG))
        assertTrue(
            compose.onAllNodesWithTag(ENGINE_SURFACE_TAG, useUnmergedTree = true).fetchSemanticsNodes().any {
                it.boundsInRoot ==
                    root
            },
        )
        compose.runOnIdle { session.update { it.copy(isFullScreen = false) } }
        compose.waitForIdle()
        compose.onNodeWithTag(SPLIT_DIVIDER_TAG).assertIsDisplayed()
        assertTrue(bounds(SPLIT_FIRST_TAG).width < root.width / 2)
    }

    @Test
    fun assistiveTechnologySplitsFromTheChipAndResizesWithTheDivider() {
        show()
        val (one, two) = openTabs("One", "Two")
        val actions = chip("One").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        compose.runOnIdle { assertTrue(actions.single { it.label == "Open in split view on the right" }.action()) }
        compose.waitForIdle()
        assertEquals(one, tabs.split?.secondId)
        val states = chip("Two").fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        assertEquals("In split view", states)

        val divider = compose.onNodeWithTag(SPLIT_DIVIDER_TAG)
        divider.performSemanticsAction(SemanticsActions.SetProgress) { it(0.01f) }
        compose.waitForIdle()
        assertTrue("never narrower than a pane may be", tabs.split!!.ratio >= 0.2f)
        val swap = divider.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        compose.runOnIdle { swap.single { it.label == "Swap sides" }.action() }
        assertEquals(two, tabs.split?.secondId)
    }

    @Test
    fun aWindowTooSmallForTwoHasNoSidesToOpenOn() {
        window = SMALL
        show()
        val (one, _) = openTabs("One", "Two")
        compose.runOnIdle { assertFalse(controller.openInSplit(one, SplitSlot.First)) }
        assertFalse(exists(SPLIT_DIVIDER_TAG))
    }

    @Test
    fun aNewTabFromTheSplitShowsAloneAndThePairComesBack() {
        show()
        openSplit()
        compose.onNodeWithTag(TAB_STRIP_NEW_TAG).performClick()
        compose.waitForIdle()
        assertNull(tabs.split)
        assertFalse(exists(SPLIT_DIVIDER_TAG))
        compose.runOnIdle { controller.closeTab(tabs.activeTabId!!) }
        compose.runOnIdle { controller.selectTab(tabs.normalTabs.first { it.title == "One" }.id) }
        compose.waitForIdle()
        compose.onNodeWithTag(SPLIT_DIVIDER_TAG).assertIsDisplayed()
    }

    private companion object {
        const val STEPS = 12
        val TABLET = WindowGeometry(widthDp = 1280f, heightDp = 800f)
        val PHONE = WindowGeometry(widthDp = 411f, heightDp = 914f)

        /** Half of a phone, in Android's own split screen. */
        val SMALL = WindowGeometry(widthDp = 411f, heightDp = 440f)
    }

    @Test
    fun theBarStaysSmallAsTheFocusMovesToANewTabPage() {
        show()
        val (one) = openTabs("One")
        compose.runOnIdle {
            val blank = controller.openTab()
            controller.openInSplit(blank, SplitSlot.Second)
            controller.selectTab(one)
        }
        compose.waitForIdle()
        val session = controller.session.value as FakeEngineSession
        listOf(200, 400, 800).forEach { y -> compose.runOnIdle { session.scrollTo(y) } }
        compose.waitForIdle()
        assertTrue(exists(MINI_PILL_TAG))
        compose.runOnIdle { controller.selectTab(tabs.pairedTab!!.id) }
        compose.waitForIdle()
        assertTrue(exists(MINI_PILL_TAG))
    }
}
