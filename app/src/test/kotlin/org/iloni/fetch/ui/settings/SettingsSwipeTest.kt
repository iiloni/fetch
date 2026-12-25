package org.iloni.fetch.ui.settings

import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ScrollWheel
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.ReleaseChannel
import org.iloni.fetch.appicon.AppIcon
import org.iloni.fetch.appicon.AppIcons
import org.iloni.fetch.core.data.settings.BarAction
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.EngineInfo
import org.iloni.fetch.core.engine.extensions.AdBlockerStatus
import org.iloni.fetch.core.engine.testing.FakeExtensionManager
import org.iloni.fetch.testing.FakeLauncherEntries
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.tier.LayoutTier
import org.iloni.fetch.ui.library.BrowsingDataCleaner
import org.iloni.fetch.ui.library.FakeDownloadRepository
import org.iloni.fetch.ui.library.FakeHistoryRepository
import org.iloni.fetch.ui.library.FakeSiteOverrideRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Pulling the phone's Settings away, down from a page's top or up from its bottom. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class SettingsSwipeTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var open by mutableStateOf(true)
    private var tier by mutableStateOf(LayoutTier.Compact)
    private var updatesHeight by mutableStateOf(2_000.dp)
    private var closes = 0
    private val played = mutableListOf<HapticFeedbackType>()

    /** On [openPage]: Updates is as tall as [updatesHeight] has it, and Tracking fits the screen. */
    private fun show(
        openPage: SettingsPage = SettingsPage.Updates,
        reducedMotion: Boolean = false,
    ) {
        val feedback =
            object : HapticFeedback {
                override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                    played += hapticFeedbackType
                }
            }
        compose.setContent {
            CompositionLocalProvider(LocalHapticFeedback provides feedback) {
                FetchTheme(reducedMotion = reducedMotion) {
                    SettingsHost(
                        open = open,
                        onClose = {
                            closes++
                            open = false
                        },
                        settings = remember { FakeSettingsRepository() },
                        extensions = remember { FakeExtensionManager(AdBlockerStatus.NotInstalled) },
                        cleaner =
                            remember {
                                BrowsingDataCleaner(
                                    FakeHistoryRepository(emptyList()),
                                    FakeSiteOverrideRepository(),
                                    FakeDownloadRepository(),
                                ) {}
                            },
                        about = AboutInfo("0.1.0", 1, ReleaseChannel.Dev, EngineInfo("GeckoView", "146.0")),
                        appIcons = remember { AppIcons(ReleaseChannel.Dev, FakeLauncherEntries(AppIcon.Dev)) },
                        onOpenLink = {},
                        tier = tier,
                        updatesContent = { Box(Modifier.fillMaxWidth().height(updatesHeight)) },
                        openPage = openPage,
                    )
                }
            }
        }
        compose.waitForIdle()
        played.clear()
    }

    private fun list() = compose.onNodeWithTag(SETTINGS_LIST_TAG)

    private fun titleTop() =
        compose
            .onNodeWithTag(SETTINGS_PAGE_TITLE_TAG)
            .fetchSemanticsNode()
            .positionInRoot.y

    private fun dockTop() =
        compose
            .onNodeWithTag(SETTINGS_DOCK_TAG)
            .fetchSemanticsNode()
            .positionInRoot.y

    /** Drags by [dy] dp in small steps and holds still at the end, or in a few quick ones to [fling]. */
    private fun TouchInjectionScope.drag(
        dy: Float,
        fling: Boolean = false,
        lift: Boolean = true,
        // In the middle of the screen: the list is as long as its page.
        from: Offset = Offset(centerX, 400.dp.toPx()),
    ) {
        down(from)
        val steps = if (fling) FLING_STEPS else STEPS
        repeat(steps) { moveBy(Offset(0f, dy.dp.toPx() / steps)) }
        if (!fling) repeat(10) { move(delayMillis = 20) }
        if (lift) up()
    }

    private fun pull(
        dy: Float,
        fling: Boolean = false,
        lift: Boolean = true,
    ) {
        compose.onNodeWithTag(SETTINGS_TAG).performTouchInput { drag(dy, fling, lift) }
        if (compose.mainClock.autoAdvance) compose.waitForIdle()
    }

    private fun assertClosed() {
        compose.waitForIdle()
        compose.onNodeWithTag(SETTINGS_TAG).assertDoesNotExist()
        assertEquals("told once", 1, closes)
    }

    private fun assertOpenAt(rest: Float) {
        compose.waitForIdle()
        compose.onNodeWithTag(SETTINGS_TAG).assertIsDisplayed()
        assertEquals("back in its place", rest, titleTop(), 1f)
        assertEquals(0, closes)
    }

    private fun assertPage(page: SettingsPage) {
        compose.waitForIdle()
        compose.onNodeWithTag(SETTINGS_PAGE_TITLE_TAG).assertTextEquals(compose.activity.getString(page.label))
    }

    /** Swipes up through the page and on at its end, each swipe soon after the last, then lets it rest. */
    private fun scrollToEnd() {
        compose.mainClock.autoAdvance = false
        repeat(8) {
            pull(-400f, fling = true)
            compose.mainClock.advanceTimeBy(200)
        }
        compose.mainClock.autoAdvance = true
        compose.mainClock.advanceTimeBy(REST)
        compose.waitForIdle()
        assertEquals("scrolling there closed nothing", 0, closes)
        assertTrue("nor said it would", played.isEmpty())
    }

    @Test
    fun pullingDownFromTheTopClosesSettings() {
        show()
        pull(180f)
        assertClosed()
        assertEquals("one tick, at the threshold", listOf(HapticFeedbackType.GestureThresholdActivate), played)
    }

    @Test
    fun pullingUpFromTheBottomClosesSettings() {
        show()
        scrollToEnd()
        pull(-180f)
        assertClosed()
        assertEquals(listOf(HapticFeedbackType.GestureThresholdActivate), played)
    }

    @Test
    fun aPageThatFitsIsPulledEitherWay() {
        updatesHeight = 100.dp
        show()
        pull(-180f)
        assertClosed()
        open = true
        compose.waitForIdle()
        pull(180f)
        compose.waitForIdle()
        compose.onNodeWithTag(SETTINGS_TAG).assertDoesNotExist()
        assertEquals(2, closes)
    }

    @Test
    fun aShortPullHoldsBackLeavesTheDockAndSpringsBack() {
        updatesHeight = 100.dp
        show()
        val rest = titleTop()
        val dock = dockTop()
        for (dy in listOf(90f, -90f)) {
            pull(dy, lift = false)
            val moved = (titleTop() - rest) / compose.density.density
            assertTrue("goes with the finger: $moved", if (dy > 0f) moved > 30f else moved < -20f)
            assertTrue("less than the finger: $moved", kotlin.math.abs(moved) < 80f)
            assertEquals("the dock stays", dock, dockTop(), 0.5f)
            compose.onNodeWithTag(SETTINGS_TAG).performTouchInput { up() }
            assertOpenAt(rest)
        }
        assertTrue("no tick short of the threshold", played.isEmpty())
    }

    @Test
    fun aFlickClosesShortOfTheThreshold() {
        show()
        pull(95f, fling = true)
        assertClosed()
        assertEquals(listOf(HapticFeedbackType.GestureThresholdActivate), played)
    }

    @Test
    fun aPullTheFingerTakesBackIsCalledOff() {
        show()
        val rest = titleTop()
        compose.onNodeWithTag(SETTINGS_TAG).performTouchInput {
            drag(180f, lift = false)
            repeat(STEPS) { moveBy(Offset(0f, -100.dp.toPx() / STEPS)) }
            repeat(10) { move(delayMillis = 20) }
            up()
        }
        assertOpenAt(rest)
    }

    @Test
    fun aGestureTheSystemTakesIsCalledOff() {
        show()
        val rest = titleTop()
        compose.onNodeWithTag(SETTINGS_TAG).performTouchInput {
            drag(180f, lift = false)
            cancel()
        }
        assertOpenAt(rest)
    }

    @Test
    fun aSecondFingerCallsItOff() {
        show()
        val rest = titleTop()
        compose.onNodeWithTag(SETTINGS_TAG).performTouchInput {
            drag(180f, lift = false)
            down(1, Offset(60.dp.toPx(), 600.dp.toPx()))
        }
        assertOpenAt(rest)
        // And what is left of the first one's gesture pulls nothing.
        compose.onNodeWithTag(SETTINGS_TAG).performTouchInput {
            up(1)
            repeat(STEPS) { moveBy(0, Offset(0f, 10.dp.toPx())) }
            repeat(10) { move(delayMillis = 20) }
            up(0)
        }
        assertOpenAt(rest)
    }

    @Test
    fun aGestureThatStartsMidPageOnlyScrolls() {
        show()
        val rest = titleTop()
        pull(-300f)
        compose.mainClock.advanceTimeBy(REST)
        // Back to the top and well past it.
        pull(700f)
        assertOpenAt(rest)
    }

    @Test
    fun flingingToTheEndClosesNothing() {
        updatesHeight = 1_200.dp
        show()
        scrollToEnd()
        compose.onNodeWithTag(SETTINGS_TAG).assertIsDisplayed()
        // Rested, the same swipe is a pull.
        pull(-300f, fling = true)
        assertClosed()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun aQuickSwipeOnSlowFramesIsStillAQuickOne() {
        updatesHeight = 1_200.dp
        show()
        compose.mainClock.autoAdvance = false
        repeat(8) {
            compose.onNodeWithTag(SETTINGS_TAG).performTouchInput {
                val from = Offset(centerX, 600.dp.toPx())
                val step = Offset(0f, -15.dp.toPx())
                down(from)
                // Three frames of 100 ms, each with what the screen felt in between.
                repeat(3) { frame ->
                    val before = from + step * (frame * SAMPLES).toFloat()
                    updatePointerTo(0, before + step * SAMPLES.toFloat())
                    moveWithHistory(
                        relativeHistoricalTimes = List(SAMPLES - 1) { (it + 1 - SAMPLES) * 10L },
                        historicalCoordinates = List(SAMPLES - 1) { before + step * (it + 1).toFloat() },
                        delayMillis = SAMPLES * 10L,
                    )
                }
                up()
            }
            compose.mainClock.advanceTimeBy(180)
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(0, closes)
        assertTrue(played.isEmpty())
    }

    @Test
    fun aQuickSwipeThatSlowsDownAtTheEndCloses() {
        updatesHeight = 1_200.dp
        show()
        compose.mainClock.autoAdvance = false
        repeat(4) {
            pull(-400f, fling = true)
            compose.mainClock.advanceTimeBy(200)
        }
        pull(-180f)
        compose.mainClock.autoAdvance = true
        assertClosed()
        assertEquals(listOf(HapticFeedbackType.GestureThresholdActivate), played)
    }

    @Test
    fun aPageThatGrowsUnderAPullKeepsIt() {
        updatesHeight = 100.dp
        show()
        pull(-180f, lift = false)
        updatesHeight = 2_000.dp
        compose.waitForIdle()
        compose.onNodeWithTag(SETTINGS_TAG).performTouchInput { up() }
        assertClosed()
    }

    private fun leavesInOneMotion(dy: Float) {
        updatesHeight = 100.dp
        show()
        val dock = dockTop()
        compose.mainClock.autoAdvance = false
        pull(dy)
        assertEquals("closed as the finger lifts", 1, closes)
        val tops = mutableListOf<Float>()
        while (compose.onAllNodesWithTag(SETTINGS_TAG).fetchSemanticsNodes().isNotEmpty()) {
            assertTrue("gone within two seconds", tops.size < 125)
            tops += titleTop() * if (dy > 0f) 1 else -1
            assertEquals("the dock stays for the bar", dock, dockTop(), 0.5f)
            compose.mainClock.advanceTimeByFrame()
        }
        assertEquals("never turns back", tops.sorted(), tops)
        // Down, into the dock; up, off the screen.
        if (dy > 0f) {
            assertTrue("in the dock: ${tops.last()}", tops.last() > dock * 0.9f)
        } else {
            assertTrue("over the top: ${tops.last()}", tops.last() > dock * 0.8f)
        }
        assertEquals(1, closes)
    }

    @Test
    fun pulledDownItGoesIntoTheDock() = leavesInOneMotion(180f)

    @Test
    fun pulledUpItLeavesOverTheTop() = leavesInOneMotion(-180f)

    @Test
    fun openedAgainOnItsWayOutItComesBack() {
        show()
        val rest = titleTop()
        compose.mainClock.autoAdvance = false
        pull(180f)
        repeat(4) { compose.mainClock.advanceTimeByFrame() }
        open = true
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(rest, titleTop(), 1f)
        compose.onNodeWithTag(SETTINGS_TAG).assertIsDisplayed()
    }

    @Test
    fun withReducedMotionNothingMovesButItStillCloses() {
        show(reducedMotion = true)
        val rest = titleTop()
        pull(180f, lift = false)
        assertEquals(rest, titleTop(), 0.5f)
        assertEquals(listOf(HapticFeedbackType.GestureThresholdActivate), played)
        compose.onNodeWithTag(SETTINGS_TAG).performTouchInput { up() }
        assertClosed()
    }

    // Pages opened from another

    @Test
    fun aPageOpenedFromAnotherGoesBackToIt() {
        show(SettingsPage.ToolbarEditor)
        val dock = dockTop()
        pull(180f, lift = false)
        assertEquals("only the page gives way", dock, dockTop(), 0.5f)
        compose.onNodeWithTag(SETTINGS_TAG).performTouchInput { up() }
        assertPage(SettingsPage.Toolbar)
        assertEquals(0, closes)

        pull(180f)
        assertClosed()
    }

    @Test
    fun aHeldToolbarButtonIsDraggedInsteadOfThePage() {
        show(SettingsPage.ToolbarEditor)
        val tile = compose.onNodeWithTag(barEditorTileTag(BarAction.Tabs)).performScrollTo()
        compose.mainClock.advanceTimeBy(REST)
        val rest = titleTop()
        val at =
            tile
                .fetchSemanticsNode()
                .boundsInRoot
                .let { Offset(it.center.x, it.top + 24f) }
        compose.onNodeWithTag(SETTINGS_TAG).performTouchInput {
            down(at)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            // Short of the screen's end, where a held button scrolls the page.
            repeat(10) { moveBy(Offset(0f, 10.dp.toPx())) }
            repeat(10) { move(delayMillis = 20) }
        }
        compose.waitForIdle()
        assertEquals(rest, titleTop(), 1f)
        compose.onNodeWithTag(SETTINGS_TAG).performTouchInput { up() }
        assertPage(SettingsPage.ToolbarEditor)
    }

    // What keeps it from being pulled

    @Test
    fun theUnfoldedScreenHasNoSwipe() {
        tier = LayoutTier.Expanded
        show()
        val rest = titleTop()
        pull(250f)
        assertOpenAt(rest)
        pull(250f, fling = true)
        assertOpenAt(rest)
    }

    @Test
    fun aFoldEndsAPullAtOnce() {
        show()
        val rest = titleTop()
        pull(180f, lift = false)
        tier = LayoutTier.Expanded
        compose.waitForIdle()
        compose.onNodeWithTag(SETTINGS_TAG).performTouchInput { up() }
        tier = LayoutTier.Compact
        assertOpenAt(rest)
    }

    @Test
    fun theOpenPickerKeepsThePageInPlace() {
        show()
        val rest = titleTop()
        compose.onNodeWithTag(SETTINGS_PAGE_SELECTOR_TAG).performClick()
        compose.waitForIdle()
        // Above the picker, on what of the page still shows.
        compose.onNodeWithTag(SETTINGS_TAG).performTouchInput { drag(180f, from = Offset(centerX, 60.dp.toPx())) }
        assertOpenAt(rest)
    }

    @Test
    fun thePickerOpenedByAnotherFingerCallsItOff() {
        show()
        val rest = titleTop()
        pull(180f, lift = false)
        val selector =
            compose
                .onNodeWithTag(SETTINGS_PAGE_SELECTOR_TAG)
                .fetchSemanticsNode()
                .boundsInRoot.center
        compose.onNodeWithTag(SETTINGS_TAG).performTouchInput {
            down(1, selector)
            up(1)
        }
        compose.waitForIdle()
        compose.onNodeWithTag(SETTINGS_PICKER_TAG).assertIsDisplayed()
        compose.onNodeWithTag(SETTINGS_TAG).performTouchInput { up(0) }
        assertOpenAt(rest)
    }

    @Test
    fun theDockIsNotAPlaceToPullFrom() {
        show()
        val rest = titleTop()
        compose.onNodeWithTag(SETTINGS_DOCK_TAG).performTouchInput { drag(-180f, from = center) }
        assertOpenAt(rest)
        compose.onNodeWithTag(SETTINGS_PAGE_SELECTOR_TAG).performTouchInput { longClick() }
        compose.onNodeWithTag(SETTINGS_PICKER_TAG).assertIsDisplayed()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun aMouseWheelNeverPulls() {
        show()
        val rest = titleTop()
        list().performMouseInput {
            moveTo(Offset(centerX, 400.dp.toPx()))
            press()
            repeat(20) { scroll(-5f, ScrollWheel.Vertical) }
            release()
        }
        assertOpenAt(rest)
    }

    @Test
    fun exploringByTouchNeverPulls() {
        show()
        val rest = titleTop()
        shadowOf(compose.activity.getSystemService(AccessibilityManager::class.java)).setTouchExplorationEnabled(true)
        pull(250f)
        assertOpenAt(rest)
    }

    private companion object {
        const val STEPS = 20
        const val FLING_STEPS = 5

        /** To a slow frame. */
        const val SAMPLES = 10

        /** Longer than a page takes to count as resting. */
        const val REST = 1_000L
    }
}
