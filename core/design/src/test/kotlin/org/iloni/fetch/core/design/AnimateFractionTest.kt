package org.iloni.fetch.core.design

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * [animateFractionAsState] lands a fraction without a visible jump, where Compose's default
 * threshold on the same spring stops 1% short and jumps the rest in one frame.
 */
@RunWith(AndroidJUnit4::class)
class AnimateFractionTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun aFractionLandsWithinAboutAPixelAcrossALargeScreen() {
        val motion = FetchMotion()
        var target by mutableFloatStateOf(0f)
        lateinit var fraction: State<Float>
        lateinit var default: State<Float>
        compose.setContent {
            // Critically damped, so neither can end its travel at the crossing of an overshoot.
            fraction = animateFractionAsState(target, motion.pane, label = "fraction")
            default = animateFloatAsState(target, motion.pane(), label = "default")
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread {
            target = 1f
            Snapshot.sendApplyNotifications()
        }

        val travelPx = 2_000f
        val jumps = lastJumps(fraction, default)
        assertTrue("the fraction ends with a ${jumps.first * travelPx} px jump", jumps.first * travelPx < 1.5f)
        assertTrue(
            "Compose's default threshold jumps ${jumps.second * travelPx} px",
            jumps.second * travelPx > 5f,
        )
    }

    /** Each animation's last step onto its target, frame by frame at 120 Hz. */
    private fun lastJumps(vararg states: State<Float>): Pair<Float, Float> {
        val last = FloatArray(states.size)
        val jump = FloatArray(states.size)
        repeat(FRAMES) {
            compose.mainClock.advanceTimeBy(FRAME_MS)
            states.forEachIndexed { i, state ->
                val value = state.value
                if (value == 1f && last[i] != 1f) jump[i] = 1f - last[i]
                last[i] = value
            }
        }
        states.forEach { assertTrue("settled at ${it.value}", it.value == 1f) }
        return jump[0] to jump[1]
    }

    private companion object {
        const val FRAME_MS = 8L
        const val FRAMES = 240
    }
}
