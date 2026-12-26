package org.iloni.fetch.ui.browser

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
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

/** Dragging a page into the tab switcher as the browser wires it: the bar's swipe in, the haptic and the opening out. */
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
                        )
                }
            }
        }
        compose.waitForIdle()
    }

    /** A finger comes down on the bar and goes [dp] up. False if the page was not to be had. */
    private fun drag(dp: Int): Boolean =
        compose.runOnIdle {
            val px = with(compose.density) { dp.dp.toPx() }
            now += 1_000
            pull.onStart(from = Offset(100f, 100f), downMillis = now).also {
                for (step in 1..10) {
                    now += 50
                    pull.onDrag(Offset(0f, -px * step / 10), now)
                }
            }
        }

    private fun lift() = compose.runOnIdle { pull.onEnd(released = true, timeMillis = now) }

    @Test
    fun aDragStartsOnceTellsWhenItIsFarEnoughAndOpens() {
        show()
        drag(dp = 200)
        assertEquals(listOf(HapticFeedbackType.GestureThresholdActivate), played)
        assertEquals(1, started)
        assertEquals(0, opened)
        lift()
        assertEquals(1, opened)
    }

    @Test
    fun whileItIsOffNoPageIsTakenAndOneUnderWayGoesBack() {
        show()
        drag(dp = 200)
        enabled = false
        compose.waitForIdle()
        assertFalse(state.isHeld)
        compose.runOnIdle { state.finish() }
        enabled = true
        compose.runOnIdle { pull.onDrag(Offset(0f, -500f), now + 50) }
        assertFalse("the finger has not lifted", state.isHeld)
        lift()
        assertEquals(0, opened)

        enabled = false
        assertFalse(drag(dp = 200))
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
            drag(dp = 200)
            assertTrue(state.isHeld)
            end()
            compose.waitForIdle()
            assertFalse(why, state.isHeld)
            assertTrue(why, state.isDropped)
            compose.runOnUiThread { state.finish() }
            compose.runOnUiThread { pull.onEnd(released = true, timeMillis = now) }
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
