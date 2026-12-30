package org.iloni.fetch.ui.browser

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.browser.ScreenSide
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.CollapseStrategy
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.BAR_TAG
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.bar.MINI_PILL_TAG
import org.iloni.fetch.ui.bar.NAV_PILL_TAG
import org.iloni.fetch.ui.bar.PARKED_PILL_TAG
import org.iloni.fetch.ui.bar.TO_TOP_TAG
import org.iloni.fetch.ui.bar.WINDOW_PILL_TAG
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The button to the top of a long page: where it stands, what it scrolls, and what sends it away. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class ToTopScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)
    private var covered by mutableStateOf(false)

    @After
    fun stopController() {
        scope.cancel()
    }

    private fun show(
        geometry: WindowGeometry = PHONE,
        settings: BrowserSettings = BrowserSettings(),
        reducedMotion: Boolean = false,
    ) {
        val repository = FakeSettingsRepository(settings)
        val shortcuts = FakeShortcutRepository()
        val library = fakeLibrary()
        compose.setContent {
            FetchTheme(reducedMotion = reducedMotion) {
                BrowserScreen(
                    controller = controller,
                    settings = repository,
                    window = geometry,
                    shortcuts = shortcuts,
                    library = library,
                    covered = covered,
                )
            }
        }
    }

    private fun open(vararg names: String) {
        for (name in names) {
            compose.runOnIdle {
                controller.openTab("https://${name.lowercase()}.example/")
                engine.session.finishLoading(title = name)
            }
            compose.waitForIdle()
        }
    }

    private val tabs get() = controller.tabs.value

    private fun page(name: String) = engine.sessions.first { it.state.value.title == name }

    private fun id(name: String) = tabs.tabs.first { it.title == name }.id

    private fun rect(tag: String): Rect? =
        compose
            .onAllNodesWithTag(tag, useUnmergedTree = true)
            .fetchSemanticsNodes()
            .singleOrNull()
            ?.let { Rect(it.positionInRoot, it.size.toSize()) }

    private fun isOffered() = rect(TO_TOP_TAG) != null

    private fun px(dp: Int) = with(compose.density) { dp.dp.toPx() }

    private fun pass(millis: Long) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(millis)
        compose.waitForIdle()
    }

    private fun FakeEngineSession.goTo(vararg stops: Int) {
        for (y in stops) {
            compose.runOnUiThread { scrollTo(y) }
            compose.waitForIdle()
        }
    }

    /** Down the page and a little up again, the clock then the test's. */
    private fun FakeEngineSession.scrollBackUp() {
        compose.mainClock.autoAdvance = false
        goTo(1_500, 3_000, 4_000, 3_850)
        pass(LANDING_MS)
    }

    @Test
    fun itStandsAcrossFromBackAndForwardAndTakesThePageUp() {
        show()
        open("One")
        page("One").scrollBackUp()
        val button = rect(TO_TOP_TAG)!!
        val navigation = rect(NAV_PILL_TAG)!!
        assertEquals("in line with them", navigation.center.y, button.center.y, 1f)
        assertEquals("at the bar's end", rect(BAR_TAG)!!.right, button.right, 1f)
        assertTrue("a touch target", button.width >= px(48) && button.height >= px(48))

        compose
            .onNodeWithTag(TO_TOP_TAG)
            .assertHasClickAction()
            .assertContentDescriptionEquals("Scroll to top")
            .performClick()
        assertEquals(listOf(true), page("One").scrollsToTop)
        page("One").goTo(2_000, 0)
        pass(LANDING_MS)
        assertFalse(isOffered())
    }

    @Test
    fun itComesAndGoesWithTheBar() {
        show()
        open("One")
        val page = page("One")
        compose.mainClock.autoAdvance = false
        page.goTo(1_500, 3_000)
        pass(LANDING_MS)
        assertFalse("not on the way down", isOffered())
        for (y in listOf(4_000, 3_000, 2_000)) {
            page.goTo(y, y - 30)
            pass(LANDING_MS)
            assertTrue("as little up as brings the bar back, at $y", isOffered())
            pass(20_000)
            assertTrue("and it stays", isOffered())
            page.goTo(y + 40)
            pass(LANDING_MS)
            assertFalse("down again", isOffered())
        }
        page.goTo(800, 700)
        pass(LANDING_MS)
        assertFalse("within the first screen", isOffered())
    }

    @Test
    fun itComesOverASmallBarThatOnlyATapExpands() {
        show(settings = BrowserSettings(expandOnlyOnTap = true))
        open("One")
        val page = page("One")
        page.scrollBackUp()
        compose.onNodeWithTag(MINI_PILL_TAG, useUnmergedTree = true).assertIsDisplayed()
        val small = rect(BAR_TAG)!!
        val button = rect(TO_TOP_TAG)!!
        assertEquals("as low as the small bar", small.bottom, button.bottom, 1f)
        assertTrue("right beside it: $small $button", button.left - small.right in 1f..px(16))
        page.goTo(3_900)
        pass(LANDING_MS)
        assertFalse("down again", isOffered())
        page.goTo(3_850)
        pass(LANDING_MS)
        assertTrue(isOffered())
        compose.onNodeWithTag(MINI_PILL_TAG, useUnmergedTree = true).performClick()
        pass(LANDING_MS)
        assertTrue("over the full bar", rect(TO_TOP_TAG)!!.bottom < rect(BAR_TAG)!!.top)
    }

    @Test
    fun aParkedPreviewStaysClearOfItAsTheSmallBarExpands() = staysClear(CollapseStrategy.Center)

    @Test
    fun andWithTheSmallBarAtTheSide() = staysClear(CollapseStrategy.Side)

    private fun staysClear(strategy: CollapseStrategy) {
        show(settings = BrowserSettings(collapseStrategy = strategy, expandOnlyOnTap = true))
        open("One")
        compose.runOnUiThread {
            controller.peekAt("https://preview.example/")
            engine.session.finishLoading(title = "Preview")
            controller.parkPeek()
        }
        compose.waitForIdle()
        page("One").scrollBackUp()

        fun check(at: String) {
            // Of what can be touched, the glass has all but this around it.
            val button = rect(TO_TOP_TAG)!!.deflate(px(4))
            for (tag in listOf(PARKED_PILL_TAG, BAR_TAG)) {
                val other = rect(tag)!!.deflate(px(4))
                assertFalse("$at, $tag: $other $button", other.overlaps(button))
            }
        }
        check("beside the small bar")
        val screen = compose.activity.window.decorView.width
        assertTrue("on screen", rect(TO_TOP_TAG)!!.left >= 0f && rect(TO_TOP_TAG)!!.right <= screen)
        compose.onNodeWithTag(MINI_PILL_TAG, useUnmergedTree = true).performClick()
        repeat(60) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            check("frame $it")
        }
        assertTrue("over the full bar", rect(TO_TOP_TAG)!!.bottom < rect(BAR_TAG)!!.top)
    }

    @Test
    fun withReducedMotionThePageIsThereAtOnce() {
        show(reducedMotion = true)
        open("One")
        page("One").scrollBackUp()
        compose.onNodeWithTag(TO_TOP_TAG).performClick()
        assertEquals(listOf(false), page("One").scrollsToTop)
    }

    @Test
    fun theMenuSettingsAndFullscreenSendItAway() {
        show()
        open("One")
        page("One").scrollBackUp()
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        pass(LANDING_MS)
        assertFalse("under the menu", isOffered())
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        pass(LANDING_MS)
        assertTrue(isOffered())
        compose.runOnUiThread { covered = true }
        pass(LANDING_MS)
        assertFalse("under Settings", isOffered())
        compose.runOnUiThread { covered = false }
        pass(LANDING_MS)
        assertTrue(isOffered())
        compose.runOnUiThread { page("One").update { it.copy(isFullScreen = true) } }
        pass(LANDING_MS)
        assertFalse("in fullscreen", isOffered())
    }

    @Test
    fun anotherTabHasNone() {
        show()
        open("One", "Two")
        page("Two").scrollBackUp()
        assertTrue(isOffered())
        compose.runOnUiThread { controller.selectTab(id("One")) }
        pass(LANDING_MS)
        assertFalse(isOffered())
    }

    @Test
    fun aParkedPreviewMovesInwardsForItAndBack() {
        show()
        open("One")
        compose.runOnUiThread {
            controller.peekAt("https://preview.example/")
            engine.session.finishLoading(title = "Preview")
            controller.parkPeek()
        }
        compose.waitForIdle()
        val before = rect(PARKED_PILL_TAG)!!
        page("One").scrollBackUp()
        val button = rect(TO_TOP_TAG)!!
        val pill = rect(PARKED_PILL_TAG)!!
        assertEquals("in the preview's place", before.right, button.right, 1f)
        assertEquals("on its row", pill.center.y, button.center.y, 1f)
        assertTrue("right beside it: $pill $button", button.left - pill.right in 1f..px(16))
        assertTrue("clear of Back and Forward", pill.left > rect(NAV_PILL_TAG)!!.right)
        page("One").goTo(2_000, 0)
        pass(LANDING_MS)
        assertFalse(isOffered())
        assertEquals("back at the end", before.right, rect(PARKED_PILL_TAG)!!.right, 1f)
    }

    @Test
    fun aWindowsPillMovesOverToo() {
        showAllPills(PHONE)
        val row = listOf(NAV_PILL_TAG, PARKED_PILL_TAG, WINDOW_PILL_TAG, TO_TOP_TAG).map { rect(it)!! }
        for ((left, right) in row.zipWithNext()) assertTrue("$left $right", left.right < right.left)
        for (pill in row) assertEquals("on one row", row.first().center.y, pill.center.y, 1f)
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp")
    fun withoutRoomForAllOfThemItHasARowOfItsOwn() {
        showAllPills(WindowGeometry(widthDp = 320f, heightDp = 640f))
        val button = rect(TO_TOP_TAG)!!
        for (tag in listOf(PARKED_PILL_TAG, WINDOW_PILL_TAG, NAV_PILL_TAG)) {
            assertTrue("clear of $tag: $button", button.bottom < rect(tag)!!.top)
        }
    }

    private fun showAllPills(geometry: WindowGeometry) {
        show(geometry)
        open("One", "Two")
        compose.runOnUiThread {
            controller.floatTab(id("One"), ScreenSide.Left)
            controller.peekAt("https://preview.example/")
            engine.session.finishLoading(title = "Preview")
            controller.parkPeek()
        }
        compose.waitForIdle()
        page("Two").scrollBackUp()
    }

    @Test
    fun inSplitViewItIsOverThePaneItScrolls() {
        show()
        open("One", "Two")
        val (one, two) = listOf(id("One"), id("Two"))
        compose.runOnUiThread {
            controller.openPair(one, two)
            controller.selectTab(two)
        }
        compose.waitForIdle()
        page("Two").scrollBackUp()
        val lower = rect(TO_TOP_TAG)!!
        assertEquals("over the bar", rect(NAV_PILL_TAG)!!.center.y, lower.center.y, 1f)

        compose.runOnUiThread { controller.selectTab(one) }
        pass(LANDING_MS)
        assertFalse(isOffered())
        page("One").scrollBackUp()
        val upper = rect(TO_TOP_TAG)!!
        val middle = compose.activity.window.decorView.height / 2f
        assertTrue("at the foot of the upper pane: $upper", upper.bottom < middle && upper.top > middle - px(120))
        compose.onNodeWithTag(TO_TOP_TAG).performClick()
        assertEquals(1, page("One").scrollsToTop.size)
        assertEquals(0, page("Two").scrollsToTop.size)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun unfoldedItIsOverThePaneItScrollsToo() {
        show(WindowGeometry(widthDp = 1280f, heightDp = 800f))
        open("One", "Two")
        page("Two").scrollBackUp()
        val alone = rect(TO_TOP_TAG)!!
        assertEquals("across from Back and Forward", rect(NAV_PILL_TAG)!!.center.y, alone.center.y, 1f)
        val (one, two) = listOf(id("One"), id("Two"))
        compose.runOnUiThread {
            controller.openPair(one, two)
            controller.selectTab(one)
        }
        pass(LANDING_MS)
        page("One").scrollBackUp()
        val button = rect(TO_TOP_TAG)!!
        assertTrue("at the left, where that page is: $button", button.right < px(640))
        assertTrue("above Back and Forward", button.bottom < rect(NAV_PILL_TAG)!!.top)
    }

    private companion object {
        val PHONE = WindowGeometry(widthDp = 411f, heightDp = 914f)

        /** Longer than its spring takes. */
        const val LANDING_MS = 800L
    }
}
