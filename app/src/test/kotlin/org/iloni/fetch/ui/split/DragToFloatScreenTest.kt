package org.iloni.fetch.ui.split

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.browser.FloatingTab
import org.iloni.fetch.browser.ScreenSide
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
import org.iloni.fetch.ui.bar.MINI_PILL_TAG
import org.iloni.fetch.ui.bar.TAB_CHIP_TAG
import org.iloni.fetch.ui.browser.BrowserScreen
import org.iloni.fetch.ui.browser.FLOATING_PAGE_TAG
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

/** A tab dragged out of the strip to the middle of a screen's edge, where it floats (spec: Floating tabs). */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w1280dp-h800dp")
class DragToFloatScreenTest {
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
    private val rightEdge get() = Offset(root.width - 30f, root.height * 0.45f)
    private val leftEdge get() = Offset(30f, root.height * 0.45f)
    private val middle get() = Offset(root.width * 0.5f, root.height * 0.4f)

    @Test
    fun theTargetsShowOnceTheTabIsLiftedAndOneGrowsIntoTheWindow() {
        show()
        openTabs("One", "Two")
        val page = bounds(ENGINE_SURFACE_TAG)
        drag("One", middle, release = false)
        val waiting = ScreenSide.entries.map { bounds(floatTargetTag(it)) }
        for (target in waiting) assertEquals("$target", 48f to 140f, target.width to target.height)
        assertEquals(0f, waiting.first().left, 0f)
        assertEquals(root.right, waiting.last().right, 0f)

        chip("One").performTouchInput { moveTo(leftEdge - chipAt) }
        compose.waitForIdle()
        assertFalse("it is not split view", exists(SPLIT_DROP_ZONE_TAG))
        val outline = bounds(FLOAT_DROP_ZONE_TAG)
        assertTrue("$outline", outline.width in 350f..430f && outline.height > 400f)
        assertEquals("the page has the screen", page, bounds(ENGINE_SURFACE_TAG))
        assertNull("nothing floats yet", tabs.floating)
    }

    @Test
    fun thePageStaysWhereItIsAllTheWayToTheEdgeAndBack() {
        show()
        openTabs("One", "Two")
        val page = bounds(ENGINE_SURFACE_TAG)
        drag("One", middle, release = false)
        val steps = (1..8).map { it / 8f }
        val held = chipAt
        // Waiting until all is still would have the finger rest, too.
        compose.mainClock.autoAdvance = false
        for (share in steps + steps.reversed()) {
            chip("One").performTouchInput { moveTo(middle + (rightEdge - middle) * share - held) }
            compose.mainClock.advanceTimeBy(100)
            assertEquals("at $share", page, bounds(ENGINE_SURFACE_TAG))
            assertFalse("at $share", exists(SPLIT_DROP_ZONE_TAG))
            if (share == 1f) assertTrue(exists(FLOAT_DROP_ZONE_TAG))
        }
    }

    @Test
    fun letGoThereItFloatsAtThatSideWithTheFocus() {
        show()
        val (one, two) = openTabs("One", "Two")
        drag("One", rightEdge, release = false)
        val outline = bounds(FLOAT_DROP_ZONE_TAG)
        chip("One").performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(FloatingTab(one, ScreenSide.Right, hasFocus = true), tabs.floating)
        assertEquals(two, tabs.stageTabId)
        assertNull(tabs.split)
        val window = bounds(FLOATING_PAGE_TAG)
        assertEquals(outline.left, window.left, 1f)
        assertEquals(outline.right, window.right, 1f)
        assertEquals("the row at its foot", outline.bottom, bounds(FLOATING_ROW_TAG).bottom, 1f)
        assertFalse(exists(LIFTED_TAB_TAG))
        assertFalse(exists(FLOAT_DROP_ZONE_TAG))
    }

    @Test
    fun theActiveTabLeavesTheOneShownLastOnTheScreen() {
        show()
        val (one, _, three) = openTabs("One", "Two", "Three")
        compose.runOnIdle { controller.selectTab(one) }
        compose.waitForIdle()
        drag("One", leftEdge)
        assertEquals(one, tabs.floating?.tabId)
        assertEquals(ScreenSide.Left, tabs.floating?.side)
        assertEquals(three, tabs.stageTabId)
    }

    @Test
    fun anotherTakesItsPlaceAtTheSideItIsLetGoAt() {
        show()
        val (one, two, three) = openTabs("One", "Two", "Three")
        drag("One", leftEdge)
        drag("Two", rightEdge)
        assertEquals(FloatingTab(two, ScreenSide.Right, hasFocus = true), tabs.floating)
        assertEquals(three, tabs.stageTabId)
        assertFalse(tabs.isOnScreen(one))
        assertTrue("its window is there", bounds(FLOATING_ROW_TAG).center.x > root.center.x)
    }

    @Test
    fun theFloatingTabItselfGoesToTheOtherSideOrIntoAPane() {
        show()
        val (one, two) = openTabs("One", "Two")
        drag("One", leftEdge)
        drag("One", middle, release = false)
        assertFalse("it is there already", exists(floatTargetTag(ScreenSide.Left)))
        chip("One").performTouchInput { moveTo(rightEdge - chipAt) }
        chip("One").performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(ScreenSide.Right, tabs.floating?.side)
        assertTrue(bounds(FLOATING_ROW_TAG).center.x > root.center.x)
        assertFalse(exists(LIFTED_TAB_TAG))

        drag("One", Offset(root.width * 0.2f, root.height * 0.4f))
        assertNull(tabs.floating)
        assertEquals(SplitPair(one, two), tabs.split)
    }

    @Test
    fun aParkedOneComesOutWhereItIsLetGo() {
        show()
        val (one) = openTabs("One", "Two")
        drag("One", leftEdge)
        compose.runOnIdle { controller.parkFloating() }
        compose.waitForIdle()
        drag("One", leftEdge)
        assertEquals(FloatingTab(one, ScreenSide.Left, hasFocus = true), tabs.floating)
        assertTrue(exists(FLOATING_ROW_TAG))
    }

    @Test
    fun aPinnedTabFloatsAsAnyOther() {
        show()
        val (one) = openTabs("One", "Two")
        compose.runOnIdle { controller.pinTabs(listOf(one)) }
        compose.waitForIdle()
        val icon = compose.onAllNodesWithTag(TAB_CHIP_TAG)[0]
        val from = icon.fetchSemanticsNode().boundsInRoot
        icon.performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            val way = leftEdge - from.topLeft - center
            repeat(STEPS) { moveBy(way / STEPS.toFloat()) }
            up()
        }
        compose.waitForIdle()
        assertEquals(one, tabs.floating?.tabId)
        assertTrue(tabs.find(one)!!.isPinned)
    }

    @Test
    fun broughtBackToTheMiddleOrCancelledItFloatsNowhere() {
        show()
        openTabs("One", "Two")
        val before = tabs
        drag("One", leftEdge, release = false)
        chip("One").performTouchInput { moveTo(middle - chipAt) }
        compose.waitForIdle()
        assertFalse(exists(FLOAT_DROP_ZONE_TAG))
        chip("One").performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(before, tabs)

        drag("One", leftEdge, release = false)
        chip("One").performTouchInput { cancel() }
        compose.waitForIdle()
        assertEquals(before, tabs)
        assertFalse(exists(LIFTED_TAB_TAG))
    }

    @Test
    fun aFoldInTheMiddleOfItPutsTheTabBack() {
        show()
        openTabs("One", "Two")
        drag("One", leftEdge, release = false)
        window = WindowGeometry(widthDp = 412f, heightDp = 892f)
        compose.waitForIdle()
        assertNull(tabs.floating)
        assertFalse(exists(LIFTED_TAB_TAG))
        assertFalse(exists(FLOAT_DROP_ZONE_TAG))
    }

    @Test
    fun withReducedMotionItIsThereAtOnce() {
        show(reducedMotion = true)
        val (one) = openTabs("One", "Two")
        drag("One", leftEdge)
        assertEquals(one, tabs.floating?.tabId)
        assertTrue(exists(FLOATING_ROW_TAG))
        assertFalse(exists(LIFTED_TAB_TAG))
    }

    @Test
    fun aNewTabPageHasNoTargets() {
        show()
        openTabs("One")
        compose.runOnIdle { controller.openNewTabPage() }
        compose.waitForIdle()
        val icon = compose.onAllNodesWithTag(TAB_CHIP_TAG)[1]
        icon.performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            repeat(STEPS) { moveBy(Offset(0f, -20f)) }
        }
        compose.waitForIdle()
        assertTrue(exists(LIFTED_TAB_TAG))
        for (side in ScreenSide.entries) assertFalse(exists(floatTargetTag(side)))
    }

    /** Where the chip a touch is told by begins, in the root. */
    private val chipAt get() = chip("One").fetchSemanticsNode().boundsInRoot.topLeft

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
