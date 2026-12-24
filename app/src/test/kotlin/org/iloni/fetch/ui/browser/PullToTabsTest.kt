package org.iloni.fetch.ui.browser

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.core.design.FetchHaptics
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.LocalFetchHaptics
import org.iloni.fetch.core.engine.PagePull
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.ui.tabs.SwitcherPull
import org.iloni.fetch.ui.tabs.rememberSwitcherPull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Pulling a page into the tab switcher as the browser wires it: the engine's pull in, the haptic and the opening out. */
@RunWith(AndroidJUnit4::class)
class PullToTabsTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller = testBrowserController(engine, scope)
    private var enabled by mutableStateOf(true)
    private var layout by mutableStateOf("folded")
    private var isBlank by mutableStateOf(false)
    private var now = 10_000L
    private var started = 0
    private var opened = 0
    private val played = mutableListOf<HapticFeedbackType>()
    private lateinit var state: SwitcherPull
    private lateinit var pull: PullToTabs

    @After
    fun stopController() {
        scope.cancel()
    }

    private fun show() {
        controller.openSession().loadUrl("https://example.com/")
        engine.session.finishLoading(title = "Example")
        val haptics =
            FetchHaptics(
                object : HapticFeedback {
                    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                        played += hapticFeedbackType
                    }
                },
            )
        compose.setContent {
            FetchTheme {
                CompositionLocalProvider(LocalFetchHaptics provides haptics) {
                    val session by controller.session.collectAsState()
                    state = rememberSwitcherPull()
                    pull =
                        rememberPullToTabs(
                            state = state,
                            session = session,
                            layout = layout,
                            isBlank = isBlank,
                            enabled = enabled,
                            onStart = { started++ },
                            onOpen = { opened++ },
                            now = { now },
                        )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun drag(
        dp: Int,
        millis: Long,
    ) = compose.runOnIdle {
        val px = with(compose.density) { dp.dp.toPx() }
        for (step in 1..10) {
            now += millis / 10
            pull.onPull(PagePull(down = px * step / 10, timeMillis = now))
        }
    }

    private fun lift() = compose.runOnIdle { pull.onPullEnd(released = true) }

    @Test
    fun aPullStartsOnceTellsWhenItIsFarEnoughAndOpens() {
        show()
        drag(dp = 200, millis = 500)
        assertEquals(listOf(HapticFeedbackType.GestureThresholdActivate), played)
        assertEquals(1, started)
        assertEquals(0, opened)
        lift()
        assertEquals(1, opened)
    }

    @Test
    fun aFlickCountsOnlyOnceThePageHasRestedAtItsTop() {
        show()
        compose.runOnIdle { engine.session.scrollTo(300) }
        compose.runOnIdle { engine.session.scrollTo(0) }
        now += 100
        drag(dp = 250, millis = 100)
        lift()
        assertEquals("the last of the swipes to the top", 0, opened)
        assertTrue(played.isEmpty())
        compose.runOnIdle { state.finish() }

        // One after the other, each soon after the last but long after the page came to rest.
        repeat(4) {
            now += 300
            drag(dp = 250, millis = 100)
            lift()
            assertEquals("still the same swipes", 0, opened)
            compose.runOnIdle { state.finish() }
        }

        now += 1_000
        drag(dp = 100, millis = 60)
        // The app was busy when the finger lifted, which does not make it one that rested.
        now += 400
        lift()
        assertEquals(1, opened)
    }

    @Test
    fun whileItIsOffNothingIsPulledAndOneUnderWayGoesBack() {
        show()
        drag(dp = 200, millis = 500)
        enabled = false
        compose.waitForIdle()
        assertFalse(state.isHeld)
        compose.runOnIdle { state.finish() }
        enabled = true
        drag(dp = 250, millis = 500)
        assertFalse("the finger has not lifted", state.isHeld)
        lift()
        assertEquals(0, opened)

        enabled = false
        drag(dp = 200, millis = 500)
        assertFalse(state.isHeld)
        lift()
        assertEquals(0, opened)
        assertEquals(1, started)
    }

    @Test
    fun itEndsAtOnceWithAFoldAnotherPageOrAsTheAppIsLeft() {
        show()

        fun assertDropped(
            why: String,
            end: () -> Unit,
        ) {
            drag(dp = 200, millis = 500)
            assertTrue(state.isHeld)
            end()
            compose.waitForIdle()
            assertFalse(why, state.isHeld)
            assertTrue(why, state.isDropped)
            compose.runOnUiThread { state.finish() }
            compose.runOnUiThread { pull.onPullEnd(released = true) }
            assertEquals(why, 0, opened)
        }
        assertDropped("a fold") { layout = "unfolded" }
        assertDropped("another tab") {
            compose.runOnUiThread { controller.openTab("https://other.example/", isPrivate = false) }
        }
        assertDropped("the page goes blank") { isBlank = true }
        assertDropped("the app is left") {
            compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        }
    }
}
