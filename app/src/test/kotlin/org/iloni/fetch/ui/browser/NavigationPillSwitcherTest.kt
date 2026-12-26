package org.iloni.fetch.ui.browser

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.core.data.settings.BarAction
import org.iloni.fetch.core.data.settings.BarButtons
import org.iloni.fetch.core.data.settings.BarForm
import org.iloni.fetch.core.data.settings.BarGestures
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.SwipeUp
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.testing.BackGestures
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.BAR_TAG
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.bar.NAV_BACK_TAG
import org.iloni.fetch.ui.bar.NAV_FORWARD_TAG
import org.iloni.fetch.ui.bar.NAV_PILL_TAG
import org.iloni.fetch.ui.bar.TAB_COUNT_TAG
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.iloni.fetch.ui.tabs.TAB_CARD_TAG
import org.iloni.fetch.ui.tabs.TAB_DONE_TAG
import org.iloni.fetch.ui.tabs.TAB_NAVIGATION_STAND_IN_TAG
import org.iloni.fetch.ui.tabs.TAB_NEW_TAG
import org.iloni.fetch.ui.tabs.TAB_SWITCHER_TAG
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.math.abs

/**
 * The Back / Forward pill through the tab switcher's transition, frame by frame: it flies past the screen
 * edge as the switcher comes in and back as it goes, never jumping, and lands as the page's own pill.
 * With a page in the finger's hold it is in `TabSwitcherPullTest`.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class NavigationPillSwitcherTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val back = BackGestures(compose)
    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)
    private var window by mutableStateOf(PHONE)

    @After
    fun stopController() {
        scope.cancel()
    }

    private fun show(
        geometry: WindowGeometry = PHONE,
        settings: BrowserSettings = BrowserSettings(),
        reducedMotion: Boolean = false,
        direction: LayoutDirection = LayoutDirection.Ltr,
    ): FakeSettingsRepository {
        window = geometry
        val repository = FakeSettingsRepository(settings)
        val shortcuts = FakeShortcutRepository()
        val library = fakeLibrary()
        compose.setContent {
            FetchTheme(reducedMotion = reducedMotion) {
                CompositionLocalProvider(LocalLayoutDirection provides direction) {
                    BrowserScreen(
                        controller = controller,
                        settings = repository,
                        window = window,
                        shortcuts = shortcuts,
                        library = library,
                    )
                }
            }
        }
        return repository
    }

    /** A tab of its own that has been to [pages] pages, named [title]. */
    private fun open(
        title: String,
        pages: Int = 1,
    ) {
        compose.runOnIdle {
            controller.openTab()
            repeat(pages) { page ->
                controller.openSession().loadUrl("https://${title.lowercase()}.example/$page")
                engine.session.finishLoading(title = title)
            }
        }
        compose.waitForIdle()
    }

    private fun exists(tag: String) =
        compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun rect(tag: String): Rect? =
        compose
            .onAllNodesWithTag(tag, useUnmergedTree = true)
            .fetchSemanticsNodes()
            .singleOrNull()
            ?.let { Rect(it.positionInRoot, it.size.toSize()) }
            ?.takeIf { it.width > 0f }

    /** The pill in sight: the switcher's while it is there, else the bar's; null when neither is. */
    private fun pill(): Rect? = if (exists(TAB_SWITCHER_TAG)) rect(TAB_NAVIGATION_STAND_IN_TAG) else rect(NAV_PILL_TAG)

    private fun frame() {
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    /** Where the pill is each frame, from doing [start] until everything has settled. */
    private fun frames(start: () -> Unit): List<Rect?> {
        compose.mainClock.autoAdvance = false
        val seen = mutableListOf(pill())
        start()
        repeat(FRAMES) {
            frame()
            seen += pill()
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        return seen
    }

    private fun tapTabs() = compose.onNodeWithTag(TAB_COUNT_TAG).performClick()

    private fun openSwitcher() {
        tapTabs()
        compose.waitForIdle()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertIsDisplayed()
    }

    private fun pick(title: String) =
        compose.onNode(hasTestTag(TAB_CARD_TAG) and hasText(title, substring = true)).performClick()

    private fun px(dp: Int) = with(compose.density) { dp.dp.toPx() }

    private fun rootWidth() =
        compose.activity.window.decorView.width
            .toFloat()

    /** From [rest] out past the left edge, or the right one, without a jump and only that way. */
    private fun assertFliesOut(
        rest: Rect,
        frames: List<Rect?>,
        left: Boolean = true,
    ) {
        val way = frames.filterNotNull()
        val out = if (left) rest.right else rootWidth() - rest.left
        assertEquals("from its place", rest.left, way.first().left, 1f)
        assertTrue("seen on its way: $way", way.count { abs(it.left - rest.left) in 2f..out } > 5)
        way.zipWithNext { a, b ->
            val step = if (left) a.left - b.left else b.left - a.left
            assertTrue("one way, without a jump: $a to $b", step in -1f..out * MAX_STEP)
        }
        assertTrue("clear of the screen: ${way.last()}", abs(way.last().left - rest.left) >= out * CLEAR)
        assertEquals("and gone", null, frames.last())
    }

    /** The same the other way, ending at rest. */
    private fun assertFliesIn(
        rest: Rect,
        frames: List<Rect?>,
        left: Boolean = true,
    ) {
        assertEquals("not there at first", null, frames.first())
        assertFalse("never gone once there: $frames", frames.dropWhile { it == null }.any { it == null })
        assertFliesOut(rest, frames.reversed(), left)
    }

    @Test
    fun itFliesOutWithTheSwitcherAndBackWithDone() {
        show()
        open("One", pages = 2)
        val rest = pill()!!
        assertFliesOut(rest, frames { tapTabs() })
        assertFliesIn(rest, frames { compose.onNodeWithTag(TAB_DONE_TAG).performClick() })
        compose.onNodeWithTag(NAV_BACK_TAG).assertIsEnabled().performClick()
        assertEquals(
            "https://one.example/0",
            controller.session.value!!
                .state.value.url,
        )
    }

    @Test
    fun aPlainSwipeUpSendsItOutFromWhereTheFingerLiftedItTo() {
        show(settings = BrowserSettings(gestures = BarGestures(swipeUp = SwipeUp.TabSwitcher)))
        open("One")
        val rest = pill()!!
        compose.onNodeWithTag(BAR_TAG).performTouchInput {
            down(center)
            repeat(5) { moveBy(Offset(0f, -20.dp.toPx())) }
        }
        compose.waitForIdle()
        val lifted = pill()!!
        assertTrue("lifted: $rest to $lifted", lifted.top < rest.top - px(8))
        val frames = frames { compose.onNodeWithTag(BAR_TAG).performTouchInput { up() } }
        frames.filterNotNull().zipWithNext { a, b ->
            assertTrue("down again without a jump: $a to $b", b.top - a.top in -px(4)..px(12))
        }
        assertFliesOut(rest, frames)
    }

    @Test
    fun aBackGestureBringsItPartOfTheWayAndCalledOffItGoesAgain() {
        show()
        open("One")
        val rest = pill()!!
        openSwitcher()
        assertEquals(null, pill())
        back.swipe(0.8f)
        val held = pill()!!
        assertTrue("its end is in sight: $held", held.right > px(8) && held.left < rest.left - px(8))

        val away = frames { back.cancel() }
        assertEquals(held.left, away.first()!!.left, 1f)
        assertEquals(null, away.last())
        assertTrue(exists(TAB_SWITCHER_TAG))

        back.swipe(0.8f)
        val home = frames { back.commit() }.filterNotNull()
        assertEquals(held.left, home.first().left, 1f)
        home.zipWithNext { a, b -> assertTrue("$a to $b", b.left - a.left in -1f..rest.right * MAX_STEP) }
        assertEquals(rest, home.last())
    }

    @Test
    fun turnedBackMidwayItComesBackFromThere() {
        show()
        open("One")
        val rest = pill()!!
        compose.mainClock.autoAdvance = false
        tapTabs()
        repeat(12) { frame() }
        val midway = pill()!!
        assertTrue("on its way: $midway", midway.left < rest.left - px(8))
        val home = frames { back.commit() }.filterNotNull()
        assertEquals(midway.left, home.first().left, 1f)
        home.zipWithNext { a, b ->
            assertTrue("$a to $b", abs(b.left - a.left) <= rest.right * MAX_STEP)
        }
        assertEquals(rest, home.last())
    }

    @Test
    fun itComesBackAsThePillOfThePagePicked() {
        show()
        open("One", pages = 2)
        open("Two")
        compose.onNodeWithTag(NAV_BACK_TAG).assertIsNotEnabled()
        val rest = pill()!!
        openSwitcher()

        compose.mainClock.autoAdvance = false
        pick("One")
        frame()
        frame()
        // What the switcher shows is a recording of this one.
        compose.onNodeWithTag(NAV_BACK_TAG, useUnmergedTree = true).assertIsEnabled()
        compose.onNodeWithTag(NAV_FORWARD_TAG, useUnmergedTree = true).assertIsNotEnabled()
        val home = frames { }.filterNotNull()
        home.zipWithNext { a, b -> assertTrue("$a to $b", b.left - a.left in -1f..rest.right * MAX_STEP) }
        assertEquals(rest, home.last())
    }

    @Test
    fun aNewTabPageHasNoneComingIn() {
        show()
        compose.runOnIdle { controller.openTab() }
        open("One")
        // One tab is the new tab page, whose card has no page's name.
        openSwitcher()
        val blank =
            controller.tabs.value.normalTabs
                .indexOfFirst { it.isBlank }
        val coming = frames { compose.onAllNodesWithTag(TAB_CARD_TAG)[blank].performClick() }
        assertFalse(exists(TAB_SWITCHER_TAG))
        assertNoneInSight(coming)
    }

    @Test
    fun aNewTabFromTheSwitcherHasNoneComingIn() {
        show()
        open("One")
        openSwitcher()
        assertNoneInSight(frames { compose.onNodeWithTag(TAB_NEW_TAG).performClick() })
        assertFalse(exists(NAV_PILL_TAG))
    }

    @Test
    fun aPageWithoutThePillGetsOneFromThePagePicked() {
        show()
        open("One")
        val rest = pill()!!
        compose.runOnIdle { controller.openTab() }
        compose.waitForIdle()
        assertEquals(null, pill())
        assertNoneInSight(frames { tapTabs() })
        assertFliesIn(rest, frames { pick("One") })
    }

    @Test
    fun oneThatWasOutForTheMenuStaysOutTillTheSwitcherGoes() {
        // Off the bar, the tab count is in the menu.
        show(settings = buttons(BarForm.Pill.defaultButtons.without(BarAction.Tabs)))
        open("One")
        val rest = pill()!!
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        compose.waitForIdle()
        assertFalse(exists(NAV_PILL_TAG))
        assertNoneInSight(frames { compose.onNodeWithTag(MENU_TABS_TAG).performClick() })
        assertTrue(exists(TAB_SWITCHER_TAG))
        assertFliesIn(rest, frames { compose.onNodeWithTag(TAB_DONE_TAG).performClick() })
    }

    @Test
    fun withBothButtonsOnTheBarThereIsNoneAndWithOneTheOtherFlies() {
        val both = BarButtons(after = listOf(BarAction.Back, BarAction.Forward, BarAction.Tabs))
        val settings = show(settings = buttons(both))
        open("One")
        assertNoneInSight(frames { tapTabs() })
        assertNoneInSight(frames { back.commit() })
        compose.runOnIdle {
            settings.current.value = buttons(BarButtons(after = listOf(BarAction.Back, BarAction.Tabs)))
        }
        compose.waitForIdle()
        val rest = pill()!!
        assertEquals("one button wide", rest.height, rest.width, 1f)
        assertFliesOut(rest, frames { tapTabs() })
        assertFliesIn(rest, frames { back.commit() })
    }

    private fun buttons(onBar: BarButtons) = BrowserSettings(customBarButtons = mapOf(BarForm.Pill to onBar))

    @Test
    fun behindTheSwitcherItIsOutOfReach() {
        show()
        open("One")
        openSwitcher()

        fun hidden() =
            compose
                .onNodeWithTag(NAV_PILL_TAG, useUnmergedTree = true)
                .fetchSemanticsNode()
                .config
                .contains(SemanticsProperties.HideFromAccessibility)
        assertTrue(hidden())
        compose.onNodeWithTag(TAB_DONE_TAG).performClick()
        compose.waitForIdle()
        assertFalse(hidden())
    }

    @Test
    fun withReducedMotionItStaysWhereItIsAndFades() {
        show(reducedMotion = true)
        open("One")
        val rest = pill()!!
        val out = frames { tapTabs() }
        assertTrue(out.filterNotNull().all { it == rest })
        assertEquals(null, out.last())
        val home = frames { compose.onNodeWithTag(TAB_DONE_TAG).performClick() }
        assertTrue(home.filterNotNull().all { it == rest })
        assertEquals(rest, home.last())
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun inTheExpandedTierItTakesTheEdgeAwayFromTheUrlPill() {
        val plain = BarGestures(swipeUp = SwipeUp.TabSwitcher)
        show(TABLET, BrowserSettings(urlPillSide = UrlPillSide.Left, gestures = plain))
        open("One")
        val rest = pill()!!
        assertTrue("on the right: $rest", rest.left > rootWidth() / 2)
        val open = { compose.onNodeWithTag(BAR_TAG).performTouchInput { swipeAway() } }
        assertFliesOut(rest, frames { open() }, left = false)
        assertFliesIn(rest, frames { back.commit() }, left = false)
    }

    @Test
    fun rightToLeftItTakesTheRightEdge() {
        show(direction = LayoutDirection.Rtl)
        open("One")
        val rest = pill()!!
        assertFliesOut(rest, frames { tapTabs() }, left = false)
        assertFliesIn(rest, frames { back.commit() }, left = false)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun aFoldWhileTheSwitcherIsOpenBringsItInAtItsNewPlace() {
        show(TABLET, BrowserSettings(urlPillSide = UrlPillSide.Left))
        open("One")
        compose.onNodeWithTag(BAR_TAG).performTouchInput { swipeAway() }
        compose.waitForIdle()
        assertTrue(exists(TAB_SWITCHER_TAG))
        compose.runOnIdle { window = PHONE }
        compose.waitForIdle()
        val home = frames { back.commit() }
        val rest = pill()!!
        assertTrue("on the left: $rest", rest.center.x < rootWidth() / 2)
        assertFliesIn(rest, home)
    }

    private fun assertNoneInSight(frames: List<Rect?>) =
        frames.filterNotNull().forEach { assertTrue("in sight: $it", it.right <= 1f) }

    private fun androidx.compose.ui.test.TouchInjectionScope.swipeAway() {
        down(center)
        repeat(6) { moveBy(Offset(0f, -20.dp.toPx())) }
        up()
    }

    /** Nothing of it is drawn once it has gone, wherever it would be with no place of its own. */
    @Test
    fun goneItIsNowhereInTheSwitcher() {
        show()
        open("One", pages = 2)
        compose.onNodeWithTag(TAB_COUNT_TAG).performClick()
        compose.waitForIdle()
        val standIn = compose.onNodeWithTag(TAB_NAVIGATION_STAND_IN_TAG, useUnmergedTree = true).fetchSemanticsNode()
        assertFalse(standIn.layoutInfo.isPlaced)
    }

    private companion object {
        val PHONE = WindowGeometry(widthDp = 411f, heightDp = 914f)
        val TABLET = WindowGeometry(widthDp = 1280f, heightDp = 800f)

        /** Longer than the switcher and the bar's springs take. */
        const val FRAMES = 60

        /** The most of its way out it goes in a frame. */
        const val MAX_STEP = 0.2f

        /** The least of its way out it has gone in the last frame it is there. */
        const val CLEAR = 0.8f
    }
}
