package org.iloni.fetch.ui.floating

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.browser.ScreenSide
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.CollapseStrategy
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.Fold
import org.iloni.fetch.tier.FoldOrientation
import org.iloni.fetch.tier.FoldState
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.ADDRESS_TAG
import org.iloni.fetch.ui.bar.BAR_TAG
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.bar.NAV_PILL_TAG
import org.iloni.fetch.ui.bar.PARKED_PILL_TAG
import org.iloni.fetch.ui.bar.REOPEN_PILL_TAG
import org.iloni.fetch.ui.bar.TAB_COUNT_TAG
import org.iloni.fetch.ui.bar.WINDOW_PILL_TAG
import org.iloni.fetch.ui.browser.BrowserScreen
import org.iloni.fetch.ui.browser.MENU_FLOATING_TAG
import org.iloni.fetch.ui.devconsole.DEV_CONSOLE_CLOSE_TAG
import org.iloni.fetch.ui.devconsole.DEV_CONSOLE_TAG
import org.iloni.fetch.ui.devconsole.MENU_DEV_CONSOLE_TAG
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.iloni.fetch.ui.peek.PARKED_FLOAT_TAG
import org.iloni.fetch.ui.peek.PEEK_MENU_TAG
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.math.hypot

/** The pill over the bar for a window at the top (spec: Floating tabs): what it does, and what it shares its row with. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h800dp")
class WindowPillScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)

    @After
    fun stopController() {
        scope.cancel()
    }

    private val tabs get() = controller.tabs.value

    /** One on the stage, with Two in a window over it. */
    private fun showFloating(
        window: WindowGeometry = PHONE,
        settings: BrowserSettings = BrowserSettings(),
    ) {
        engine.devConsole.setEnabled(true)
        val repository = FakeSettingsRepository(settings.copy(developerMode = true, devConsoleEnabled = true))
        val library = fakeLibrary()
        compose.setContent {
            FetchTheme {
                BrowserScreen(controller, repository, window, shortcuts = FakeShortcutRepository(), library = library)
            }
        }
        compose.runOnIdle {
            for (title in listOf("One", "Two")) {
                controller.openTab("https://${title.lowercase()}.example/")
                engine.session.finishLoading(title = title)
            }
            tabs.normalTabs.filter { it.isBlank }.forEach { controller.closeTab(it.id) }
            controller.floatTab(tabs.activeTabId!!, ScreenSide.Left)
        }
        settle()
    }

    private fun parkPreview() {
        compose.runOnIdle {
            controller.peekAt("https://three.example/")
            controller.parkPeek()
        }
        settle()
    }

    private fun settle() {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
    }

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag).performClick()
        settle()
    }

    private fun tapMenu(tag: String) {
        tap(MENU_BUTTON_TAG)
        tap(tag)
    }

    private fun back() {
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        settle()
    }

    private fun exists(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun bounds(tag: String): Rect =
        compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun scrollStage(vararg to: Int) {
        val stage = engine.sessions.last { it.state.value.title == "One" }
        compose.runOnUiThread { to.forEach(stage::scrollTo) }
    }

    private fun collapse() {
        scrollStage(200, 400, 800, 1_200)
        settle()
    }

    private fun assertPill(
        says: String,
        isParked: Boolean,
    ) {
        val pill = compose.onNodeWithTag(WINDOW_PILL_TAG)
        pill.assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        pill.assertContentDescriptionEquals(says)
        val config = pill.fetchSemanticsNode().config
        val state = config.getOrNull(SemanticsProperties.StateDescription)
        assertEquals(if (isParked) "Parked at the top" else "Open at the top", state)
        val does = config.getOrNull(SemanticsActions.OnClick)?.label
        assertEquals(if (isParked) "Bring back" else "Park at the edge", does)
    }

    /**
     * In this order from left to right, no glass over another, and all on the screen. Beside a small bar the glass of a
     * preview's pill is smaller than what can be touched of it, which reaches a little way over the gap to the next.
     */
    private fun assertInOrder(vararg tags: String) {
        val places = tags.map(::bounds)
        for ((left, right) in places.zipWithNext()) assertTrue("$places", left.right <= right.left + TOUCH_OVER)
        val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot
        assertTrue("$places in $screen", places.first().left >= 0f && places.last().right <= screen.right)
    }

    @Test
    fun aTapParksTheWindowAndTheNextBringsItBackWithTheFocus() {
        showFloating()
        val two = tabs.floating!!.tabId
        assertPill("Floating tab, Two", isParked = false)
        val pill = bounds(WINDOW_PILL_TAG)
        val bar = bounds(BAR_TAG)
        assertEquals("at the bar's end", bar.right, pill.right, 1f)
        assertTrue("above it", pill.bottom < bar.top)

        tap(WINDOW_PILL_TAG)
        assertEquals(true, tabs.floating?.isParked)
        assertFalse(exists(FLOATING_ROW_TAG))
        assertPill("Floating tab, Two", isParked = true)
        assertEquals("under the same thumb", pill, bounds(WINDOW_PILL_TAG))

        tap(WINDOW_PILL_TAG)
        assertEquals(false, tabs.floating?.isParked)
        assertEquals(two, tabs.activeTabId)
        compose.onNodeWithTag(FLOATING_ROW_TAG).assertIsDisplayed()

        tap(FLOATING_CLOSE_TAG)
        assertFalse("gone with the window", exists(WINDOW_PILL_TAG))
    }

    @Test
    fun ofTwoWindowsItIsForTheOneUsedLast() {
        showFloating()
        tapMenu(MENU_DEV_CONSOLE_TAG)
        assertPill("Dev console", isParked = false)
        tap(WINDOW_PILL_TAG)
        assertFalse(exists(DEV_CONSOLE_TAG))
        assertPill("Dev console", isParked = true)
        tap(WINDOW_PILL_TAG)
        compose.onNodeWithTag(DEV_CONSOLE_TAG).assertIsDisplayed()

        tap(DEV_CONSOLE_CLOSE_TAG)
        assertPill("Floating tab, Two", isParked = true)
        tapMenu(MENU_DEV_CONSOLE_TAG)
        tapMenu(MENU_FLOATING_TAG)
        tap(WINDOW_PILL_TAG)
        assertPill("Floating tab, Two", isParked = true)
    }

    @Test
    fun itMakesWayForWhatIsOverThePage() {
        showFloating()
        val ways =
            listOf<Pair<String, () -> Unit>>(
                "the menu" to { tap(MENU_BUTTON_TAG) },
                "an address" to { tap(ADDRESS_TAG) },
                "the switcher" to { tap(TAB_COUNT_TAG) },
                "a preview" to {
                    compose.runOnIdle { controller.peekAt("https://three.example/") }
                    settle()
                },
            )
        for ((what, open) in ways) {
            assertTrue("before $what", exists(WINDOW_PILL_TAG))
            open()
            assertFalse("under $what", exists(WINDOW_PILL_TAG))
            back()
            // The first may only have sent the keyboard away.
            if (!exists(WINDOW_PILL_TAG)) back()
        }
        assertTrue(exists(WINDOW_PILL_TAG))
    }

    @Test
    fun itSharesTheRowWithAllThatCanBeThere() {
        showFloating()
        val alone = bounds(WINDOW_PILL_TAG)
        parkPreview()
        assertInOrder(NAV_PILL_TAG, PARKED_PILL_TAG, WINDOW_PILL_TAG)
        assertEquals("it has not moved", alone, bounds(WINDOW_PILL_TAG))
        assertEquals("the preview's is its icon", 48f, bounds(PARKED_PILL_TAG).width, 1f)

        compose.runOnIdle {
            controller.openTab("https://four.example/")
            engine.session.finishLoading(title = "Four")
        }
        settle()
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { controller.closeTab(tabs.stageTabId!!) }
        repeat(60) { compose.mainClock.advanceTimeByFrame() }
        assertInOrder(NAV_PILL_TAG, REOPEN_PILL_TAG, PARKED_PILL_TAG, WINDOW_PILL_TAG)
        compose.mainClock.autoAdvance = true
    }

    @Test
    fun aPreviewFloatedFromThePillBesideItTakesItOver() {
        showFloating()
        val two = tabs.floating!!.tabId
        for (isParked in listOf(false, true)) {
            if (isParked) tap(WINDOW_PILL_TAG)
            parkPreview()
            compose.runOnIdle { engine.session.finishLoading(title = "Three") }
            val pill = bounds(PARKED_PILL_TAG)
            compose.onNodeWithTag(PARKED_PILL_TAG).performTouchInput { longClick() }
            settle()
            val menu = bounds(PEEK_MENU_TAG)
            assertTrue("$menu over $pill", menu.bottom <= pill.top && menu.left >= 0f && menu.right <= 360f)
            tap(PARKED_FLOAT_TAG)
            assertFalse(exists(PEEK_MENU_TAG) || exists(PARKED_PILL_TAG))
            assertPill("Floating tab, Three", isParked = false)
            compose.onNodeWithTag(FLOATING_ROW_TAG).assertIsDisplayed()
            assertTrue("the one before is still open", tabs.normalTabs.any { it.id == two })
        }
    }

    @Test
    fun besideASmallBarInTheMiddleTheyStandInARow() {
        showFloating()
        val whole = bounds(WINDOW_PILL_TAG)
        collapse()
        assertInOrder(BAR_TAG, WINDOW_PILL_TAG)
        assertEquals(bounds(BAR_TAG).bottom, bounds(WINDOW_PILL_TAG).bottom, 1f)
        parkPreview()
        assertInOrder(BAR_TAG, PARKED_PILL_TAG, WINDOW_PILL_TAG)
        assertEquals("the address stays in the middle", 180f, bounds(BAR_TAG).center.x, 1f)
        tap(WINDOW_PILL_TAG)
        assertEquals(true, tabs.floating?.isParked)
        scrollStage(1_000, 700, 300)
        settle()
        assertEquals("back where it was", whole, bounds(WINDOW_PILL_TAG))
    }

    @Test
    @Config(qualifiers = "w300dp-h640dp")
    fun aNarrowPhoneHasRoomForThemToo() {
        showFloating(WindowGeometry(widthDp = 300f, heightDp = 640f))
        parkPreview()
        collapse()
        val places = listOf(BAR_TAG, PARKED_PILL_TAG, WINDOW_PILL_TAG).map(::bounds)
        assertTrue("$places", places[0].right <= places[1].left && places[1].left < places[2].left)
        // What can be touched reaches on past the glass.
        assertTrue("$places", places[2].left + 36f <= 300f)
    }

    /** What is between two pills, with their round ends. */
    private fun roomBetween(
        one: Rect,
        other: Rect,
    ): Float {
        fun ends(pill: Rect) = pill.left + pill.height / 2 to pill.right - pill.height / 2
        val (left, right) = ends(one)
        val (otherLeft, otherRight) = ends(other)
        val across = maxOf(0f, left - otherRight, otherLeft - right)
        return hypot(across, one.center.y - other.center.y) - (one.height + other.height) / 2
    }

    /** In every frame of the bar's collapse the two keep clear of each other and of the bar, and none jumps. */
    private fun assertNothingCrossesAsTheBarShrinks(settings: BrowserSettings) {
        showFloating(settings = settings)
        parkPreview()
        compose.mainClock.autoAdvance = false
        scrollStage(200, 400, 800, 1_200)
        val frames =
            List(60) {
                compose.waitForIdle()
                compose.mainClock.advanceTimeByFrame()
                listOf(BAR_TAG, PARKED_PILL_TAG, WINDOW_PILL_TAG).map(::bounds)
            }
        val path = frames.joinToString("\n")
        val height = frames.last().first().height
        for ((bar, preview, window) in frames) {
            assertTrue("$preview $window in\n$path", preview.right <= window.left + TOUCH_OVER)
            // The glass is at the foot of what can be touched, and as high as the small bar in the end.
            val glass = Rect(window.left, window.bottom - height, window.right, window.bottom)
            assertTrue("$window on $bar in\n$path", roomBetween(glass, bar) > -1f)
        }
        for ((from, to) in frames.map { it[2] }.zipWithNext()) {
            assertTrue("from $from to $to in\n$path", (to.bottomRight - from.bottomRight).getDistance() < 40f)
        }
        compose.mainClock.autoAdvance = true
        settle()
    }

    @Test
    fun theyComeDownBesideTheMiddle() =
        assertNothingCrossesAsTheBarShrinks(BrowserSettings(collapseStrategy = CollapseStrategy.Center))

    @Test
    fun theyComeDownBesideABarAtTheRight() {
        assertNothingCrossesAsTheBarShrinks(
            BrowserSettings(collapseStrategy = CollapseStrategy.Side, urlPillSide = UrlPillSide.Right),
        )
        assertInOrder(PARKED_PILL_TAG, WINDOW_PILL_TAG, BAR_TAG)
    }

    @Test
    fun theyComeDownBesideABarAtTheLeft() {
        assertNothingCrossesAsTheBarShrinks(
            BrowserSettings(collapseStrategy = CollapseStrategy.Side, urlPillSide = UrlPillSide.Left),
        )
        assertInOrder(BAR_TAG, PARKED_PILL_TAG, WINDOW_PILL_TAG)
    }

    @Test
    @Config(qualifiers = "w750dp-h832dp")
    fun aWindowAtASideHasNone() {
        showFloating(
            WindowGeometry(
                widthDp = 750f,
                heightDp = 832f,
                folds = listOf(Fold(FoldOrientation.Vertical, FoldState.Flat)),
            ),
        )
        compose.onNodeWithTag(FLOATING_ROW_TAG).assertIsDisplayed()
        assertFalse(exists(WINDOW_PILL_TAG))
    }

    private companion object {
        val PHONE = WindowGeometry(widthDp = 360f, heightDp = 800f)
        const val TOUCH_OVER = 4.5f
    }
}
