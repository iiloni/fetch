package org.iloni.fetch.ui.browser

import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.browser.FloatingTab
import org.iloni.fetch.browser.ScreenSide
import org.iloni.fetch.browser.SplitPair
import org.iloni.fetch.core.data.settings.BarGestures
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.ExpandedBarStyle
import org.iloni.fetch.core.data.settings.FloatedPageChoice
import org.iloni.fetch.core.data.settings.MenuHold
import org.iloni.fetch.core.data.settings.SwipeUp
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.ADDRESS_TAG
import org.iloni.fetch.ui.bar.BAR_TAG
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.bar.MINI_PILL_TAG
import org.iloni.fetch.ui.bar.TAB_STRIP_TAG
import org.iloni.fetch.ui.browser.FLOATING_PAGE_TAG
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.iloni.fetch.ui.tabs.DropTarget
import org.iloni.fetch.ui.tabs.TAB_CARD_TAG
import org.iloni.fetch.ui.tabs.TAB_DROP_FLOAT_TAG
import org.iloni.fetch.ui.tabs.TAB_DROP_NAME_TAG
import org.iloni.fetch.ui.tabs.TAB_HERO_TAG
import org.iloni.fetch.ui.tabs.TAB_NEW_TAG
import org.iloni.fetch.ui.tabs.TAB_PICK_BAR_TAG
import org.iloni.fetch.ui.tabs.TAB_PICK_PAGE_TAG
import org.iloni.fetch.ui.tabs.TAB_SWITCHER_TAG
import org.iloni.fetch.ui.tabs.sideTargetTag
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

/** A swipe up on the bar that takes the page into the tab switcher (spec: Gestures), end to end on the screen. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class DragToTabsScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)
    private val settings = FakeSettingsRepository()
    private var window by mutableStateOf(PHONE)
    private val pages = mutableListOf<FakeEngineSession>()
    private val played = mutableListOf<HapticFeedbackType>()
    private val haptics =
        object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                played += hapticFeedbackType
            }
        }

    @After
    fun stopController() {
        scope.cancel()
    }

    private fun show(
        gestures: BarGestures = BarGestures(),
        geometry: WindowGeometry = PHONE,
        reducedMotion: Boolean = false,
        style: ExpandedBarStyle = ExpandedBarStyle.OneRow,
    ) {
        window = geometry
        settings.current.value = BrowserSettings(gestures = gestures, expandedBarStyle = style)
        val shortcuts = FakeShortcutRepository()
        val library = fakeLibrary()
        compose.setContent {
            CompositionLocalProvider(LocalHapticFeedback provides haptics) {
                FetchTheme(reducedMotion = reducedMotion) {
                    BrowserScreen(
                        controller = controller,
                        settings = settings,
                        window = window,
                        shortcuts = shortcuts,
                        library = library,
                    )
                }
            }
        }
    }

    /** Three tabs with pages, the middle one showing. */
    private fun threeTabs(): List<String> {
        val ids = mutableListOf<String>()
        compose.runOnIdle {
            for (name in listOf("one", "two", "three")) {
                if (ids.isNotEmpty()) controller.openTab()
                controller.openSession().loadUrl("https://$name.example/")
                engine.session.finishLoading(title = name)
                pages += engine.session
                ids += controller.tabs.value.activeTabId!!
            }
            controller.selectTab(ids[1])
        }
        compose.waitForIdle()
        played.clear()
        return ids
    }

    // Unmerged, as the small bar speaks for all that is on it.
    private fun node(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true)

    private fun exists(tag: String) =
        compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /** The page on its way into its card. */
    private fun hero(): Rect? {
        compose.waitForIdle()
        return compose
            .onAllNodesWithTag(TAB_HERO_TAG, useUnmergedTree = true)
            .fetchSemanticsNodes()
            .singleOrNull()
            ?.boundsInRoot
    }

    /** Down on the element tagged [tag] and up by [up] dp, slowly, the finger staying there. */
    private fun lift(
        up: Int,
        tag: String = BAR_TAG,
        across: Int = 0,
    ) {
        node(tag).performTouchInput {
            down(center)
            repeat(10) { moveBy(Offset(0f, -up.dp.toPx() / 10), delayMillis = 40) }
            if (across != 0) repeat(5) { moveBy(Offset(across.dp.toPx() / 5, 0f), delayMillis = 40) }
        }
        compose.waitForIdle()
    }

    private fun letGo(tag: String = BAR_TAG) {
        node(tag).performTouchInput {
            advanceEventTime(100)
            up()
        }
        compose.waitForIdle()
    }

    private val activeTab get() = controller.tabs.value.activeTabId

    @Test
    fun thePageFollowsTheFingerAndLettingGoOpensTheSwitcher() {
        show()
        val ids = threeTabs()
        lift(up = 60)
        val near = hero()!!
        assertTrue(played.isEmpty())
        node(BAR_TAG).performTouchInput { repeat(10) { moveBy(Offset(0f, -14.dp.toPx()), delayMillis = 40) } }
        val far = hero()!!
        assertTrue("it shrinks and rises: $near, $far", far.width < near.width && far.bottom < near.bottom)
        assertEquals("told once", listOf(HapticFeedbackType.GestureThresholdActivate), played)
        letGo()
        assertNull(hero())
        assertTrue(exists(TAB_SWITCHER_TAG))
        assertEquals(ids[1], activeTab)
    }

    @Test
    fun lettingGoSoonerOrBackDownReturnsToThePage() {
        show()
        threeTabs()
        lift(up = 70)
        assertNotNull(hero())
        letGo()
        assertFalse(exists(TAB_SWITCHER_TAG))

        lift(up = 200)
        node(BAR_TAG).performTouchInput { repeat(10) { moveBy(Offset(0f, 18.dp.toPx()), delayMillis = 40) } }
        letGo()
        assertFalse(exists(TAB_SWITCHER_TAG))
        // And the bar still has its taps.
        assertTrue(exists(ADDRESS_TAG))
    }

    @Test
    fun aFlickOpensTheSwitcher() {
        show()
        threeTabs()
        node(BAR_TAG).performTouchInput {
            down(center)
            repeat(4) { moveBy(Offset(0f, -14.dp.toPx()), delayMillis = 8) }
            up()
        }
        compose.waitForIdle()
        assertTrue(exists(TAB_SWITCHER_TAG))
    }

    @Test
    fun onItsWayUpThePageGoesSidewaysWithTheFingerWithoutChangingTabs() {
        show()
        val ids = threeTabs()
        lift(up = 140)
        val before = hero()!!
        node(BAR_TAG).performTouchInput { repeat(5) { moveBy(Offset(-20.dp.toPx(), 0f), delayMillis = 40) } }
        assertTrue(hero()!!.left < before.left - 50f)
        letGo()
        assertTrue(exists(TAB_SWITCHER_TAG))
        assertEquals(ids[1], activeTab)
    }

    @Test
    fun theOtherTabsStandStillAsThePageGoesSideways() {
        show()
        threeTabs()
        lift(up = 140)

        fun places() =
            compose
                .onAllNodesWithTag(TAB_CARD_TAG)
                .fetchSemanticsNodes()
                .filter { it.config.getOrNull(SemanticsProperties.Selected) != true }
                .map { it.positionInRoot }
        val before = places()
        val page = hero()!!
        node(BAR_TAG).performTouchInput { repeat(5) { moveBy(Offset(-20.dp.toPx(), 0f), delayMillis = 40) } }
        assertTrue(hero()!!.left < page.left - 50f)
        assertEquals(2, before.size)
        for ((was, now) in before zip places()) assertTrue("$was, $now", (now - was).getDistance() < 0.5f)
        letGo()
    }

    @Test
    fun aSwipeThatWentSidewaysFirstChangesTabsHoweverFarUpItGoes() {
        show()
        val ids = threeTabs()
        node(BAR_TAG).performTouchInput {
            down(center)
            repeat(5) { moveBy(Offset(-20.dp.toPx(), 0f), delayMillis = 20) }
            repeat(5) { moveBy(Offset(0f, -40.dp.toPx()), delayMillis = 20) }
        }
        assertNull(hero())
        letGo()
        assertFalse(exists(TAB_SWITCHER_TAG))
        assertEquals(ids[2], activeTab)
    }

    @Test
    fun theSmallBarTakesItToo() {
        show()
        threeTabs()
        for (y in listOf(100, 300, 900)) compose.runOnIdle { pages[1].scrollTo(y) }
        compose.waitForIdle()
        assertTrue(exists(MINI_PILL_TAG))
        lift(up = 160)
        assertNotNull(hero())
        letGo()
        assertTrue(exists(TAB_SWITCHER_TAG))
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun unfoldedTheUrlPillAndTheStripTakeIt() {
        show(geometry = TABLET)
        threeTabs()
        for (tag in listOf(BAR_TAG, TAB_STRIP_TAG)) {
            lift(up = 70, tag = tag)
            assertNotNull(tag, hero())
            letGo(tag)
            assertFalse(tag, exists(TAB_SWITCHER_TAG))
        }
        lift(up = 160, tag = TAB_STRIP_TAG)
        letGo(TAB_STRIP_TAG)
        assertTrue(exists(TAB_SWITCHER_TAG))
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun soDoesTheCardOfTwoRows() {
        show(geometry = TABLET, style = ExpandedBarStyle.TwoRows)
        threeTabs()
        for (tag in listOf(TAB_STRIP_TAG, ADDRESS_TAG)) {
            lift(up = 70, tag = tag)
            assertNotNull(tag, hero())
            letGo(tag)
            assertFalse(tag, exists(TAB_SWITCHER_TAG))
        }
    }

    // Held

    @Test
    fun heldThereItDoesNothingMore() {
        show(BarGestures(swipeUp = SwipeUp.DragToTabs, swipeUpHold = SwipeUp.NewTab))
        threeTabs()
        lift(up = 140)
        compose.mainClock.advanceTimeBy(2_000)
        node(BAR_TAG).performTouchInput {
            advanceEventTime(2_000)
            move()
        }
        compose.waitForIdle()
        assertEquals(3, controller.tabs.value.normalTabs.size)
        assertNotNull("still in hand", hero())
        assertEquals(1, played.size)
    }

    @Test
    fun theChoiceForTheUnfoldedBarIsNotThePhones() {
        show(
            BarGestures(
                swipeUp = SwipeUp.TabSwitcher,
                swipeUpHold = SwipeUp.NewTab,
                unfoldedSwipeUp = SwipeUp.DragToTabs,
            ),
        )
        threeTabs()
        node(BAR_TAG).performTouchInput {
            down(center)
            repeat(5) { moveBy(Offset(0f, -20.dp.toPx())) }
        }
        assertNull(hero())
        compose.mainClock.advanceTimeBy(1_000)
        compose.runOnIdle { assertEquals("held, it has its own", 4, controller.tabs.value.normalTabs.size) }
    }

    @Test
    fun theNewTabPageFollowsAsAnyOther() {
        show()
        threeTabs()
        for (isPrivate in listOf(false, true)) {
            compose.runOnIdle { controller.openTab(isPrivate = isPrivate) }
            compose.waitForIdle()
            val tab = activeTab
            lift(up = 60)
            val near = hero()!!
            node(BAR_TAG).performTouchInput { moveBy(Offset(0f, -100.dp.toPx())) }
            assertTrue(hero()!!.width < near.width)
            node(BAR_TAG).performTouchInput { moveBy(Offset(0f, 150.dp.toPx())) }
            letGo()
            assertFalse("back on the page", exists(TAB_SWITCHER_TAG))
            lift(up = 160)
            letGo()
            assertTrue(exists(TAB_SWITCHER_TAG))
            assertEquals(tab, activeTab)
            compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
            compose.waitForIdle()
        }
    }

    // Where the page cannot follow

    private fun assertOnlyLettingGoOpens() {
        lift(up = 140)
        assertFalse(exists(TAB_SWITCHER_TAG))
        letGo()
        assertTrue(exists(TAB_SWITCHER_TAG))
    }

    @Test
    fun withReducedMotionLettingGoOpensTheSwitcher() {
        show(reducedMotion = true)
        threeTabs()
        assertOnlyLettingGoOpens()
    }

    @Test
    fun withTextSelectedInThePageLettingGoOpensTheSwitcher() {
        show()
        threeTabs()
        compose.runOnIdle { pages[1].select("some words") }
        compose.waitForIdle()
        assertOnlyLettingGoOpens()
    }

    /** Android's own gesture starts there, and would take the page away again. */
    @Test
    fun fromAndroidsGestureAreaLettingGoOpensTheSwitcher() {
        show()
        threeTabs()
        compose.runOnUiThread {
            val gestures = WindowInsetsCompat.Type.mandatorySystemGestures()
            // Tall enough to have all of the bar in it.
            val insets = WindowInsetsCompat.Builder().setInsets(gestures, Insets.of(0, 0, 0, 1_000)).build()
            val host = compose.activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
            ViewCompat.dispatchApplyWindowInsets(host, insets)
        }
        compose.waitForIdle()
        assertOnlyLettingGoOpens()
    }

    @Test
    fun whereASwipeUpOnlyShowsTheTabsNothingFollows() {
        show(BarGestures(swipeUp = SwipeUp.TabSwitcher))
        threeTabs()
        assertOnlyLettingGoOpens()
    }

    // Into split view

    @Test
    fun heldInTheUpperHalfThePageGoesThereForAnotherTabToBeChosen() {
        show()
        val ids = threeTabs()
        lift(up = 300)
        assertFalse(exists(TAB_DROP_NAME_TAG))
        assertEquals(1, played.size)
        node(BAR_TAG).performTouchInput { repeat(10) { moveBy(Offset(0f, -20.dp.toPx()), delayMillis = 60) } }
        assertTrue(exists(TAB_DROP_NAME_TAG))
        assertEquals("told as the half has it", 2, played.size)
        val held = hero()!!
        assertEquals("small enough to see where it goes", with(compose.density) { 132.dp.toPx() }, held.width, 2f)
        letGo()
        assertNull(hero())
        assertTrue(exists(TAB_PICK_BAR_TAG))
        assertNull("nothing is among the tabs yet", controller.tabs.value.split)
        assertEquals(ids[1], activeTab)
        compose.onNodeWithText("three").performClick()
        compose.waitForIdle()
        assertEquals(SplitPair(ids[1], ids[2]), controller.tabs.value.split)
        assertEquals("the one chosen has the focus", ids[2], activeTab)
        assertFalse(exists(TAB_SWITCHER_TAG))
    }

    @Test
    fun newTabComesInWhereItAlwaysStandsAsThePageLands() {
        show()
        threeTabs()
        lift(up = 500)
        compose.waitForIdle()

        fun newTab() = node(TAB_NEW_TAG).fetchSemanticsNode().boundsInRoot
        var last = newTab()
        val center = last.center
        compose.mainClock.autoAdvance = false
        node(BAR_TAG).performTouchInput {
            advanceEventTime(100)
            up()
        }
        repeat(40) {
            compose.mainClock.advanceTimeByFrame()
            val now = newTab()
            assertEquals("frame $it", 0f, (now.center - center).getDistance(), 0.5f)
            assertTrue("frame $it: it only grows", now.width >= last.width - 0.5f)
            last = now
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertTrue(exists(TAB_PICK_BAR_TAG))
        assertEquals(
            "all of it",
            with(compose.density) { 56.dp.toPx() },
            newTab().width,
            6.dp.value * compose.density.density,
        )
    }

    @Test
    fun takenBackDownItIsTheSwitcherAgain() {
        show()
        threeTabs()
        lift(up = 500)
        assertTrue(exists(TAB_DROP_NAME_TAG))
        node(BAR_TAG).performTouchInput { repeat(10) { moveBy(Offset(0f, 20.dp.toPx()), delayMillis = 60) } }
        assertFalse(exists(TAB_DROP_NAME_TAG))
        letGo()
        assertTrue(exists(TAB_SWITCHER_TAG))
        assertFalse(exists(TAB_PICK_BAR_TAG))
    }

    @Test
    fun aFlickPastTheMiddleIsTheSwitcher() {
        show()
        threeTabs()
        node(BAR_TAG).performTouchInput {
            down(center)
            repeat(12) { moveBy(Offset(0f, -50.dp.toPx()), delayMillis = 10) }
            up()
        }
        compose.waitForIdle()
        assertTrue(exists(TAB_SWITCHER_TAG))
        assertFalse(exists(TAB_PICK_BAR_TAG))
    }

    @Test
    fun theOnlyTabGetsANewOneBesideIt() {
        show()
        compose.runOnIdle {
            controller.openSession().loadUrl("https://one.example/")
            engine.session.finishLoading(title = "one")
        }
        compose.waitForIdle()
        val only = activeTab
        lift(up = 500)
        letGo()
        val state = controller.tabs.value
        assertEquals(2, state.normalTabs.size)
        assertEquals(only, state.split?.firstId)
        assertEquals(state.activeTabId, state.split?.secondId)
        assertFalse(exists(TAB_SWITCHER_TAG))
    }

    @Test
    fun backOverTheUpperHalfLetsGoOfThePage() {
        show()
        threeTabs()
        lift(up = 500)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        letGo()
        assertFalse(exists(TAB_SWITCHER_TAG))
        assertNull(controller.tabs.value.split)
    }

    @Test
    fun aSplitViewHasNoHalf() {
        show()
        val ids = threeTabs()
        compose.runOnIdle { controller.openPair(ids[0], ids[1]) }
        compose.waitForIdle()
        lift(up = 500)
        assertFalse(exists(TAB_DROP_NAME_TAG))
        letGo()
        assertTrue(exists(TAB_SWITCHER_TAG))
        assertFalse(exists(TAB_PICK_BAR_TAG))
    }

    // To float

    @Test
    fun heldAtTheTopThePageGoesIntoItsWindowForATabToBeChosen() {
        show()
        val ids = threeTabs()
        lift(up = 500)
        assertTrue(exists(TAB_DROP_FLOAT_TAG))
        val small = node(TAB_DROP_FLOAT_TAG).fetchSemanticsNode().boundsInRoot
        assertEquals(2, played.size)
        node(BAR_TAG).performTouchInput { repeat(10) { moveBy(Offset(0f, -10.dp.toPx()), delayMillis = 60) } }
        compose.onNodeWithTag(TAB_DROP_NAME_TAG, useUnmergedTree = true).fetchSemanticsNode()
        val armed = node(TAB_DROP_FLOAT_TAG).fetchSemanticsNode().boundsInRoot
        assertTrue("in the shape it will have: $small $armed", armed.width > small.width && armed.height > small.height)
        assertEquals("told again", 3, played.size)
        letGo()
        assertNull(hero())
        assertTrue(exists(TAB_PICK_BAR_TAG))
        assertNull("nothing is among the tabs yet", controller.tabs.value.floating)
        assertEquals(armed.bottom, node(TAB_PICK_PAGE_TAG).fetchSemanticsNode().boundsInRoot.bottom, 1f)
        compose.onNodeWithText("three").performClick()
        compose.waitForIdle()
        assertEquals(FloatingTab(ids[1], ScreenSide.Left, hasFocus = false), controller.tabs.value.floating)
        assertEquals("the one chosen has the focus", ids[2], activeTab)
        assertFalse(exists(TAB_SWITCHER_TAG))
    }

    @Test
    fun withShowTheLastTabItFloatsOverThatAsItLands() {
        show()
        settings.current.value = BrowserSettings(floatedPage = FloatedPageChoice.LastTab)
        val ids = threeTabs()
        lift(up = 600)
        letGo()
        assertFalse(exists(TAB_SWITCHER_TAG))
        assertEquals(FloatingTab(ids[1], ScreenSide.Left, hasFocus = true), controller.tabs.value.floating)
        assertEquals(ids[2], controller.tabs.value.stageTabId)
        assertEquals("the window keeps the focus", ids[1], activeTab)
    }

    @Test
    fun theOnlyTabFloatsOverANewOneAsItLands() {
        show()
        compose.runOnIdle {
            controller.openSession().loadUrl("https://one.example/")
            engine.session.finishLoading(title = "one")
        }
        compose.waitForIdle()
        val only = activeTab
        lift(up = 600)
        letGo()
        val state = controller.tabs.value
        assertEquals(2, state.normalTabs.size)
        assertEquals(only, state.floating?.tabId)
        assertTrue(state.stageTab!!.isBlank)
        assertFalse(exists(TAB_SWITCHER_TAG))
    }

    @Test
    fun aNewTabPageHasTheHalfAlone() {
        show()
        threeTabs()
        compose.runOnIdle { controller.openNewTabPage() }
        compose.waitForIdle()
        lift(up = 600)
        assertFalse(exists(TAB_DROP_FLOAT_TAG))
        letGo()
        assertNull(controller.tabs.value.floating)
    }

    // At the sides of a large screen, or of a phone on its side

    /** What the page is dragged up from. */
    private val handle get() = if (window == TABLET) TAB_STRIP_TAG else BAR_TAG

    /** Up from the bar to [x] and [y], as shares of the screen, the finger staying there. */
    private fun carryTo(
        x: Float,
        y: Float,
    ) {
        node(handle).performTouchInput {
            down(center)
            repeat(10) { moveBy(Offset(0f, -12.dp.toPx()), delayMillis = 40) }
        }
        moveOnTo(x, y)
    }

    private fun moveOnTo(
        x: Float,
        y: Float,
    ) {
        compose.waitForIdle()
        val bar = node(handle).fetchSemanticsNode().boundsInRoot
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        node(handle).performTouchInput {
            val from = currentPosition()!!
            val way = Offset(root.width * x, root.height * y) - bar.topLeft - from
            repeat(12) { moveBy(way / 12f, delayMillis = 100) }
        }
        compose.waitForIdle()
    }

    private fun bounds(tag: String) = node(tag).fetchSemanticsNode().boundsInRoot

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun aLargeScreenHasPanesAndWindowsAtItsSides() {
        show(geometry = TABLET)
        val ids = threeTabs()
        carryTo(0.5f, 0.75f)
        assertFalse("not of an ordinary swipe", exists(sideTargetTag(DropTarget.SplitLeft)))
        moveOnTo(0.5f, 0.45f)
        for (target in DropTarget.entries.filter { it.side != null }) {
            assertTrue(
                "$target",
                exists(sideTargetTag(target)),
            )
        }
        played.clear()
        moveOnTo(0.2f, 0.2f)
        assertEquals("told once", 1, played.size)
        assertTrue(bounds(sideTargetTag(DropTarget.SplitLeft)).right <= 640f)
        moveOnTo(0.02f, 0.45f)
        assertEquals("the window is another", 2, played.size)
        assertTrue(bounds(sideTargetTag(DropTarget.FloatLeft)).width in 350f..430f)
        moveOnTo(0.5f, 0.45f)
        assertEquals("over the pane, and off it", 4, played.size)
        letGo(handle)
        assertTrue("in the middle it is all tabs", exists(TAB_SWITCHER_TAG))
        assertEquals(ids[1], activeTab)
        assertNull(controller.tabs.value.split)
        assertNull(controller.tabs.value.floating)
    }

    /** The page let go of at [side] stands there, and the other tabs' cards are beside it. */
    private fun assertCardsBeside(side: ScreenSide) {
        assertNull(hero())
        assertTrue(exists(TAB_PICK_BAR_TAG))
        assertNull("nothing is among the tabs yet", controller.tabs.value.split)
        assertNull(controller.tabs.value.floating)
        val page = bounds(TAB_PICK_PAGE_TAG)
        val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot
        assertTrue("$page", if (side == ScreenSide.Left) page.left < 60f else page.right > screen.right - 60f)
        val beside = compose.onAllNodesWithTag(TAB_CARD_TAG).fetchSemanticsNodes().map { it.boundsInRoot }
        assertEquals("without the page's own", 2, beside.size)
        for (card in beside + bounds(TAB_NEW_TAG)) {
            val isClear = if (side == ScreenSide.Left) card.left >= page.right - 1f else card.right <= page.left + 1f
            assertTrue("$card is beside $page", isClear && card.left >= 0f && card.right <= screen.right)
        }
    }

    private fun choose(title: String) {
        // The strip has the title too.
        compose.onNode(hasText(title) and hasTestTag(TAB_CARD_TAG)).performClick()
        compose.waitForIdle()
        assertFalse(exists(TAB_SWITCHER_TAG))
        assertTrue("nothing loads again", pages.all { it.reloads == 0 && it.loadedUrls.size == 1 })
    }

    private fun assertPaneAt(
        side: ScreenSide,
        geometry: WindowGeometry,
    ) {
        show(geometry = geometry)
        val ids = threeTabs()
        carryTo(if (side == ScreenSide.Left) 0.15f else 0.85f, 0.2f)
        letGo(handle)
        assertCardsBeside(side)
        choose("one")
        val pair = if (side == ScreenSide.Left) SplitPair(ids[1], ids[0]) else SplitPair(ids[0], ids[1])
        assertEquals("the page has the side it was let go at", pair, controller.tabs.value.split)
        assertEquals("the one chosen has the focus", ids[0], activeTab)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun letGoAtTheLeftItHasTheLeftPane() = assertPaneAt(ScreenSide.Left, TABLET)

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun letGoAtTheRightItHasTheRightPane() = assertPaneAt(ScreenSide.Right, TABLET)

    @Test
    @Config(qualifiers = "w914dp-h411dp")
    fun soItDoesAtTheLeftOfAPhoneOnItsSide() = assertPaneAt(ScreenSide.Left, SIDEWAYS)

    @Test
    @Config(qualifiers = "w914dp-h411dp")
    fun andAtItsRight() = assertPaneAt(ScreenSide.Right, SIDEWAYS)

    private fun assertWindowAt(
        side: ScreenSide,
        geometry: WindowGeometry,
    ) {
        show(geometry = geometry)
        val ids = threeTabs()
        carryTo(if (side == ScreenSide.Left) 0.02f else 0.98f, 0.45f)
        letGo(handle)
        assertCardsBeside(side)
        val page = bounds(TAB_PICK_PAGE_TAG)
        choose("one")
        assertEquals(FloatingTab(ids[1], side, hasFocus = false), controller.tabs.value.floating)
        assertEquals("over the one chosen", ids[0], activeTab)
        val stands = bounds(FLOATING_PAGE_TAG)
        assertEquals("it stays where it was", page.left, stands.left, 1f)
        assertEquals(page.right, stands.right, 1f)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun letGoAtTheLeftEdgeItFloatsThere() = assertWindowAt(ScreenSide.Left, TABLET)

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun letGoAtTheRightEdgeItFloatsThere() = assertWindowAt(ScreenSide.Right, TABLET)

    @Test
    @Config(qualifiers = "w914dp-h411dp")
    fun soItDoesAtTheLeftEdgeOfAPhoneOnItsSide() = assertWindowAt(ScreenSide.Left, SIDEWAYS)

    @Test
    @Config(qualifiers = "w914dp-h411dp")
    fun andAtItsRightEdge() = assertWindowAt(ScreenSide.Right, SIDEWAYS)

    @Test
    @Config(qualifiers = "w914dp-h411dp")
    fun aPhoneOnItsSideHasTheSwitcherInTheMiddle() {
        show(geometry = SIDEWAYS)
        threeTabs()
        carryTo(0.5f, 0.45f)
        for (target in DropTarget.entries) {
            assertEquals("$target", target.side != null, exists(sideTargetTag(target)))
        }
        letGo(handle)
        assertTrue(exists(TAB_SWITCHER_TAG))
        assertFalse(exists(TAB_PICK_BAR_TAG))
    }

    /** The bar is over both halves there. */
    @Test
    @Config(qualifiers = "w914dp-h411dp")
    fun straightUpFromEitherEndOfItsBarIsTheSwitcher() {
        show(geometry = SIDEWAYS)
        threeTabs()
        for (end in listOf(0.1f, 0.9f)) {
            played.clear()
            node(BAR_TAG).performTouchInput {
                down(Offset(width * end, centerY))
                // A thumb strays a little toward the edge.
                val stray = if (end < 0.5f) -3.dp.toPx() else 3.dp.toPx()
                repeat(10) { moveBy(Offset(stray, -25.dp.toPx()), delayMillis = 60) }
            }
            compose.waitForIdle()
            assertNotNull(hero())
            assertEquals(
                "told of the switcher alone, from $end",
                listOf(HapticFeedbackType.GestureThresholdActivate),
                played,
            )
            letGo()
            assertTrue(exists(TAB_SWITCHER_TAG))
            assertFalse(exists(TAB_PICK_BAR_TAG))
            compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
            compose.waitForIdle()
        }
    }

    @Test
    @Config(qualifiers = "w914dp-h411dp")
    fun withShowTheLastTabItFloatsAtTheSideAsItLands() {
        show(geometry = SIDEWAYS)
        settings.current.value = BrowserSettings(floatedPage = FloatedPageChoice.LastTab)
        val ids = threeTabs()
        carryTo(0.98f, 0.45f)
        letGo(handle)
        assertFalse(exists(TAB_SWITCHER_TAG))
        assertEquals(FloatingTab(ids[1], ScreenSide.Right, hasFocus = true), controller.tabs.value.floating)
        assertEquals(ids[2], controller.tabs.value.stageTabId)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun aLargeScreenAsksWhateverThePhoneDoes() {
        show(geometry = TABLET)
        settings.current.value = BrowserSettings(floatedPage = FloatedPageChoice.LastTab)
        threeTabs()
        carryTo(0.98f, 0.45f)
        letGo(handle)
        assertCardsBeside(ScreenSide.Right)
    }

    @Test
    @Config(qualifiers = "w914dp-h411dp")
    fun backFromTheRightThePageHasTheScreenAgain() {
        show(geometry = SIDEWAYS)
        val ids = threeTabs()
        carryTo(0.85f, 0.2f)
        letGo(handle)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertFalse(exists(TAB_SWITCHER_TAG))
        assertNull(controller.tabs.value.split)
        assertEquals(ids[1], activeTab)
    }

    @Test
    @Config(qualifiers = "w914dp-h411dp")
    fun aNewTabCanBeChosenLeftOfIt() {
        show(geometry = SIDEWAYS)
        val ids = threeTabs()
        carryTo(0.85f, 0.2f)
        letGo(handle)
        node(TAB_NEW_TAG).performClick()
        compose.waitForIdle()
        val state = controller.tabs.value
        assertEquals(SplitPair(state.activeTabId!!, ids[1]), state.split)
        assertTrue(state.activeTab!!.isBlank)
    }

    /** One above the other, the page that was at the right is the upper one, as every page that waits for another there. */
    @Test
    @Config(qualifiers = "w914dp-h411dp")
    fun turnedUprightMeanwhileThePageGoesAbove() {
        show(geometry = SIDEWAYS)
        val ids = threeTabs()
        carryTo(0.85f, 0.2f)
        letGo(handle)
        window = PHONE
        compose.waitForIdle()
        assertTrue(exists(TAB_PICK_BAR_TAG))
        assertEquals(0f, bounds(TAB_PICK_PAGE_TAG).top, 60f)
        choose("one")
        assertEquals(SplitPair(ids[1], ids[0]), controller.tabs.value.split)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun theOnlyTabOfALargeScreenGetsANewOneBesideIt() {
        show(geometry = TABLET)
        compose.runOnIdle {
            controller.openSession().loadUrl("https://one.example/")
            engine.session.finishLoading(title = "one")
        }
        compose.waitForIdle()
        val only = activeTab
        carryTo(0.85f, 0.2f)
        letGo(handle)
        val state = controller.tabs.value
        assertEquals(2, state.normalTabs.size)
        assertEquals(only, state.split?.secondId)
        assertFalse(exists(TAB_SWITCHER_TAG))
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun aNewTabPageOfALargeScreenHasThePanesAlone() {
        show(geometry = TABLET)
        threeTabs()
        compose.runOnIdle { controller.openNewTabPage() }
        compose.waitForIdle()
        carryTo(0.02f, 0.45f)
        assertTrue(exists(sideTargetTag(DropTarget.SplitLeft)))
        assertFalse(exists(sideTargetTag(DropTarget.FloatLeft)))
        letGo(handle)
        assertNull(controller.tabs.value.floating)
        choose("three")
        assertNotNull(controller.tabs.value.split)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun aSplitViewOfALargeScreenHasNoTargets() {
        show(geometry = TABLET)
        val ids = threeTabs()
        compose.runOnIdle { controller.openPair(ids[0], ids[1]) }
        compose.waitForIdle()
        carryTo(0.02f, 0.45f)
        for (target in DropTarget.entries) assertFalse(exists(sideTargetTag(target)))
        letGo(handle)
        assertTrue(exists(TAB_SWITCHER_TAG))
    }

    // Cut short

    private fun assertCutShort(
        why: String,
        cut: () -> Unit,
    ) {
        lift(up = 160)
        assertNotNull(why, hero())
        cut()
        compose.waitForIdle()
        assertFalse(why, exists(TAB_SWITCHER_TAG))
        assertNull(why, hero())
    }

    @Test
    fun anotherFingerLetsGoOfThePageForGood() {
        show()
        val ids = threeTabs()
        assertCutShort("another finger") {
            node(TAB_SWITCHER_TAG).performTouchInput { down(1, topCenter) }
        }
        node(BAR_TAG).performTouchInput {
            repeat(5) { moveBy(Offset(0f, -20.dp.toPx())) }
            up(1)
            up()
        }
        compose.waitForIdle()
        assertFalse(exists(TAB_SWITCHER_TAG))
        assertEquals(ids[1], activeTab)
    }

    /** The bar still has the touch for itself until the switcher is over it. */
    @Test
    fun anotherFingerOnTheBarLetsGoBeforeTheSwitcherIsThere() {
        show()
        threeTabs()
        compose.mainClock.autoAdvance = false
        node(BAR_TAG).performTouchInput {
            down(0, center)
            repeat(3) { moveBy(0, Offset(0f, -20.dp.toPx()), delayMillis = 1) }
            down(1, centerRight - Offset(40.dp.toPx(), 0f))
            repeat(3) { moveBy(0, Offset(0f, -40.dp.toPx()), delayMillis = 1) }
            up(1)
            up(0)
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertFalse(exists(TAB_SWITCHER_TAG))
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun norDoesItHoldTheButtonItCameDownOn() {
        show(
            BarGestures(swipeUp = SwipeUp.DragToTabs, holdMenu = MenuHold.NewTab),
            geometry = TABLET,
            style = ExpandedBarStyle.TwoRows,
        )
        threeTabs()
        val strip = node(TAB_STRIP_TAG).fetchSemanticsNode().boundsInRoot
        val menu = node(MENU_BUTTON_TAG).fetchSemanticsNode().boundsInRoot
        compose.mainClock.autoAdvance = false
        node(TAB_STRIP_TAG).performTouchInput {
            down(0, center)
            repeat(3) { moveBy(0, Offset(0f, -10.dp.toPx()), delayMillis = 1) }
            down(1, menu.center - strip.topLeft)
        }
        compose.mainClock.advanceTimeBy(2_000)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals("holding it opens a tab", 3, controller.tabs.value.normalTabs.size)
        assertFalse(exists(TAB_SWITCHER_TAG))
    }

    @Test
    fun backLetsGoOfThePageRatherThanLeavingIt() {
        show()
        threeTabs()
        compose.runOnIdle {
            pages[1].loadUrl("https://two.example/more")
            pages[1].finishLoading(title = "more")
        }
        assertCutShort("Back") {
            compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        }
        letGo()
        assertFalse(exists(TAB_SWITCHER_TAG))
        compose.runOnIdle { assertEquals("https://two.example/more", pages[1].state.value.url) }
    }

    @Test
    fun aFoldAnotherPageOrLeavingTheAppEndsIt() {
        show()
        val ids = threeTabs()
        assertCutShort("another tab") { compose.runOnUiThread { controller.selectTab(ids[0]) } }
        letGo()
        assertFalse(exists(TAB_SWITCHER_TAG))
        assertCutShort("a fold") { window = TABLET }
        assertFalse(exists(TAB_SWITCHER_TAG))
    }

    @Test
    fun leavingTheAppEndsIt() {
        show()
        threeTabs()
        lift(up = 160)
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        assertFalse(exists(TAB_SWITCHER_TAG))
        letGo()
        assertFalse(exists(TAB_SWITCHER_TAG))
    }

    // Beside the rest

    @Test
    fun assistiveTechnologyIsOfferedTheSwitcherAsBefore() {
        fun offered() =
            node(ADDRESS_TAG)
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsActions.CustomActions)
                .orEmpty()
                .map { it.label }
        show(BarGestures(swipeUp = SwipeUp.TabSwitcher))
        threeTabs()
        val before = offered()
        compose.runOnIdle {
            settings.current.value =
                BrowserSettings(gestures = BarGestures(swipeUp = SwipeUp.DragToTabs))
        }
        assertEquals(before, offered())
        window = TABLET
        compose.waitForIdle()
        assertTrue("Show all tabs" in offered())
    }

    private companion object {
        val PHONE = WindowGeometry(widthDp = 411f, heightDp = 914f)
        val SIDEWAYS = WindowGeometry(widthDp = 914f, heightDp = 411f)
        val TABLET = WindowGeometry(widthDp = 1280f, heightDp = 800f)
    }
}
