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
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.browser.SplitSide
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.ENGINE_SURFACE_TAG
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.testing.testDownloadManager
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.ADDRESS_TAG
import org.iloni.fetch.ui.bar.TAB_CHIP_TAG
import org.iloni.fetch.ui.bar.TAB_STRIP_NEW_TAG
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
    }

    private val root get() = compose.onRoot().fetchSemanticsNode().boundsInRoot
    private val rightSide get() = Offset(root.width * 0.92f, root.height * 0.4f)
    private val leftSide get() = Offset(root.width * 0.06f, root.height * 0.4f)
    private val middle get() = Offset(root.width * 0.5f, root.height * 0.4f)

    private fun openSplit(vararg titles: String = arrayOf("One", "Two")): List<String> {
        val ids = openTabs(*titles)
        compose.runOnIdle { controller.openInSplit(ids.first(), SplitSide.Left) }
        compose.waitForIdle()
        return ids
    }

    @Test
    fun aTabDraggedToTheRightOpensBesideThePage() {
        show()
        val (one, two) = openTabs("One", "Two")
        drag("One", rightSide)

        assertEquals(two, tabs.split?.leftId)
        assertEquals(one, tabs.split?.rightId)
        assertEquals("the tab dropped has the focus", one, tabs.activeTabId)
        val left = bounds(SPLIT_LEFT_TAG)
        val right = bounds(SPLIT_RIGHT_TAG)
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
        chip("One").performClick()
        assertEquals("a tap is still a tap", "One", tabs.activeTab?.title)
    }

    @Test
    fun withReducedMotionTheTabStillOpensOnItsSide() {
        show(reducedMotion = true)
        val (one, two) = openTabs("One", "Two")
        drag("One", rightSide)
        assertEquals(one, tabs.split?.rightId)
        assertEquals(two, tabs.split?.leftId)
        assertTrue(bounds(SPLIT_LEFT_TAG).right < bounds(SPLIT_RIGHT_TAG).left)
    }

    @Test
    fun aPrivateTabSplitsWithinPrivateBrowsing() {
        show()
        openTabs("Open")
        val (one, two) = openTabs("Secret", "Hidden", isPrivate = true)
        drag("Secret", rightSide)
        assertEquals(setOf(one, two), setOf(tabs.privateSplit?.leftId, tabs.privateSplit?.rightId))
        assertNull(tabs.normalSplit)
    }

    @Test
    fun touchingAPaneGivesItTheFocusAndTheBarFollows() {
        show()
        val (one, two) = openSplit()
        assertEquals(one, tabs.activeTabId)
        compose.onNodeWithTag(SPLIT_RIGHT_TAG, useUnmergedTree = true).performTouchInput { click(center) }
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
        val before = bounds(SPLIT_LEFT_TAG)
        compose.onNodeWithTag(SPLIT_DIVIDER_TAG).performTouchInput { swipeBy(root.width * 0.15f) }
        compose.waitForIdle()
        assertTrue("${tabs.split}", tabs.split!!.ratio in 0.6f..0.68f)
        assertTrue(bounds(SPLIT_LEFT_TAG).width > before.width + 100)
        assertTrue(bounds(SPLIT_LEFT_TAG).right < bounds(SPLIT_RIGHT_TAG).left)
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

    private fun TouchInjectionScope.swipeBy(x: Float) {
        down(center)
        repeat(STEPS) { moveBy(Offset(x / STEPS, 0f)) }
        // Let go at rest: where it is counts, not how fast it came.
        advanceEventTime(200)
        up()
    }

    @Test
    fun theDividersMenuSwapsExitsAndCloses() {
        show()
        val (one, two) = openSplit()

        fun choose(tag: String) {
            compose.onNodeWithTag(SPLIT_DIVIDER_TAG).performClick()
            compose.onNodeWithTag(tag).performClick()
            compose.waitForIdle()
        }
        choose(SPLIT_SWAP_TAG)
        assertEquals(two, tabs.split?.leftId)
        assertEquals(one, tabs.activeTabId)

        choose(SPLIT_EXIT_TAG)
        assertNull(tabs.split)
        assertEquals(one, tabs.activeTabId)
        assertEquals(2, tabs.normalTabs.size)

        compose.runOnIdle { controller.openInSplit(one, SplitSide.Left) }
        choose(SPLIT_CLOSE_TAG)
        assertEquals(listOf(one), tabs.normalTabs.map { it.id })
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
    fun foldingShowsTheFocusedTabAloneWithoutReloading() {
        show()
        val (one, _) = openSplit()
        window = PHONE
        compose.waitForIdle()
        assertNull(tabs.split)
        assertEquals(one, tabs.activeTabId)
        assertEquals(2, tabs.normalTabs.size)
        assertFalse(exists(SPLIT_DIVIDER_TAG))
        assertFalse(exists(SPLIT_LEFT_TAG))
        assertEquals(root.width, bounds(ENGINE_SURFACE_TAG).width, 1f)
        assertTrue(engine.sessions.none { it.isClosed && it.loadedUrls.isNotEmpty() })
        assertTrue(engine.sessions.all { it.reloads == 0 && it.desktopReloads == 0 })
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
        assertTrue(bounds(SPLIT_LEFT_TAG).width < root.width / 2)
    }

    @Test
    fun assistiveTechnologySplitsFromTheChipAndResizesWithTheDivider() {
        show()
        val (one, two) = openTabs("One", "Two")
        val actions = chip("One").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        compose.runOnIdle { assertTrue(actions.single { it.label == "Open in split view on the right" }.action()) }
        compose.waitForIdle()
        assertEquals(one, tabs.split?.rightId)
        val states = chip("Two").fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        assertEquals("In split view", states)

        val divider = compose.onNodeWithTag(SPLIT_DIVIDER_TAG)
        divider.performSemanticsAction(SemanticsActions.SetProgress) { it(0.01f) }
        compose.waitForIdle()
        assertTrue("never narrower than a pane may be", tabs.split!!.ratio >= 0.2f)
        val swap = divider.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        compose.runOnIdle { swap.single { it.label == "Swap sides" }.action() }
        assertEquals(two, tabs.split?.rightId)
    }

    @Test
    fun theCompactTierHasNoSidesToOpenOn() {
        window = PHONE
        show()
        val (one, _) = openTabs("One", "Two")
        compose.runOnIdle { assertFalse(controller.openInSplit(one, SplitSide.Left)) }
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
    }
}
