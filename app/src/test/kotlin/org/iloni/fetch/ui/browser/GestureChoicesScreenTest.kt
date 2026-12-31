package org.iloni.fetch.ui.browser

import android.content.ClipboardManager
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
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
import org.iloni.fetch.core.data.settings.BarShortcut
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.CollapseStrategy
import org.iloni.fetch.core.data.settings.CompactBarStyle
import org.iloni.fetch.core.data.settings.ExpandedBarStyle
import org.iloni.fetch.core.data.settings.MenuHold
import org.iloni.fetch.core.data.settings.MiniPillHold
import org.iloni.fetch.core.data.settings.SideSwipe
import org.iloni.fetch.core.data.settings.SwipeDown
import org.iloni.fetch.core.data.settings.SwipeUp
import org.iloni.fetch.core.data.settings.TabCountHold
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.ENGINE_SURFACE_TAG
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.media.MediaPlaybackTracker
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.ADDRESS_FIELD_TAG
import org.iloni.fetch.ui.bar.ADDRESS_TAG
import org.iloni.fetch.ui.bar.BAR_TAG
import org.iloni.fetch.ui.bar.LOWER_ROW_TAG
import org.iloni.fetch.ui.bar.MEDIA_BUTTON_TAG
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.bar.MINI_PILL_TAG
import org.iloni.fetch.ui.bar.SELECTION_COPY_TAG
import org.iloni.fetch.ui.bar.TAB_COUNT_TAG
import org.iloni.fetch.ui.bar.TAB_STRIP_TAG
import org.iloni.fetch.ui.bar.barButtonTag
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.iloni.fetch.ui.tabs.TAB_HERO_TAG
import org.iloni.fetch.ui.tabs.TAB_SWITCHER_TAG
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What the user chose for the bar's gestures (spec: The bar, Gestures), end to end on the screen. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class GestureChoicesScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)
    private val settings = FakeSettingsRepository()
    private val tracker = MediaPlaybackTracker(scope, controller.session)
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
        window: WindowGeometry = PHONE,
        direction: LayoutDirection = LayoutDirection.Ltr,
        reducedMotion: Boolean = false,
        change: (BrowserSettings) -> BrowserSettings = { it },
    ) {
        settings.current.value = change(BrowserSettings(gestures = gestures))
        compose.setContent {
            // Outside the theme, whose own haptics go through it as well.
            CompositionLocalProvider(LocalHapticFeedback provides haptics) {
                FetchTheme(reducedMotion = reducedMotion) {
                    CompositionLocalProvider(LocalLayoutDirection provides direction) {
                        BrowserScreen(
                            controller = controller,
                            settings = settings,
                            window = window,
                            shortcuts = FakeShortcutRepository(),
                            library = fakeLibrary(),
                            media = tracker.also { it.start() },
                        )
                    }
                }
            }
        }
    }

    /** A tab at the middle of three pages, so it can go back and forward, after one with a page of its own. */
    private fun pageWithHistory(isPrivate: Boolean = false): FakeEngineSession {
        lateinit var session: FakeEngineSession
        compose.runOnIdle {
            controller.openSession().loadUrl(url(0))
            engine.session.finishLoading(title = "0")
            controller.openTab(url(1), isPrivate = isPrivate)
            session = engine.session
            session.finishLoading(title = "1")
            for (page in 2..3) {
                session.loadUrl(url(page))
                session.finishLoading(title = "$page")
            }
            session.goBack()
            session.finishLoading(title = "2")
        }
        compose.waitForIdle()
        return session
    }

    private fun url(page: Int) = "https://example.com/$page"

    private val tabs get() = controller.tabs.value

    private fun node(tag: String) = compose.onNodeWithTag(tag)

    private fun swipeUp(tag: String = BAR_TAG) =
        node(tag).performTouchInput {
            swipeUp(
                startY = bottom,
                endY =
                    top - 200f,
            )
        }

    /** What TalkBack offers on the address, beside a tap. */
    private fun offered(): List<String> =
        node(ADDRESS_TAG)
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsActions.CustomActions)
            .orEmpty()
            .map { it.label }

    private fun holdLabel(tag: String): String? =
        node(tag)
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsActions.OnLongClick)
            ?.label

    private fun assertNothingHappened(session: FakeEngineSession) {
        node(TAB_SWITCHER_TAG).assertDoesNotExist()
        node(ADDRESS_FIELD_TAG).assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(url(2), session.state.value.url)
            assertEquals(2, tabs.normalTabs.size)
        }
    }

    // Sideways

    @Test
    fun byDefaultTheGesturesAreAsTheyWere() {
        show()
        pageWithHistory()
        assertEquals(listOf("Previous tab"), offered())
        assertEquals("New tab", holdLabel(TAB_COUNT_TAG))
        assertNull(holdLabel(ADDRESS_TAG))
        // Nothing waits for a second tap.
        compose.mainClock.autoAdvance = false
        node(ADDRESS_TAG).performTouchInput { click(center) }
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.autoAdvance = true
        node(ADDRESS_FIELD_TAG).assertExists()
    }

    @Test
    fun aSwipeCanGoBackAndForward() {
        show(BarGestures(sideSwipe = SideSwipe.History))
        val session = pageWithHistory()
        val tab = tabs.activeTabId
        assertEquals(listOf("Forward", "Back"), offered())

        node(BAR_TAG).performTouchInput { swipeLeft() }
        compose.runOnIdle { assertEquals(url(3), session.state.value.url) }
        assertEquals(listOf("Back"), offered())
        node(BAR_TAG).performTouchInput { swipeRight() }
        node(BAR_TAG).performTouchInput { swipeRight() }
        compose.runOnIdle {
            assertEquals(url(1), session.state.value.url)
            assertEquals(tab, tabs.activeTabId)
        }
    }

    @Test
    fun rightToLeftTheHistoryIsMirrored() {
        show(BarGestures(sideSwipe = SideSwipe.History), direction = LayoutDirection.Rtl)
        val session = pageWithHistory()
        node(BAR_TAG).performTouchInput { swipeLeft() }
        compose.runOnIdle { assertEquals(url(1), session.state.value.url) }
        node(BAR_TAG).performTouchInput { swipeRight() }
        compose.runOnIdle { assertEquals(url(2), session.state.value.url) }
    }

    @Test
    fun anArrowComesInFromTheSideThePageLeavesOnlyWhereThereIsSomewhereToGo() {
        show(BarGestures(sideSwipe = SideSwipe.History))
        val session = pageWithHistory()
        val middle = 411.dp / 2
        node(BAR_TAG).performTouchInput {
            down(center)
            repeat(4) { moveBy(Offset(20.dp.toPx(), 0f)) }
        }
        assertTrue(node(HISTORY_CUE_TAG).getBoundsInRoot().right < middle)
        // Over to the other side without letting go.
        node(BAR_TAG).performTouchInput { repeat(8) { moveBy(Offset(-20.dp.toPx(), 0f)) } }
        assertTrue(node(HISTORY_CUE_TAG).getBoundsInRoot().left > middle)
        node(BAR_TAG).performTouchInput { cancel() }
        node(HISTORY_CUE_TAG).assertDoesNotExist()
        compose.runOnIdle { assertEquals(url(2), session.state.value.url) }

        compose.runOnIdle {
            session.goForward()
            session.finishLoading(title = "3")
        }
        node(BAR_TAG).performTouchInput {
            down(center)
            repeat(6) { moveBy(Offset(-20.dp.toPx(), 0f)) }
        }
        node(HISTORY_CUE_TAG).assertDoesNotExist()
        node(BAR_TAG).performTouchInput { up() }
        compose.runOnIdle { assertEquals(url(3), session.state.value.url) }
    }

    @Test
    fun withReducedMotionTheArrowStaysInPlace() {
        show(BarGestures(sideSwipe = SideSwipe.History), reducedMotion = true)
        val session = pageWithHistory()
        val cue = {
            node(HISTORY_CUE_TAG)
                .getBoundsInRoot()
                .left.value
        }
        node(BAR_TAG).performTouchInput {
            down(center)
            repeat(2) { moveBy(Offset(20.dp.toPx(), 0f)) }
        }
        val before = cue()
        node(BAR_TAG).performTouchInput { repeat(3) { moveBy(Offset(20.dp.toPx(), 0f)) } }
        assertEquals(before, cue(), 0.5f)
        node(BAR_TAG).performTouchInput { up() }
        compose.runOnIdle { assertEquals(url(1), session.state.value.url) }
    }

    @Test
    fun offASidewaysSwipeDoesNothingNotEvenEdit() {
        show(BarGestures(sideSwipe = SideSwipe.Off))
        val session = pageWithHistory()
        assertEquals(emptyList<String>(), offered())
        val tab = tabs.activeTabId
        node(BAR_TAG).performTouchInput { swipeRight() }
        // From the address and back onto it, where a tap would edit.
        node(ADDRESS_TAG).performTouchInput { swipe(centerLeft, center, durationMillis = 200) }
        assertNothingHappened(session)
        assertEquals(tab, tabs.activeTabId)

        swipeUp()
        node(TAB_SWITCHER_TAG).assertIsDisplayed()
    }

    // Up

    @Test
    fun aSwipeUpCanOpenANewTabInTheModeShowing() {
        show(BarGestures(swipeUp = SwipeUp.NewTab))
        pageWithHistory(isPrivate = true)
        assertTrue("New private tab" in offered())
        swipeUp()
        node(ADDRESS_FIELD_TAG).assertExists()
        compose.runOnIdle { assertEquals(2, tabs.privateTabs.size) }
    }

    @Test
    fun aSwipeUpCanEditTheAddress() {
        show(BarGestures(swipeUp = SwipeUp.EditAddress))
        pageWithHistory()
        // A tap on the address says as much already.
        assertEquals(listOf("Previous tab"), offered())
        swipeUp()
        node(ADDRESS_FIELD_TAG).assertExists()
        node(TAB_SWITCHER_TAG).assertDoesNotExist()
    }

    @Test
    fun offASwipeUpDoesNothingAndTheTabCountStillOpensTheSwitcher() {
        show(BarGestures(swipeUp = SwipeUp.Off))
        val session = pageWithHistory()
        swipeUp()
        node(ADDRESS_TAG).performTouchInput { swipe(bottomCenter, topCenter, durationMillis = 200) }
        assertNothingHappened(session)
        node(TAB_COUNT_TAG).performClick()
        node(TAB_SWITCHER_TAG).assertIsDisplayed()
    }

    @Test
    fun withoutTheTabCountAndTheSwipeTheMenuLeadsToTheTabs() {
        show(BarGestures(swipeUp = SwipeUp.Off)) {
            it.copy(customBarButtons = mapOf(BarForm.Pill to BarButtons(after = listOf(BarAction.Menu))))
        }
        pageWithHistory()
        assertTrue("Show all tabs" in offered())
        node(MENU_BUTTON_TAG).performClick()
        node(MENU_TABS_TAG).performClick()
        node(TAB_SWITCHER_TAG).assertIsDisplayed()
    }

    // Down

    private fun collapsing() = BarGestures(swipeDown = SwipeDown.CollapseBar)

    private fun swipeDown(tag: String = BAR_TAG) =
        node(tag).performTouchInput { swipeDown(startY = top + 1f, endY = bottom + 100f) }

    private fun drag(by: Offset) =
        node(ENGINE_SURFACE_TAG).performTouchInput {
            down(center)
            repeat(5) { moveBy(by / 5f) }
            up()
        }

    @Test
    fun aSwipeDownCollapsesTheBarOfAPageAtItsTopUntilATap() {
        show(collapsing())
        val session = pageWithHistory()
        assertEquals(listOf("Previous tab", "Collapse bar"), offered())
        swipeDown()
        assertSmall()
        assertEquals(listOf(HapticFeedbackType.GestureThresholdActivate), played)
        // The page settles, and says again where it is.
        compose.mainClock.advanceTimeBy(2_000)
        scroll(session, 0, 0, 1)
        compose.runOnIdle { session.finishLoading(title = "2") }
        assertNothingHappened(session)
        mini().performClick()
        assertFull()
    }

    @Test
    fun aSwipeDownFromTheTabCountOrAButtonIsNoTap() {
        show(collapsing())
        val session = pageWithHistory()
        for (tag in listOf(TAB_COUNT_TAG, MENU_BUTTON_TAG, ADDRESS_TAG)) {
            swipeDown(tag)
            assertSmall()
            assertNothingHappened(session)
            node(MENU_TABS_TAG).assertDoesNotExist()
            mini().performClick()
            assertFull()
        }
    }

    @Test
    fun aShortSlowDragDownLeavesTheBar() {
        show(collapsing())
        val session = pageWithHistory()
        node(ADDRESS_TAG).performTouchInput {
            swipe(center, center + Offset(0f, 24.dp.toPx()), durationMillis = 1_000)
        }
        assertFull()
        assertNothingHappened(session)
    }

    @Test
    fun aSwipeDownLeavesTheOtherSwipesAsTheyWere() {
        show(collapsing())
        pageWithHistory()
        val tab = tabs.activeTabId
        node(BAR_TAG).performTouchInput { swipeRight() }
        compose.runOnIdle {
            assertFalse(tabs.activeTabId == tab)
            controller.selectTab(tab!!)
        }
        swipeUp()
        node(TAB_SWITCHER_TAG).assertIsDisplayed()
    }

    @Test
    fun aCollapsedBarHasNoMoreUseForASwipeDown() {
        show(collapsing())
        val session = collapsedPage()
        val actions =
            mini()
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsActions.CustomActions)
                .orEmpty()
        assertFalse(actions.any { it.label == "Collapse bar" })
        mini().performTouchInput { swipe(topCenter, bottomCenter, durationMillis = 200) }
        assertSmall()
        assertNothingHappened(session)
    }

    @Test
    fun assistiveTechnologyCollapsesTheBarToo() {
        show(collapsing(), reducedMotion = true)
        pageWithHistory()
        val actions = node(ADDRESS_TAG).fetchSemanticsNode().config[SemanticsActions.CustomActions]
        compose.runOnIdle { actions.single { it.label == "Collapse bar" }.action() }
        assertSmall()
    }

    @Test
    fun onANewTabPageTheBarStays() {
        show(collapsing())
        compose.waitForIdle()
        assertFalse("Collapse bar" in offered())
        swipeDown()
        assertFull()
        node(ADDRESS_FIELD_TAG).assertDoesNotExist()
    }

    @Test
    fun aHiddenBarComesBackByADragDownOnAPageThatCannotScroll() {
        show(collapsing()) { it.copy(collapseStrategy = CollapseStrategy.Hide, expandOnlyOnTap = true) }
        pageWithHistory()
        swipeDown()
        node(BAR_TAG).assertIsNotDisplayed()
        // Up, sideways, or hardly at all is not what scrolls a page up.
        for (by in listOf(Offset(0f, -300f), Offset(300f, 100f), Offset(0f, 10f))) {
            drag(by)
            node(BAR_TAG).assertIsNotDisplayed()
        }
        drag(Offset(0f, 300f))
        node(BAR_TAG).assertIsDisplayed()
        assertFull()
    }

    @Test
    fun aHiddenBarComesBackByScrollingUpFurtherDownThePage() {
        show(collapsing()) { it.copy(collapseStrategy = CollapseStrategy.Hide) }
        val session = pageWithHistory()
        scroll(session, 30)
        swipeDown()
        node(BAR_TAG).assertIsNotDisplayed()
        // The page's own scroll decides there.
        drag(Offset(0f, 300f))
        node(BAR_TAG).assertIsNotDisplayed()
        scroll(session, 400, 370)
        node(BAR_TAG).assertIsDisplayed()
    }

    @Test
    fun aSmallBarStaysSmallThroughADragDownAtTheTop() {
        show(collapsing())
        pageWithHistory()
        swipeDown()
        drag(Offset(0f, 300f))
        assertSmall()
    }

    // Up, and held there

    /** Up past where letting go commits, and [holdMs] there before letting go. */
    private fun swipeUpAndHold(
        tag: String = BAR_TAG,
        holdMs: Long = HOLD_MS,
        up: Boolean = true,
    ) = node(tag).performTouchInput {
        down(center)
        repeat(5) { moveBy(Offset(0f, -20.dp.toPx())) }
        advanceEventTime(holdMs)
        move()
        if (up) up()
    }

    @Test
    fun heldASwipeUpDoesItsOwnThingAndLetGoTheOther() {
        show(BarGestures(swipeUp = SwipeUp.TabSwitcher, swipeUpHold = SwipeUp.NewTab))
        pageWithHistory()
        assertEquals(listOf("Previous tab", "New tab"), offered())
        // Before the finger lifts, and lifting it adds nothing.
        swipeUpAndHold(up = false)
        compose.runOnIdle { assertEquals(3, tabs.normalTabs.size) }
        node(BAR_TAG).performTouchInput {
            moveBy(Offset(0f, -40.dp.toPx()))
            up()
        }
        node(TAB_SWITCHER_TAG).assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(3, tabs.normalTabs.size)
            compose.activity.onBackPressedDispatcher.onBackPressed()
        }

        swipeUpAndHold(holdMs = 100)
        node(TAB_SWITCHER_TAG).assertIsDisplayed()
        compose.runOnIdle { assertEquals(3, tabs.normalTabs.size) }
    }

    @Test
    fun aHeldSwipeUpActsOnTimeThoughTheFingerKeepsStill() {
        show(BarGestures(swipeUp = SwipeUp.TabSwitcher, swipeUpHold = SwipeUp.NewTab))
        pageWithHistory()
        // No move comes to tell the time by.
        node(BAR_TAG).performTouchInput {
            down(center)
            repeat(5) { moveBy(Offset(0f, -20.dp.toPx())) }
        }
        compose.runOnIdle { assertEquals(2, tabs.normalTabs.size) }
        compose.mainClock.advanceTimeBy(HOLD_MS)
        compose.runOnIdle { assertEquals(3, tabs.normalTabs.size) }
        node(BAR_TAG).performTouchInput { up() }
        node(TAB_SWITCHER_TAG).assertDoesNotExist()
    }

    @Test
    fun aCreepingFingerStillHoldsAndASlowSwipeDoesNot() {
        show(BarGestures(swipeUp = SwipeUp.TabSwitcher, swipeUpHold = SwipeUp.NewTab))
        pageWithHistory()

        fun swipeUpGoingOnBy(step: Dp) =
            node(BAR_TAG).performTouchInput {
                down(center)
                repeat(4) { moveBy(Offset(0f, -20.dp.toPx())) }
                repeat(15) { moveBy(Offset(0f, -step.toPx()), delayMillis = 40) }
            }
        swipeUpGoingOnBy(1.5.dp)
        compose.runOnIdle { assertEquals(3, tabs.normalTabs.size) }
        node(BAR_TAG).performTouchInput { up() }
        node(TAB_SWITCHER_TAG).assertDoesNotExist()

        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        swipeUpGoingOnBy(6.dp)
        node(BAR_TAG).performTouchInput { up() }
        node(TAB_SWITCHER_TAG).assertIsDisplayed()
        compose.runOnIdle { assertEquals(3, tabs.normalTabs.size) }
    }

    @Test
    fun byDefaultHoldingASwipeUpChangesNothing() {
        show()
        pageWithHistory()
        swipeUpAndHold(up = false)
        // The page is in the finger's hold for as long as that is down.
        compose.onNodeWithTag(TAB_HERO_TAG, useUnmergedTree = true).assertExists()
        compose.runOnIdle { assertEquals(2, tabs.normalTabs.size) }
        node(BAR_TAG).performTouchInput { up() }
        node(TAB_SWITCHER_TAG).assertIsDisplayed()
    }

    @Test
    fun aSwipeUpCanBeForHoldingAlone() {
        show(BarGestures(swipeUp = SwipeUp.Off, swipeUpHold = SwipeUp.TabSwitcher))
        val session = pageWithHistory()
        swipeUpAndHold(holdMs = 100)
        assertNothingHappened(session)
        swipeUpAndHold()
        node(TAB_SWITCHER_TAG).assertIsDisplayed()
    }

    @Test
    fun aFingerThatStopsShortHoldsNothing() {
        show(BarGestures(swipeUp = SwipeUp.TabSwitcher, swipeUpHold = SwipeUp.NewTab))
        val session = pageWithHistory()
        node(ADDRESS_TAG).performTouchInput {
            down(center)
            repeat(3) { moveBy(Offset(0f, -10.dp.toPx())) }
            advanceEventTime(HOLD_MS)
            move()
            up()
        }
        assertNothingHappened(session)
    }

    @Test
    fun onThePhonesBarTheUnfoldedChoicesDoNotCount() {
        show(
            BarGestures(
                swipeUp = SwipeUp.Off,
                unfoldedSwipeUp = SwipeUp.NewTab,
                unfoldedSwipeUpHold = SwipeUp.NewTab,
            ),
        )
        val session = pageWithHistory()
        swipeUp()
        swipeUpAndHold()
        assertNothingHappened(session)
    }

    @Test
    fun aSwipeUpSwitchesThePhonesRowsAndNotTheUnfoldedOnes() {
        show(BarGestures(swipeUp = SwipeUp.ToggleRows))
        val session = pageWithHistory()
        val style = { settings.current.value.compactBarStyle }
        assertEquals(listOf("Previous tab", "Switch to two rows"), offered())
        swipeUp()
        compose.runOnIdle { assertEquals(CompactBarStyle.TwoRows, style()) }
        assertEquals(listOf("Previous tab", "Switch to one row"), offered())
        // From either row.
        swipeUp(barButtonTag(BarAction.Share))
        compose.runOnIdle { assertEquals(CompactBarStyle.OneRow, style()) }
        swipeUp()
        swipeUp(ADDRESS_TAG)
        compose.runOnIdle {
            assertEquals(CompactBarStyle.OneRow, style())
            assertEquals(ExpandedBarStyle.OneRow, settings.current.value.expandedBarStyle)
        }
        assertNothingHappened(session)
    }

    @Test
    fun swipingUpOnTheSmallBarBringsItBackInTheOtherLayout() {
        show(BarGestures(swipeUp = SwipeUp.ToggleRows))
        val session = pageWithHistory()
        for (y in listOf(200, 400)) compose.runOnIdle { session.scrollTo(y) }
        compose.waitForIdle()
        node(LOWER_ROW_TAG).assertDoesNotExist()
        compose.onNodeWithTag(BAR_TAG, useUnmergedTree = true).performTouchInput {
            swipeUp(startY = bottom, endY = top - 200f)
        }
        node(LOWER_ROW_TAG).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w914dp-h411dp")
    fun onItsSideAPhoneHasNoRowsToSwitch() {
        show(BarGestures(swipeUp = SwipeUp.ToggleRows), window = WindowGeometry(widthDp = 914f, heightDp = 411f)) {
            it.copy(compactBarStyle = CompactBarStyle.TwoRows)
        }
        val session = pageWithHistory()
        node(LOWER_ROW_TAG).assertDoesNotExist()
        assertEquals(listOf("Previous tab"), offered())
        swipeUp()
        assertNothingHappened(session)
        assertEquals(CompactBarStyle.TwoRows, settings.current.value.compactBarStyle)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun unfoldedHoldingASwipeUpCanSwitchBetweenOneRowAndTwo() {
        show(
            BarGestures(
                swipeUp = SwipeUp.TabSwitcher,
                swipeUpHold = SwipeUp.NewTab,
                unfoldedSwipeUpHold = SwipeUp.ToggleRows,
            ),
            window = TABLET,
        )
        pageWithHistory()
        val style = { settings.current.value.expandedBarStyle }
        assertEquals(listOf("Switch to two rows", "Show all tabs"), offered())
        swipeUpAndHold(TAB_STRIP_TAG)
        compose.runOnIdle { assertEquals(ExpandedBarStyle.TwoRows, style()) }
        assertEquals(listOf("Switch to one row", "Show all tabs"), offered())
        // From the tabs on the card, then from the address in one row.
        swipeUpAndHold(TAB_STRIP_TAG)
        compose.runOnIdle { assertEquals(ExpandedBarStyle.OneRow, style()) }
        swipeUpAndHold(ADDRESS_TAG)
        compose.runOnIdle {
            assertEquals(ExpandedBarStyle.TwoRows, style())
            assertEquals(2, tabs.normalTabs.size)
        }
        swipeUp()
        node(TAB_SWITCHER_TAG).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun unfoldedASwipeUpCanSwitchTheRowsAndTheMenuHasTheTabs() {
        show(BarGestures(unfoldedSwipeUp = SwipeUp.ToggleRows), window = TABLET)
        pageWithHistory()
        swipeUp()
        compose.runOnIdle { assertEquals(ExpandedBarStyle.TwoRows, settings.current.value.expandedBarStyle) }
        node(TAB_SWITCHER_TAG).assertDoesNotExist()
        node(MENU_BUTTON_TAG).performClick()
        node(MENU_TABS_TAG).assertExists()
    }

    // Beside a tab strip

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun theStripAndTheUrlPillTakeTheChosenSwipeUp() {
        show(BarGestures(swipeUp = SwipeUp.NewTab), window = TABLET)
        pageWithHistory()
        assertEquals(listOf("New tab", "Show all tabs"), offered())
        swipeUp(TAB_STRIP_TAG)
        node(TAB_SWITCHER_TAG).assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(3, tabs.normalTabs.size)
            compose.activity.onBackPressedDispatcher.onBackPressed()
        }
        // The new tab is still there: the URL pill's swipe has the address ready in it again.
        node(ADDRESS_FIELD_TAG).assertDoesNotExist()
        swipeUp()
        node(ADDRESS_FIELD_TAG).assertExists()
        compose.runOnIdle { assertEquals(3, tabs.normalTabs.size) }
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun besideAStripTheMenuHasTheTabsWhereASwipeUpHasNot() {
        show(window = TABLET)
        val session = pageWithHistory()
        compose.runOnIdle { settings.current.value = BrowserSettings(gestures = BarGestures(swipeUp = SwipeUp.Off)) }
        swipeUp()
        swipeUp(TAB_STRIP_TAG)
        assertNothingHappened(session)
        node(MENU_BUTTON_TAG).performClick()
        node(MENU_TABS_TAG).performClick()
        node(TAB_SWITCHER_TAG).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun theTwoRowCardTakesTheSameGestures() {
        show(
            BarGestures(
                swipeUp = SwipeUp.Off,
                holdAddress = BarShortcut.Reload,
                doubleTapAddress = BarShortcut.History,
            ),
            window = TABLET,
        ) { it.copy(expandedBarStyle = ExpandedBarStyle.TwoRows) }
        val session = pageWithHistory()
        swipeUp()
        assertNothingHappened(session)
        node(ADDRESS_TAG).performTouchInput { longClick() }
        compose.runOnIdle { assertEquals(1, session.reloads) }
        node(ADDRESS_TAG).performTouchInput { doubleClick() }
        node(ADDRESS_FIELD_TAG).assertDoesNotExist()
        node(HISTORY_SHEET_TAG).assertExists()
    }

    // The tab count

    @Test
    fun holdingTheTabCountOpensATabOfTheChosenKind() {
        show(BarGestures(holdTabCount = TabCountHold.NewPrivateTab))
        pageWithHistory()
        assertEquals("New private tab", holdLabel(TAB_COUNT_TAG))
        node(TAB_COUNT_TAG).performTouchInput { longClick() }
        compose.runOnIdle {
            assertTrue(tabs.isPrivate)
            assertEquals(1, tabs.privateTabs.size)
        }
    }

    @Test
    fun holdingTheTabCountCanCloseTheTab() {
        show(BarGestures(holdTabCount = TabCountHold.CloseTab))
        pageWithHistory()
        val closed = tabs.activeTabId
        assertEquals("Close tab", holdLabel(TAB_COUNT_TAG))
        node(TAB_COUNT_TAG).performTouchInput { longClick() }
        compose.runOnIdle {
            assertEquals(1, tabs.normalTabs.size)
            assertFalse(tabs.activeTabId == closed)
        }
        // The last one leaves a new tab in its place.
        node(TAB_COUNT_TAG).performTouchInput { longClick() }
        compose.runOnIdle { assertTrue(tabs.normalTabs.single().isBlank) }
    }

    @Test
    fun holdingTheTabCountCanSwitchBetweenRegularAndPrivate() {
        show(BarGestures(holdTabCount = TabCountHold.SwitchMode))
        pageWithHistory()
        val regular = tabs.activeTabId
        assertEquals("Switch to private tabs", holdLabel(TAB_COUNT_TAG))
        node(TAB_COUNT_TAG).performTouchInput { longClick() }
        // The first private tab, opened as any other new one.
        node(ADDRESS_FIELD_TAG).assertExists()
        compose.runOnIdle {
            assertTrue(tabs.isPrivate)
            compose.activity.onBackPressedDispatcher.onBackPressed()
        }

        assertEquals("Switch to regular tabs", holdLabel(TAB_COUNT_TAG))
        node(TAB_COUNT_TAG).performTouchInput { longClick() }
        compose.runOnIdle { assertEquals(regular, tabs.activeTabId) }
        node(TAB_COUNT_TAG).performTouchInput { longClick() }
        node(ADDRESS_FIELD_TAG).assertDoesNotExist()
        compose.runOnIdle {
            assertTrue(tabs.isPrivate)
            assertEquals(1, tabs.privateTabs.size)
        }
    }

    // The address

    @Test
    fun everyShortcutWorksHeldAndTappedTwice() {
        show()
        val session = pageWithHistory()
        val shortcuts = BarShortcut.entries - BarShortcut.Off - BarShortcut.NewTab
        for (shortcut in shortcuts) {
            use(BarGestures(holdAddress = shortcut))
            assertEquals(LABELS.getValue(shortcut), holdLabel(ADDRESS_TAG))
            node(ADDRESS_TAG).performTouchInput { longClick() }
            assertDone(shortcut, session, times = 1)

            use(BarGestures(doubleTapAddress = shortcut))
            assertNull(holdLabel(ADDRESS_TAG))
            assertTrue(LABELS.getValue(shortcut) in offered())
            node(ADDRESS_TAG).performTouchInput { doubleClick() }
            assertDone(shortcut, session, times = 2)
        }
    }

    private fun use(gestures: BarGestures) {
        compose.runOnIdle { settings.current.value = BrowserSettings(gestures = gestures) }
        compose.waitForIdle()
    }

    private fun assertDone(
        shortcut: BarShortcut,
        session: FakeEngineSession,
        times: Int,
    ) {
        node(ADDRESS_FIELD_TAG).assertDoesNotExist()
        when (shortcut) {
            BarShortcut.CopyAddress -> {
                assertEquals(url(2), clip()?.getItemAt(0)?.text)
                assertNull(clip()?.description?.extras)
            }

            BarShortcut.Reload -> {
                compose.runOnIdle {
                    assertEquals(times, session.reloads)
                    session.finishLoading(title = "2")
                }
            }

            BarShortcut.Bookmarks -> {
                closeSheet(BOOKMARKS_SHEET_TAG)
            }

            BarShortcut.History -> {
                closeSheet(HISTORY_SHEET_TAG)
            }

            BarShortcut.Share -> {
                val sent = shadowOf(compose.activity).nextStartedActivity
                assertEquals(Intent.ACTION_CHOOSER, sent.action)
            }

            BarShortcut.DesktopSite -> {
                compose.runOnIdle {
                    assertEquals(times == 1, session.state.value.desktopMode)
                    session.finishLoading(title = "2")
                }
            }

            BarShortcut.Home -> {
                compose.runOnIdle {
                    assertTrue(session.state.value.isBlank)
                    assertTrue(controller.goBack())
                    session.finishLoading(title = "2")
                    assertEquals(url(2), session.state.value.url)
                }
            }

            BarShortcut.Off, BarShortcut.NewTab -> {
                error("$shortcut has tests of its own")
            }
        }
    }

    /** Done by [open], which leaves the address ready in the one tab more there is. */
    private fun assertOpensATab(
        isPrivate: Boolean,
        open: () -> Unit,
    ) {
        val before = tabs
        open()
        node(ADDRESS_FIELD_TAG).assertIsFocused()
        compose.runOnIdle {
            assertEquals(isPrivate, tabs.isPrivate)
            assertEquals(before.normalTabs.size + if (isPrivate) 0 else 1, tabs.normalTabs.size)
            assertEquals(before.privateTabs.size + if (isPrivate) 1 else 0, tabs.privateTabs.size)
            assertFalse(tabs.activeTabId == before.activeTabId)
        }
    }

    @Test
    fun holdingTheAddressCanOpenATabWhichLiftingTheFingerLeavesAlone() {
        show(BarGestures(holdAddress = BarShortcut.NewTab))
        pageWithHistory()
        assertEquals("New tab", holdLabel(ADDRESS_TAG))
        assertOpensATab(isPrivate = false) {
            node(ADDRESS_TAG).performTouchInput { down(center) }
            compose.mainClock.advanceTimeBy(HOLD_MS)
        }
        node(ADDRESS_FIELD_TAG).performTouchInput { up() }
        node(ADDRESS_FIELD_TAG).assertIsFocused()
        compose.runOnIdle { assertEquals(listOf(HapticFeedbackType.LongPress), played) }
    }

    @Test
    fun holdingTheAddressInPrivateModeOpensAPrivateTab() {
        show(BarGestures(holdAddress = BarShortcut.NewTab))
        pageWithHistory(isPrivate = true)
        assertEquals("New private tab", holdLabel(ADDRESS_TAG))
        assertOpensATab(isPrivate = true) { node(ADDRESS_TAG).performTouchInput { longClick() } }
    }

    @Test
    fun doubleTappingTheAddressCanOpenATab() {
        show(BarGestures(doubleTapAddress = BarShortcut.NewTab))
        pageWithHistory()
        assertTrue("New tab" in offered())
        assertOpensATab(isPrivate = false) { node(ADDRESS_TAG).performTouchInput { doubleClick() } }
    }

    @Test
    fun onANewTabPageHoldingForANewTabReadiesTheAddressOfTheSameOne() {
        show(BarGestures(holdAddress = BarShortcut.NewTab))
        pageWithHistory()
        val blank = compose.runOnIdle { controller.openNewTabPage() }
        assertEquals("New tab", holdLabel(ADDRESS_TAG))
        node(ADDRESS_TAG).performTouchInput { longClick() }
        node(ADDRESS_FIELD_TAG).assertIsFocused()
        compose.runOnIdle {
            assertEquals(blank, tabs.activeTabId)
            assertEquals(3, tabs.normalTabs.size)
        }
    }

    private fun closeSheet(tag: String) {
        node(tag).assertExists()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        node(tag).assertDoesNotExist()
    }

    private fun clip() = compose.activity.getSystemService(ClipboardManager::class.java).primaryClip

    @Test
    fun aPrivateTabsAddressIsCopiedAsSensitive() {
        show(BarGestures(holdAddress = BarShortcut.CopyAddress))
        pageWithHistory(isPrivate = true)
        node(ADDRESS_TAG).performTouchInput { longClick() }
        assertEquals(url(2), clip()?.getItemAt(0)?.text)
        assertTrue(clip()!!.description.extras.getBoolean("android.content.extra.IS_SENSITIVE"))
    }

    @Test
    fun withoutAPageAShortcutForOneIsNotThere() {
        show(BarGestures(holdAddress = BarShortcut.CopyAddress, doubleTapAddress = BarShortcut.Reload))
        compose.waitForIdle()
        assertNull(holdLabel(ADDRESS_TAG))
        assertFalse("Reload" in offered())
    }

    @Test
    fun withADoubleTapASingleOneStillEdits() {
        show(BarGestures(doubleTapAddress = BarShortcut.Reload))
        val session = pageWithHistory()
        node(ADDRESS_TAG).performClick()
        // Once no second tap has come.
        compose.mainClock.advanceTimeBy(DOUBLE_TAP_WAIT_MS)
        node(ADDRESS_FIELD_TAG).assertExists()
        compose.runOnIdle { assertEquals(0, session.reloads) }
    }

    @Test
    fun aSlowSwipeFromTheAddressIsNoHold() {
        show(BarGestures(holdAddress = BarShortcut.Reload))
        val session = pageWithHistory()
        val tab = tabs.activeTabId
        node(ADDRESS_TAG).performTouchInput { swipeRight(startX = left + 1f, endX = right, durationMillis = 1_500) }
        compose.runOnIdle {
            assertEquals(0, session.reloads)
            assertFalse(tabs.activeTabId == tab)
        }
    }

    @Test
    fun aHoldThatDidItsWorkDoesNotTurnIntoASwipe() {
        show(BarGestures(holdAddress = BarShortcut.Reload))
        val session = pageWithHistory()
        val tab = tabs.activeTabId
        node(ADDRESS_TAG).performTouchInput {
            down(center)
            advanceEventTime(1_000)
            move()
        }
        node(ADDRESS_TAG).performTouchInput {
            repeat(6) { moveBy(Offset(20.dp.toPx(), 0f)) }
            up()
        }
        compose.runOnIdle {
            assertEquals(1, session.reloads)
            assertEquals(tab, tabs.activeTabId)
        }
    }

    // The menu button

    private fun assertHoldingTheMenuReloads(
        session: FakeEngineSession,
        reloads: Int = 1,
    ) {
        assertEquals("Reload", holdLabel(MENU_BUTTON_TAG))
        node(MENU_BUTTON_TAG).performTouchInput { longClick() }
        node(MENU_TAG).assertDoesNotExist()
        compose.runOnIdle { assertEquals(reloads, session.reloads) }
    }

    private fun assertATapStillOpensTheMenu() {
        node(MENU_BUTTON_TAG).performClick()
        node(MENU_TAG).assertExists()
    }

    @Test
    fun everyShortcutWorksOnTheMenuButtonWithoutOpeningTheMenu() {
        show()
        val session = pageWithHistory()
        for (hold in MenuHold.entries - MenuHold.Off - MenuHold.NewTab - MenuHold.ToggleRows) {
            val shortcut = hold.shortcut!!
            use(BarGestures(holdMenu = hold))
            assertEquals(LABELS.getValue(shortcut), holdLabel(MENU_BUTTON_TAG))
            node(MENU_BUTTON_TAG).performTouchInput { longClick() }
            node(MENU_TAG).assertDoesNotExist()
            assertDone(shortcut, session, times = 1)
        }
        assertATapStillOpensTheMenu()
    }

    @Test
    fun holdingTheMenuButtonOpensATabInTheModeShowing() {
        show(BarGestures(holdMenu = MenuHold.NewTab))
        pageWithHistory()
        val before = tabs.normalTabs.size
        assertEquals("New tab", holdLabel(MENU_BUTTON_TAG))
        node(MENU_BUTTON_TAG).performTouchInput { longClick() }
        node(MENU_TAG).assertDoesNotExist()
        node(ADDRESS_FIELD_TAG).assertExists()
        compose.runOnIdle {
            assertFalse(tabs.isPrivate)
            assertEquals(before + 1, tabs.normalTabs.size)
            controller.openTab(isPrivate = true)
            controller.openSession().loadUrl("https://private.example/")
            engine.session.finishLoading(title = "private")
        }
        assertEquals("New private tab", holdLabel(MENU_BUTTON_TAG))
        node(MENU_BUTTON_TAG).performTouchInput { longClick() }
        compose.runOnIdle {
            assertEquals(2, tabs.privateTabs.size)
            assertEquals(before + 1, tabs.normalTabs.size)
        }
    }

    @Test
    fun holdingTheMenuButtonSwitchesThePhonesRowsUnderTheFinger() {
        show(BarGestures(holdMenu = MenuHold.ToggleRows))
        val session = pageWithHistory()
        for ((label, style) in listOf(
            "Switch to two rows" to CompactBarStyle.TwoRows,
            "Switch to one row" to CompactBarStyle.OneRow,
        )) {
            assertEquals(label, holdLabel(MENU_BUTTON_TAG))
            // The button goes to its place in the other layout before the finger lifts, which is no tap on it.
            val at = node(MENU_BUTTON_TAG).fetchSemanticsNode().boundsInRoot.center
            compose.onRoot().performTouchInput {
                down(at)
                advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
                move()
            }
            compose.waitForIdle()
            assertEquals(style, settings.current.value.compactBarStyle)
            compose.onRoot().performTouchInput { up() }
            compose.waitForIdle()
            node(MENU_TAG).assertDoesNotExist()
        }
        assertEquals(ExpandedBarStyle.OneRow, settings.current.value.expandedBarStyle)
        assertNothingHappened(session)
        assertATapStillOpensTheMenu()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun holdingTheMenuButtonSwitchesTheUnfoldedRows() {
        show(BarGestures(holdMenu = MenuHold.ToggleRows), window = TABLET)
        pageWithHistory()
        node(MENU_BUTTON_TAG).performTouchInput { longClick() }
        compose.runOnIdle {
            assertEquals(ExpandedBarStyle.TwoRows, settings.current.value.expandedBarStyle)
            assertEquals(CompactBarStyle.OneRow, settings.current.value.compactBarStyle)
        }
        node(MENU_BUTTON_TAG).performTouchInput { longClick() }
        assertEquals(ExpandedBarStyle.OneRow, settings.current.value.expandedBarStyle)
        node(MENU_TAG).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w914dp-h411dp")
    fun onItsSideTheMenuButtonHasNoRowsToSwitch() {
        show(BarGestures(holdMenu = MenuHold.ToggleRows), window = WindowGeometry(widthDp = 914f, heightDp = 411f))
        pageWithHistory()
        assertNull(holdLabel(MENU_BUTTON_TAG))
        assertATapStillOpensTheMenu()
    }

    @Test
    fun byDefaultTheMenuButtonIsNotHeld() {
        show()
        val session = pageWithHistory()
        assertNull(holdLabel(MENU_BUTTON_TAG))
        assertATapStillOpensTheMenu()
        compose.runOnIdle { assertEquals(0, session.reloads) }
    }

    @Test
    fun withoutAPageTheMenuButtonHasNoShortcutForOne() {
        show(BarGestures(holdMenu = MenuHold.Reload))
        compose.waitForIdle()
        assertNull(holdLabel(MENU_BUTTON_TAG))
        assertATapStillOpensTheMenu()
    }

    @Test
    fun theMenuButtonIsHeldBesideWhatHasTheAddresssPlace() {
        show(BarGestures(holdMenu = MenuHold.Reload))
        val session = pageWithHistory()
        compose.runOnIdle { session.select("some text") }
        node(SELECTION_COPY_TAG).assertExists()
        assertHoldingTheMenuReloads(session)
        compose.runOnIdle {
            session.select(null)
            session.finishLoading(title = "2")
            session.updateMedia { it.playing().withMetadata("Song", "Band") }
        }
        node(MEDIA_BUTTON_TAG).assertExists()
        assertHoldingTheMenuReloads(session, reloads = 2)
    }

    @Test
    fun theMiniPillHasNoMenuButtonToHold() {
        show(BarGestures(holdMenu = MenuHold.Reload))
        val session = pageWithHistory()
        for (y in listOf(200, 600, 1_200)) compose.runOnIdle { session.scrollTo(y) }
        compose.onNodeWithTag(MINI_PILL_TAG, useUnmergedTree = true).assertExists()
        node(MENU_BUTTON_TAG).assertDoesNotExist()
        compose.onNodeWithTag(MINI_PILL_TAG, useUnmergedTree = true).performTouchInput { longClick() }
        compose.runOnIdle { assertEquals(0, session.reloads) }
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun theMenuButtonIsHeldInOneRow() {
        show(BarGestures(holdMenu = MenuHold.Reload), window = TABLET)
        assertHoldingTheMenuReloads(pageWithHistory())
        assertATapStillOpensTheMenu()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun theMenuButtonIsHeldInTwoRows() {
        show(BarGestures(holdMenu = MenuHold.Reload), window = TABLET) {
            it.copy(expandedBarStyle = ExpandedBarStyle.TwoRows)
        }
        assertHoldingTheMenuReloads(pageWithHistory())
        assertATapStillOpensTheMenu()
    }

    // The mini-pill

    private fun scroll(
        session: FakeEngineSession,
        vararg to: Int,
    ) {
        for (y in to) compose.runOnIdle { session.scrollTo(y) }
        compose.waitForIdle()
    }

    /** The whole of the collapsed bar's touch target, which TalkBack focuses. */
    private fun mini() =
        compose.onNode(
            SemanticsMatcher("the mini-pill") {
                it.config.getOrNull(SemanticsActions.OnClick)?.label == "Show the address bar"
            },
        )

    private fun miniHoldLabel(): String? =
        mini()
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsActions.OnLongClick)
            ?.label

    private fun assertSmall() {
        compose.onNodeWithTag(MINI_PILL_TAG, useUnmergedTree = true).assertExists()
        node(ADDRESS_TAG).assertDoesNotExist()
    }

    private fun assertFull() {
        compose.onNodeWithTag(MINI_PILL_TAG, useUnmergedTree = true).assertDoesNotExist()
        node(ADDRESS_TAG).assertIsDisplayed()
    }

    private fun collapsedPage(isPrivate: Boolean = false): FakeEngineSession =
        pageWithHistory(isPrivate).also {
            scroll(it, 200, 600, 1_200)
            assertSmall()
        }

    @Test
    fun everyShortcutWorksOnTheMiniPillWhichStaysSmall() {
        show()
        val session = collapsedPage()
        val bringTheBarBack = setOf(MiniPillHold.EditAddress, MiniPillHold.NewTab, MiniPillHold.Home)
        for (hold in MiniPillHold.entries - MiniPillHold.Off - bringTheBarBack) {
            val shortcut = hold.shortcut!!
            use(BarGestures(holdMiniPill = hold))
            assertEquals(LABELS.getValue(shortcut), miniHoldLabel())
            mini().performTouchInput { longClick() }
            assertDone(shortcut, session, times = 1)
            assertSmall()
        }
        mini().performClick()
        assertFull()
    }

    /** It leads to another page, which has the whole bar. */
    @Test
    fun homeOnTheMiniPillBringsTheBarBack() {
        show(BarGestures(holdMiniPill = MiniPillHold.Home))
        val session = collapsedPage()
        assertEquals("Home", miniHoldLabel())
        mini().performTouchInput { longClick() }
        assertDone(BarShortcut.Home, session, times = 1)
        assertFull()
    }

    @Test
    fun holdingTheMiniPillCanOpenATabWithTheWholeBar() {
        show(BarGestures(holdMiniPill = MiniPillHold.NewTab))
        collapsedPage()
        assertEquals("New tab", miniHoldLabel())
        assertOpensATab(isPrivate = false) { mini().performTouchInput { longClick() } }
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        assertFull()
    }

    @Test
    fun byDefaultHoldingTheMiniPillIsATap() {
        show()
        val session = collapsedPage()
        assertNull(miniHoldLabel())
        mini().performTouchInput { longClick() }
        assertFull()
        assertNothingHappened(session)
        assertEquals(emptyList<HapticFeedbackType>(), played)
    }

    @Test
    fun withNothingToShareTheMiniPillIsNotHeld() {
        show(BarGestures(holdMiniPill = MiniPillHold.CopyAddress))
        val session = pageWithHistory()
        compose.runOnIdle {
            session.loadUrl("data:text/plain,hello")
            session.finishLoading(title = "")
        }
        scroll(session, 200, 600, 1_200)
        assertSmall()
        assertNull(miniHoldLabel())
        mini().performTouchInput { longClick() }
        assertFull()
        assertNull(clip())
    }

    private fun assertHoldingTheMiniPillEdits(
        session: FakeEngineSession,
        address: String,
    ) {
        assertEquals("Edit address", miniHoldLabel())
        mini().performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(HOLD_MS)
        // Before the finger lifts, all of it selected as after a tap on the address.
        val field = node(ADDRESS_FIELD_TAG).assertIsFocused().fetchSemanticsNode().config
        assertEquals(address, field[SemanticsProperties.EditableText].text)
        assertEquals(TextRange(0, address.length), field[SemanticsProperties.TextSelectionRange])
        // Lifting it, over the field by now, is no tap: the text would no longer be selected.
        node(ADDRESS_FIELD_TAG).performTouchInput { up() }
        assertEquals(
            TextRange(0, address.length),
            node(ADDRESS_FIELD_TAG).fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange],
        )
        node(TAB_SWITCHER_TAG).assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(listOf(HapticFeedbackType.LongPress), played)
            assertEquals(0, session.reloads)
            compose.activity.onBackPressedDispatcher.onBackPressed()
        }
        // As after any edit.
        node(ADDRESS_FIELD_TAG).assertDoesNotExist()
        assertFull()
    }

    @Test
    fun holdingTheMiniPillCanEditTheAddress() {
        show(BarGestures(holdMiniPill = MiniPillHold.EditAddress))
        assertHoldingTheMiniPillEdits(collapsedPage(), url(2))
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun unfoldedHoldingTheMiniPillCanEditTheAddress() {
        show(BarGestures(holdMiniPill = MiniPillHold.EditAddress), window = TABLET)
        assertHoldingTheMiniPillEdits(collapsedPage(), url(2))
    }

    @Test
    fun theAddressOfAPageThatCannotBeSharedCanBeEditedFromTheMiniPill() {
        show(BarGestures(holdMiniPill = MiniPillHold.EditAddress))
        val session = pageWithHistory()
        compose.runOnIdle {
            session.loadUrl("data:text/plain,hello")
            session.finishLoading(title = "")
        }
        scroll(session, 200, 600, 1_200)
        assertHoldingTheMiniPillEdits(session, "data:text/plain,hello")
    }

    @Test
    fun aHoldOnTheMiniPillActsOnceWithOneHapticBeforeTheFingerLifts() {
        show(BarGestures(holdMiniPill = MiniPillHold.Reload))
        val session = collapsedPage()
        val tab = tabs.activeTabId
        mini().performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(HOLD_MS)
        compose.runOnIdle {
            assertEquals(1, session.reloads)
            assertEquals(listOf(HapticFeedbackType.LongPress), played)
        }
        // Nor does the rest of the touch make it a swipe or a tap.
        mini().performTouchInput {
            repeat(5) { moveBy(Offset(20.dp.toPx(), 0f)) }
            repeat(5) { moveBy(Offset(0f, -20.dp.toPx())) }
            up()
        }
        node(TAB_SWITCHER_TAG).assertDoesNotExist()
        assertSmall()
        compose.runOnIdle {
            assertEquals(1, session.reloads)
            assertEquals(tab, tabs.activeTabId)
            assertEquals(listOf(HapticFeedbackType.LongPress), played)
        }
    }

    @Test
    fun slowSwipesOnTheMiniPillAreNoHold() {
        show(
            BarGestures(
                swipeUp = SwipeUp.TabSwitcher,
                swipeUpHold = SwipeUp.NewTab,
                holdMiniPill = MiniPillHold.Reload,
            ),
        )
        val session = collapsedPage()
        val tab = tabs.activeTabId
        mini().performTouchInput {
            down(center)
            repeat(5) { moveBy(Offset(0f, -20.dp.toPx())) }
            advanceEventTime(HOLD_MS)
            move()
            up()
        }
        compose.runOnIdle {
            assertEquals(3, tabs.normalTabs.size)
            assertEquals(0, session.reloads)
            controller.closeTab(tabs.activeTabId!!)
            compose.activity.onBackPressedDispatcher.onBackPressed()
            controller.selectTab(tab!!)
        }
        scroll(session, 1_600, 2_000)
        assertSmall()

        mini().performTouchInput { swipeRight(startX = centerX, endX = right + 200f, durationMillis = 1_500) }
        compose.runOnIdle {
            assertEquals(0, session.reloads)
            assertFalse(tabs.activeTabId == tab)
            controller.selectTab(tab!!)
        }
        scroll(session, 2_400, 2_800)
        assertSmall()

        mini().performTouchInput { swipeUp(startY = centerY, endY = top - 200f, durationMillis = 300) }
        node(TAB_SWITCHER_TAG).assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, session.reloads) }
    }

    @Test
    fun aDragOnTheMiniPillWhoseGestureIsOffIsNoHold() {
        show(BarGestures(sideSwipe = SideSwipe.Off, swipeUp = SwipeUp.Off, holdMiniPill = MiniPillHold.Reload))
        val session = collapsedPage()
        for (step in listOf(Offset(3f, 0f), Offset(0f, -3f))) {
            mini().performTouchInput {
                down(center)
                repeat(8) { moveBy(step * density) }
                advanceEventTime(HOLD_MS)
                move()
                up()
            }
        }
        assertNothingHappened(session)
        assertSmall()
        compose.runOnIdle { assertEquals(0, session.reloads) }
    }

    @Test
    fun aBarThatGrowsOrShrinksUnderTheFingerDoesNothing() {
        show(BarGestures(holdMiniPill = MiniPillHold.Reload, holdAddress = BarShortcut.Reload))
        val session = collapsedPage()
        mini().performTouchInput { down(center) }
        scroll(session, 1_100, 1_000)
        assertFull()
        compose.mainClock.advanceTimeBy(HOLD_MS)
        node(BAR_TAG).performTouchInput { up() }
        assertFull()
        assertNothingHappened(session)

        node(ADDRESS_TAG).performTouchInput { down(center) }
        scroll(session, 1_400, 1_800)
        assertSmall()
        compose.mainClock.advanceTimeBy(HOLD_MS)
        mini().performTouchInput { up() }
        assertSmall()
        assertNothingHappened(session)
        compose.runOnIdle { assertEquals(0, session.reloads) }
    }

    @Test
    fun aPrivateTabsAddressIsCopiedAsSensitiveFromTheMiniPill() {
        show(BarGestures(holdMiniPill = MiniPillHold.CopyAddress))
        collapsedPage(isPrivate = true)
        mini().performTouchInput { longClick() }
        assertEquals(url(2), clip()?.getItemAt(0)?.text)
        assertTrue(clip()!!.description.extras.getBoolean("android.content.extra.IS_SENSITIVE"))
    }

    private fun assertTheMiniPillIsHeldIn(style: ExpandedBarStyle) {
        show(BarGestures(holdMiniPill = MiniPillHold.Reload), window = TABLET) {
            it.copy(expandedBarStyle = style, collapseStrategy = CollapseStrategy.Side)
        }
        val session = collapsedPage()
        // A drag too short to be a swipe is no hold either.
        mini().performTouchInput {
            down(center)
            repeat(8) { moveBy(Offset(4.dp.toPx(), 0f)) }
            advanceEventTime(HOLD_MS)
            move()
            up()
        }
        compose.runOnIdle { assertEquals(0, session.reloads) }
        assertSmall()
        mini().performTouchInput { longClick() }
        compose.runOnIdle { assertEquals(1, session.reloads) }
        assertSmall()
        mini().performClick()
        assertFull()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun theMiniPillIsHeldInOneRow() = assertTheMiniPillIsHeldIn(ExpandedBarStyle.OneRow)

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun theMiniPillIsHeldInTwoRows() = assertTheMiniPillIsHeldIn(ExpandedBarStyle.TwoRows)

    private companion object {
        const val DOUBLE_TAP_WAIT_MS = 500L
        const val HOLD_MS = 1_000L
        val PHONE = WindowGeometry(widthDp = 411f, heightDp = 914f)
        val TABLET = WindowGeometry(widthDp = 1280f, heightDp = 800f)

        val LABELS =
            mapOf(
                BarShortcut.CopyAddress to "Copy address",
                BarShortcut.Reload to "Reload",
                BarShortcut.Bookmarks to "Bookmarks",
                BarShortcut.History to "History",
                BarShortcut.Share to "Share",
                BarShortcut.DesktopSite to "Desktop site",
                BarShortcut.Home to "Home",
            )
    }
}
