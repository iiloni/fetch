package org.iloni.fetch.ui.browser

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.ENGINE_SURFACE_TAG
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.ADDRESS_FIELD_TAG
import org.iloni.fetch.ui.bar.BAR_TAG
import org.iloni.fetch.ui.bar.TAB_COUNT_TAG
import org.iloni.fetch.ui.bar.TAB_STRIP_NEW_TAG
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.iloni.fetch.ui.tabs.TAB_HERO_TAG
import org.iloni.fetch.ui.tabs.TAB_NEW_TAG
import org.iloni.fetch.ui.tabs.TAB_SEGMENT_PRIVATE_TAG
import org.iloni.fetch.ui.tabs.TAB_SWITCHER_TAG
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** A new tab's page coming in on the screen, from the bar and from the tab switcher, frame by frame. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class NewTabEntranceScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)

    @After
    fun stopController() {
        scope.cancel()
    }

    private fun show(
        window: WindowGeometry = PHONE,
        reducedMotion: Boolean = false,
    ) {
        compose.setContent {
            FetchTheme(reducedMotion = reducedMotion) {
                BrowserScreen(
                    controller = controller,
                    settings = FakeSettingsRepository(),
                    window = window,
                    shortcuts = FakeShortcutRepository(),
                    library = fakeLibrary(),
                )
            }
        }
    }

    private fun load(isPrivate: Boolean = false) {
        compose.runOnIdle {
            if (isPrivate) controller.openTab(isPrivate = true)
            controller.openSession().loadUrl("https://one.example/")
            engine.session.finishLoading(title = "One")
        }
        compose.waitForIdle()
    }

    private val tabs get() = controller.tabs.value

    /** Holds the tab count just until the new tab shows, so no frame of its way in is missed. */
    private fun holdTheTabCount() {
        val before = tabs.activeTabId
        val done = { tabs.activeTabId != before || present(ADDRESS_FIELD_TAG) }
        compose.onNodeWithTag(TAB_COUNT_TAG).performTouchInput { down(center) }
        repeat(HOLD_FRAMES) { if (!done()) compose.mainClock.advanceTimeByFrame() }
        compose.onRoot().performTouchInput { up() }
        assertTrue("the hold showed a new tab", done())
    }

    /** Leaves a new tab page for the page of the tab before it; its session is open if it was used. */
    private fun leaveANewTabBehind(used: Boolean) {
        compose.runOnIdle {
            val page = tabs.activeTabId!!
            controller.openNewTabPage()
            if (used) controller.openSession()
            controller.selectTab(page)
        }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_000)
        assertFalse(present(LEAVING_PAGE_TAG))
    }

    // From the bar

    @Test
    fun aHeldTabCountGrowsTheNewTabOutOfThePillOverThePage() {
        show()
        load()
        assertGrowsOutOfThePill(WORDMARK_TAG)
        assertEquals(2, tabs.normalTabs.size)
    }

    @Test
    fun aHeldTabCountGrowsANewPrivateTabOutOfThePill() {
        show()
        load(isPrivate = true)
        assertGrowsOutOfThePill(PRIVATE_NEW_TAB_TAG)
        assertEquals(2, tabs.privateTabs.size)
    }

    @Test
    fun aNewTabThatWasOpenAlreadyGrowsOutOfThePillAsANewOneDoes() {
        show()
        load()
        leaveANewTabBehind(used = false)
        assertGrowsOutOfThePill(WORDMARK_TAG)
        assertEquals(2, tabs.normalTabs.size)
    }

    @Test
    fun theEnginesBlankPageNeverHidesWhatAUsedNewTabGrowsOver() {
        show()
        load()
        leaveANewTabBehind(used = true)
        compose.mainClock.autoAdvance = false
        holdTheTabCount()
        repeat(MIDWAY_FRAMES) {
            frame()
            assertTrue("the last page is still there", present(LEAVING_PAGE_TAG))
            assertEquals("and only its surface is", 1, count(ENGINE_SURFACE_TAG))
        }
        settle()
        assertFalse(present(LEAVING_PAGE_TAG))
        assertEquals("the new tab has its own once it is in", 1, count(ENGINE_SURFACE_TAG))
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertIsFocused()
        assertEquals(2, tabs.normalTabs.size)
    }

    private fun assertGrowsOutOfThePill(content: String) {
        val pill = bounds(BAR_TAG)
        compose.mainClock.autoAdvance = false
        holdTheTabCount()

        // Frame by frame the page rises from the pill to its place, over the last tab's page.
        val centers = mutableListOf<Float>()
        val widths = mutableListOf<Float>()
        repeat(FRAMES) {
            frame()
            if (!present(content)) {
                assertTrue("the last page stays until the new one shows", present(LEAVING_PAGE_TAG))
                return@repeat
            }
            val at = bounds(content)
            centers += at.center.y
            widths += at.width
        }
        settle()
        val rest = bounds(content)
        val way = pill.center.y - rest.center.y
        assertTrue("starts by the pill ($pill): ${centers.first()}", pill.center.y - centers.first() < way * 0.3f)
        assertTrue("starts smaller: ${widths.first()} of ${rest.width}", widths.first() < rest.width * 0.9f)
        assertTrue("only rises: $centers", centers.zipWithNext().all { (a, b) -> b <= a + 0.5f })
        assertTrue("moves in many steps: $centers", centers.distinct().size > MIN_STEPS)
        assertFalse("the last page is let go", present(LEAVING_PAGE_TAG))
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertIsFocused()
    }

    @Test
    fun theLastPageStaysUnderTheNewTabUntilItIsCovered() {
        show()
        load()
        compose.mainClock.autoAdvance = false
        holdTheTabCount()
        repeat(MIDWAY_FRAMES) {
            frame()
            assertTrue("the last page is still there", present(LEAVING_PAGE_TAG))
        }
        compose.onNodeWithTag(NEW_TAB_TAG).assertExists()
        settle()
        assertFalse(present(LEAVING_PAGE_TAG))
    }

    @Test
    fun askingForANewTabOnOneLeavesThePageWhereItIs() {
        show()
        compose.waitForIdle()
        assertStaysPut(WORDMARK_TAG)
        assertEquals(1, tabs.normalTabs.size)
    }

    @Test
    fun askingForAPrivateTabOnOneLeavesThePageWhereItIs() {
        show()
        compose.runOnIdle { controller.openTab(isPrivate = true) }
        compose.waitForIdle()
        assertStaysPut(PRIVATE_NEW_TAB_TAG)
        assertEquals(1, tabs.privateTabs.size)
    }

    /** The page showing is the very page the new tab has: one copy of it, which never moves. */
    private fun assertStaysPut(content: String) {
        val rest = bounds(content)
        compose.mainClock.autoAdvance = false
        holdTheTabCount()
        repeat(FRAMES) {
            frame()
            assertEquals(1, count(content))
            assertEquals(rest, bounds(content))
        }
        settle()
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertIsFocused()
        assertEquals(1, count(NEW_TAB_TAG))
        compose.onNodeWithTag(content).assertIsDisplayed()
    }

    @Test
    fun withReducedMotionTheNewTabStaysInPlace() {
        show(reducedMotion = true)
        load()
        compose.mainClock.autoAdvance = false
        holdTheTabCount()
        val seen = mutableListOf<Rect>()
        repeat(FRAMES) {
            frame()
            if (present(WORDMARK_TAG)) seen += bounds(WORDMARK_TAG)
        }
        settle()
        assertEquals("it only fades, where it stands", setOf(bounds(WORDMARK_TAG)), seen.toSet())
        assertFalse(present(LEAVING_PAGE_TAG))
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun tabsOpenedInQuickSuccessionFromTheStripSettle() {
        show(TABLET)
        load()
        compose.mainClock.autoAdvance = false
        // The strip still takes taps for a moment as it steps aside for the address field.
        repeat(3) {
            if (present(TAB_STRIP_NEW_TAG)) compose.onNodeWithTag(TAB_STRIP_NEW_TAG).performClick()
            frame()
        }
        settle()
        assertTrue(tabs.normalTabs.size > 1)
        assertSettled()
    }

    @Test
    fun leavingTheNewTabMidwayLeavesNothingBehind() {
        show()
        load()
        val first = tabs.activeTabId!!
        compose.mainClock.autoAdvance = false
        holdTheTabCount()
        repeat(MIDWAY_FRAMES) { frame() }
        compose.runOnUiThread { controller.selectTab(first) }
        settle()
        compose.onNodeWithTag(NEW_TAB_TAG).assertDoesNotExist()
        assertTrue(present(ENGINE_SURFACE_TAG))
        assertFalse(present(LEAVING_PAGE_TAG))

        // The next one comes in from the start again.
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertGrowsOutOfThePill(WORDMARK_TAG)
    }

    // From the tab switcher

    @Test
    fun theSwitchersNewTabGrowsOutOfItsButton() {
        show()
        load()
        assertGrowsOutOfTheSwitcher(WORDMARK_TAG)
        assertEquals(2, tabs.normalTabs.size)
    }

    @Test
    fun theSwitchersNewTabGrowsOutOfItsButtonThoughItWasOpenAlready() {
        show()
        load()
        leaveANewTabBehind(used = true)
        assertGrowsOutOfTheSwitcher(WORDMARK_TAG)
        assertEquals(2, tabs.normalTabs.size)
    }

    @Test
    fun theSwitchersNewTabGrowsOutOfItsButtonOverTheOneOnScreen() {
        show()
        compose.waitForIdle()
        assertGrowsOutOfTheSwitcher(WORDMARK_TAG)
        assertEquals(1, tabs.normalTabs.size)
    }

    @Test
    fun theSwitchersNewPrivateTabGrowsOutOfItsButton() {
        show()
        load()
        compose.onNodeWithTag(TAB_COUNT_TAG).performClick()
        compose.onNodeWithTag(TAB_SEGMENT_PRIVATE_TAG).performClick()
        assertGrowsOutOfTheSwitcher(PRIVATE_NEW_TAB_TAG)
        assertEquals(1, tabs.privateTabs.size)
        assertTrue(tabs.isPrivate)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun inTheExpandedTierTheSwitchersNewTabGrowsOutOfItsButton() {
        show(TABLET)
        load()
        compose.onNodeWithTag(BAR_TAG).performTouchInput {
            down(center)
            repeat(10) { moveBy(Offset(0f, -20f)) }
            up()
        }
        assertGrowsOutOfTheSwitcher(WORDMARK_TAG)
    }

    private fun assertGrowsOutOfTheSwitcher(content: String) {
        if (!present(TAB_SWITCHER_TAG)) compose.onNodeWithTag(TAB_COUNT_TAG).performClick()
        compose.waitForIdle()
        val button = bounds(TAB_NEW_TAG)
        compose.mainClock.autoAdvance = false
        // A second tap finds the switcher already leaving.
        compose.onNodeWithTag(TAB_NEW_TAG).performTouchInput {
            repeat(2) {
                down(center)
                up()
            }
        }
        val offsets = mutableListOf<Float>()
        repeat(FRAMES) {
            frame()
            assertFalse("no card stands in for the new tab", present(TAB_HERO_TAG))
            if (present(content)) offsets += (bounds(content).center - button.center).getDistance()
        }
        settle()
        val rest = (bounds(content).center - button.center).getDistance()
        assertTrue("starts by the button: ${offsets.first()} of $rest", offsets.first() < rest * 0.5f)
        assertTrue("only leaves it: $offsets", offsets.zipWithNext().all { (a, b) -> b >= a - 1f })
        assertTrue("moves in many steps: $offsets", offsets.distinct().size > MIN_STEPS)
        assertSettled()
    }

    @Test
    fun withReducedMotionTheSwitchersNewTabStaysInPlace() {
        show(reducedMotion = true)
        load()
        compose.onNodeWithTag(TAB_COUNT_TAG).performClick()
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(TAB_NEW_TAG).performClick()
        val seen = mutableSetOf<Rect>()
        repeat(FRAMES) {
            frame()
            if (present(WORDMARK_TAG)) seen += bounds(WORDMARK_TAG)
        }
        settle()
        assertEquals(setOf(bounds(WORDMARK_TAG)), seen)
        assertSettled()
    }

    /** The new tab page is all there is, ready for an address. */
    private fun assertSettled() {
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertDoesNotExist()
        assertEquals(1, count(NEW_TAB_TAG))
        assertFalse("the last page is let go", present(LEAVING_PAGE_TAG))
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertIsFocused()
        // Its surface takes the whole screen: a tap in its top corner ends editing.
        compose.onRoot().performTouchInput {
            down(topLeft + Offset(8f, 8f))
            up()
        }
        compose.waitForIdle()
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertDoesNotExist()
    }

    private fun frame() {
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    private fun settle() {
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
    }

    private fun count(tag: String): Int =
        compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().size

    private fun present(tag: String): Boolean = count(tag) > 0

    /** Where [tag] is drawn, whole: the growing surface cuts off part of what is on it. */
    private fun bounds(tag: String): Rect {
        val coordinates =
            compose
                .onNodeWithTag(tag, useUnmergedTree = true)
                .fetchSemanticsNode()
                .layoutInfo.coordinates
        return coordinates.findRootCoordinates().localBoundingBoxOf(coordinates, clipBounds = false)
    }

    private companion object {
        val PHONE = WindowGeometry(widthDp = 411f, heightDp = 914f)
        val TABLET = WindowGeometry(widthDp = 1280f, heightDp = 800f)

        /** Past the end of the entrance, and of the switcher's way out. */
        const val FRAMES = 60

        /** Well past the time a hold takes. */
        const val HOLD_FRAMES = 60

        /** Into the entrance, well before it settles. */
        const val MIDWAY_FRAMES = 6

        /** Growing takes well over this many frames. */
        const val MIN_STEPS = 6
    }
}
