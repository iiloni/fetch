package org.iloni.fetch.ui.bar

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.DraggableState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.iloni.fetch.core.design.FetchHaptics
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.window.FloatingWindow
import kotlin.math.abs
import kotlin.math.sign

/** A swipe to either side that sends a pill over the bar away: past a point, or flicked. Otherwise the pill springs back. */
@Stable
internal class PillSweep(
    private val scope: CoroutineScope,
    private val far: Float,
    private val fast: Float,
) {
    private val offset = Animatable(0f)
    private var aimed = false
    internal var motion: FetchMotion? = null
    internal var haptics: FetchHaptics? = null
    internal var onAway: () -> Unit = {}

    /** Which way it was swiped off, to go on that way; 0 while it was not. */
    var swept by mutableFloatStateOf(0f)
        private set

    private val drag =
        DraggableState { by ->
            val at = offset.value + by
            val aims = abs(at) > far
            if (aims && !aimed) haptics?.pillSnap()
            aimed = aims
            scope.launch { offset.snapTo(at) }
        }

    val modifier: Modifier =
        Modifier
            // It can be swiped from the very edge of the screen, where that is otherwise Back.
            .systemGestureExclusion()
            .draggable(
                state = drag,
                orientation = Orientation.Horizontal,
                onDragStarted = { aimed = false },
                onDragStopped = { velocity ->
                    val at = offset.value
                    val onward = velocity * at >= 0f
                    val flicked = abs(velocity) > fast && at != 0f
                    if (onward && (abs(at) > far || flicked)) {
                        if (!aimed) haptics?.pillSnap()
                        swept = at.sign
                        onAway()
                    } else {
                        motion?.let { offset.animateTo(0f, it.quick(), velocity) }
                    }
                },
            )

    /** Back where it belongs, for another time. */
    suspend fun reset() {
        swept = 0f
        offset.snapTo(0f)
    }

    /** How far aside the pill is, [width] wide and [away] from 0 to 1 on its way out. */
    fun aside(
        width: Float,
        away: Float,
        reducedMotion: Boolean,
    ): Float = offset.value + if (reducedMotion) 0f else swept * away * width

    /** How much of it is in sight: it fades as it is swiped. */
    fun sight(): Float {
        val swiped = if (swept != 0f) 0f else (abs(offset.value) / far / SWIPE_FADE_REACH).coerceIn(0f, 1f)
        return 1f - swiped * SWIPE_FADE
    }
}

@Composable
internal fun rememberPillSweep(onAway: () -> Unit): PillSweep {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val sweep =
        remember(density) {
            with(density) {
                PillSweep(scope, FloatingWindow.DISMISS_DISTANCE.toPx(), FloatingWindow.DISMISS_VELOCITY.toPx())
            }
        }
    val motion = FetchTheme.motion
    val haptics = FetchTheme.haptics
    SideEffect {
        sweep.motion = motion
        sweep.haptics = haptics
        sweep.onAway = onAway
    }
    return sweep
}

/** How much of it fades as it is swiped, over this many times the way that closes it. */
private const val SWIPE_FADE = 0.5f
private const val SWIPE_FADE_REACH = 2f
