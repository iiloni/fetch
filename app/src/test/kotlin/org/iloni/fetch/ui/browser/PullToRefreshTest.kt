package org.iloni.fetch.ui.browser

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.core.design.FetchHaptics
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.LocalFetchHaptics
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.ui.browser.PullRefreshState.Companion.HOLD_MILLIS
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Pull-to-refresh as the browser wires it: the engine's pull in, haptics and reloads out. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class PullToRefreshTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)
    private lateinit var pull: PullToRefresh
    private var editing by mutableStateOf(false)

    private val played = mutableListOf<HapticFeedbackType>()
    private val haptics =
        FetchHaptics(
            object : HapticFeedback {
                override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                    played += hapticFeedbackType
                }
            },
        )

    @After
    fun stopController() {
        scope.cancel()
    }

    private fun show(
        url: String? = "https://example.com/",
        reducedMotion: Boolean = false,
    ) {
        controller.openSession()
        if (url != null) {
            engine.session.loadUrl(url)
            engine.session.finishLoading(title = "Example")
        }
        compose.setContent {
            FetchTheme(reducedMotion = reducedMotion) {
                CompositionLocalProvider(LocalFetchHaptics provides haptics) {
                    val session by controller.session.collectAsStateWithLifecycle()
                    val page by session.collectState()
                    pull =
                        rememberPullToRefresh(
                            page = session,
                            enabled = !editing && !page.isBlank,
                            isLoading = page.isLoading,
                            onRefresh = { bypassCache -> controller.reload(bypassCache) },
                        )
                    Box(Modifier.fillMaxSize()) {
                        PullRefreshIndicator(pull.state, Modifier.align(Alignment.TopCenter))
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    /** Returns whether the pull has the finger to itself. */
    private fun pullTo(fingerDp: Int): Boolean {
        val px = with(compose.density) { fingerDp.dp.toPx() }
        var isClaimed = false
        compose.runOnUiThread { isClaimed = pull.onPull(px) }
        frames(2)
        return isClaimed
    }

    private fun release(lifted: Boolean = true) {
        compose.runOnUiThread { pull.onPullEnd(released = lifted) }
        frames(2)
    }

    private fun hold(millis: Long = HOLD_MILLIS + 100) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(millis)
        compose.waitForIdle()
    }

    /** Lets state written outside the composition reach it, which only the main looper does. */
    private fun frames(count: Int) =
        repeat(count) {
            compose.waitForIdle()
            compose.mainClock.advanceTimeByFrame()
        }

    private fun assertReloads(
        all: Int,
        hard: Int,
    ) {
        assertEquals("reloads", all, engine.session.reloads)
        assertEquals("hard reloads", hard, engine.session.hardReloads)
    }

    @Test
    fun aPullReleasedPastTheThresholdReloadsFromTheCache() {
        show()
        compose.onNodeWithTag(PULL_INDICATOR_TAG).assertDoesNotExist()
        pullTo(ARMED)
        compose.onNodeWithTag(PULL_INDICATOR_TAG).assertIsDisplayed()
        compose.onNodeWithContentDescription("Refresh").assertExists()
        compose.onNodeWithText(HARD_LABEL).assertDoesNotExist()
        assertEquals(listOf(ARM_HAPTIC), played)

        release()
        assertReloads(all = 1, hard = 0)
        assertTrue(pull.state.isRefreshing)
        compose.runOnUiThread { engine.session.finishLoading(title = "Example") }
        hold(SETTLED)
        assertFalse(pull.state.isRefreshing)
        compose.onNodeWithTag(PULL_INDICATOR_TAG).assertDoesNotExist()
    }

    @Test
    fun aHeldPullSaysItWillHardRefreshAndBypassesTheCache() {
        show()
        pullTo(ARMED)
        // The finger rests: nothing more arrives from the engine.
        hold(HOLD_MILLIS / 2)
        assertEquals(PullRelease.Refresh, pull.state.release)
        assertTrue(pull.state.holdProgress in 0.3f..0.7f)
        compose.onNodeWithText(HARD_LABEL).assertDoesNotExist()

        hold()
        assertEquals(listOf(ARM_HAPTIC, HOLD_HAPTIC), played)
        compose.onNodeWithText(HARD_LABEL).assertIsDisplayed()
        assertReloads(all = 0, hard = 0)

        hold(SETTLED)
        assertEquals("told once", listOf(ARM_HAPTIC, HOLD_HAPTIC), played)
        release()
        assertReloads(all = 1, hard = 1)
        hold(SETTLED)
        compose.onNodeWithText(HARD_LABEL).assertDoesNotExist()
        compose.onNodeWithTag(PULL_INDICATOR_TAG).assertIsDisplayed()
    }

    @Test
    fun withReducedMotionTheLabelIsThereAtOnce() {
        show(reducedMotion = true)
        val indicator = {
            compose
                .onNodeWithTag(PULL_INDICATOR_TAG)
                .fetchSemanticsNode()
                .size.width
        }
        pullTo(ARMED)
        val disc = indicator()
        while (pull.state.release != PullRelease.HardRefresh) frames(1)
        frames(2)
        compose.onNodeWithText(HARD_LABEL).assertIsDisplayed()
        val pill = indicator()
        assertTrue("$pill is wider than $disc", pill > disc)
        hold(SETTLED)
        assertEquals("no morph", pill, indicator())
        assertEquals(listOf(ARM_HAPTIC, HOLD_HAPTIC), played)
    }

    @Test
    fun pullingBackUpDropsTheHardRefresh() {
        show()
        pullTo(ARMED)
        hold()
        pullTo(SHORT)
        hold(SETTLED)
        compose.onNodeWithText(HARD_LABEL).assertDoesNotExist()
        compose.onNodeWithContentDescription("Refresh").assertExists()
        release()
        assertReloads(all = 0, hard = 0)

        // Down again it is an ordinary refresh until it has been held anew.
        pullTo(SHORT)
        pullTo(ARMED)
        release()
        assertReloads(all = 1, hard = 0)
    }

    @Test
    fun aPullHasTheFingerToItselfFromItsStart() {
        show()
        assertTrue("well short of the threshold", pullTo(1))
        assertTrue(pullTo(ARMED))
        assertTrue("back where it started", pullTo(0))
        release()
        assertReloads(all = 0, hard = 0)
    }

    @Test
    fun aGestureThatIsNoPullStaysThePages() {
        show()
        compose.runOnUiThread { editing = true }
        frames(2)
        assertFalse("nothing can be pulled", pullTo(ARMED))
        compose.runOnUiThread { editing = false }
        frames(2)
        assertFalse("nor by the same finger later", pullTo(ARMED))
        release()
        assertTrue("the next one can", pullTo(ARMED))
    }

    @Test
    fun aCancelledHoldReloadsNothing() {
        show()
        pullTo(ARMED)
        hold()
        release(lifted = false)
        hold(SETTLED)
        assertReloads(all = 0, hard = 0)
        compose.onNodeWithTag(PULL_INDICATOR_TAG).assertDoesNotExist()
    }

    @Test
    fun aBlankPageCannotBePulled() {
        show(url = null)
        pullTo(ARMED)
        hold()
        compose.onNodeWithTag(PULL_INDICATOR_TAG).assertDoesNotExist()
        release()
        assertReloads(all = 0, hard = 0)
        assertEquals(emptyList<HapticFeedbackType>(), played)
    }

    @Test
    fun editingLetsGoOfAPullUnderWay() {
        show()
        pullTo(ARMED)
        compose.runOnUiThread { editing = true }
        frames(2)
        assertFalse(pull.state.isPulling)
        compose.runOnUiThread { editing = false }
        frames(2)
        // The finger is still down: it has to lift first.
        pullTo(ARMED)
        hold()
        release()
        assertReloads(all = 0, hard = 0)
        assertEquals(listOf(ARM_HAPTIC), played)
    }

    @Test
    fun aPageStillLoadingCanBeHardRefreshed() {
        show()
        pullTo(ARMED)
        release()
        hold(SETTLED)
        assertTrue("still loading", pull.state.isRefreshing)

        pullTo(ARMED)
        compose.onNodeWithContentDescription("Refresh").assertExists()
        hold()
        compose.onNodeWithText(HARD_LABEL).assertIsDisplayed()
        release()
        assertReloads(all = 2, hard = 1)
    }

    @Test
    fun aRefreshStaysWithItsTab() {
        show()
        pullTo(ARMED)
        release()
        assertTrue(pull.state.isRefreshing)
        compose.runOnUiThread {
            controller.openTab(isPrivate = false)
            controller.openSession()
        }
        frames(4)
        assertFalse(pull.state.isRefreshing)
    }

    private companion object {
        const val HARD_LABEL = "Hard refresh"

        /** The finger's way in dp: the indicator goes half as far, and arms at 72. */
        const val ARMED = 170
        const val SHORT = 100
        const val SETTLED = 2_000L

        val ARM_HAPTIC = HapticFeedbackType.GestureThresholdActivate
        val HOLD_HAPTIC = HapticFeedbackType.LongPress
    }
}
