package org.iloni.fetch.core.design

import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset

/**
 * A menu or popover on its way in from the control that opened it, open, or on its way out
 * ([rememberFetchPopover]). Compose it while it [isPresent], with [fetchPopover] on its surface.
 */
@Stable
class FetchPopover internal constructor(
    private val transition: Transition<Boolean>,
    grown: State<Float>,
    opacity: State<Float>,
    private val moves: State<Boolean>,
    back: State<() -> Float>,
) {
    private val spring by grown
    private val opacity by opacity
    private val back by back

    /**
     * 0 where it comes out of its anchor, 1 at rest; the spring takes it a little past 1, and a
     * Back gesture back toward 0. Public for a surface that its anchor itself grows into, rather
     * than one that scales up beside it.
     */
    val grown: Float get() = spring * (1f - back())

    /** Whether it is open or opening. False as soon as it is dismissed, while it still fades. */
    val isOpen: Boolean get() = transition.targetState

    /** Whether there is anything to compose: open, or still on its way out. */
    val isPresent: Boolean get() = transition.currentState || transition.targetState

    /** Held halfway by a finger, a faded menu would mix the page's text with its own: it moves instead. */
    internal val alpha: Float
        get() = opacity.coerceIn(0f, 1f) * if (moves.value) 1f else 1f - BACK_FADE * back()

    internal val scale: Float
        get() = if (moves.value) FetchMotion.MENU_SCALE + (1f - FetchMotion.MENU_SCALE) * grown else 1f

    /** How far below its place it is, as a share of [RISE]. */
    internal val drop: Float get() = if (moves.value) 1f - grown else 0f
}

/**
 * Follows [open] with the motion every anchored menu shares: in on [FetchMotion.menu], out on
 * [FetchMotion.quick], fading on the latter both ways. With reduced motion it only fades. One
 * that starts out open (restored with its screen) is simply there.
 *
 * [back] is how far a Back gesture has taken it, from 0 to 1, read while drawing: that far back to its
 * anchor, or with reduced motion a little faded. Held as the gesture goes through, it leaves from there.
 */
@Composable
fun rememberFetchPopover(
    open: Boolean,
    back: () -> Float = { 0f },
): FetchPopover {
    val motion = FetchTheme.motion
    val transition = updateTransition(open, label = "popover")
    val grown =
        transition.animateFloat(
            transitionSpec = { if (targetState) motion.menu(FetchMotion.FRACTION_THRESHOLD) else motion.quick() },
            label = "popoverGrown",
        ) { if (it) 1f else 0f }
    val opacity =
        transition.animateFloat(transitionSpec = { motion.quick() }, label = "popoverOpacity") { if (it) 1f else 0f }
    val moves = rememberUpdatedState(!motion.reducedMotion)
    val latestBack = rememberUpdatedState(back)
    return remember(transition, grown, opacity, moves) {
        FetchPopover(transition, grown, opacity, moves, latestBack)
    }
}

/**
 * Grows a popover's surface out of [origin], the point of it nearest the control that opened
 * it, as fractions of its size, while it rises into place and fades in; and back. [origin] is
 * read as the layer is placed, so it can come from the popover's own layout.
 *
 * Goes before the glass. The layer it draws in is larger than the surface by the reach of the
 * glass's shadow: a layer that fades is composited in a buffer of its own size, which would cut
 * the shadow off at the surface's edge until the fade ended. The surface's size and place in its
 * parent are unaffected.
 */
fun Modifier.fetchPopover(
    popover: FetchPopover,
    origin: () -> TransformOrigin,
): Modifier =
    this
        .shadowRoom()
        .graphicsLayer {
            alpha = popover.alpha
            scaleX = popover.scale
            scaleY = popover.scale
            translationY = popover.drop * RISE.toPx()
            val reach = SHADOW_REACH.roundToPx()
            val at = origin()
            transformOrigin =
                TransformOrigin(
                    outset(at.pivotFractionX, size.width, reach),
                    outset(at.pivotFractionY, size.height, reach),
                )
        }.padding(SHADOW_REACH)

/**
 * Fades glass with its shadow whole, as [fetchPopover] does: in a layer larger than the surface, which
 * keeps its own size and place in its parent. Goes before the glass. [alpha] is read while drawing.
 */
fun Modifier.fetchGlassFade(alpha: () -> Float): Modifier =
    shadowRoom()
        .graphicsLayer { this.alpha = alpha() }
        .padding(SHADOW_REACH)

/** Room for a glass's shadow around it, for the layer after this to have it inside: [SHADOW_REACH] of padding goes after that. */
private fun Modifier.shadowRoom(): Modifier =
    layout { measurable, constraints ->
        val reach = SHADOW_REACH.roundToPx()
        val placeable = measurable.measure(constraints.offset(reach * 2, reach * 2))
        layout(
            (placeable.width - reach * 2).coerceAtLeast(0),
            (placeable.height - reach * 2).coerceAtLeast(0),
        ) { placeable.place(-reach, -reach) }
    }

/** A [fraction] of the surface as one of its layer, [layer] wide with [reach] on either side. */
private fun outset(
    fraction: Float,
    layer: Float,
    reach: Int,
): Float = if (layer > 0f) (reach + fraction * (layer - reach * 2)) / layer else fraction

/** How much of it a whole Back gesture fades with reduced motion, short of going through. */
private const val BACK_FADE = 0.2f

/** How far a popover rises from its anchor as it opens. */
private val RISE = 8.dp

/** Past the end of thick glass's shadow: its blur, less its spread, plus its offset, and a little. */
private val SHADOW_REACH = 56.dp
