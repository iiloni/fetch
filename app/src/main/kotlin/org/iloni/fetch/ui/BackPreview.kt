package org.iloni.fetch.ui

import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchTheme

/**
 * How far Android's predictive Back gesture has taken one surface toward leaving, which the surface
 * draws ([progress]). A gesture that is called off springs back to 0. One that goes through leaves
 * [progress] where the finger had it, so the surface's own exit goes on from there.
 */
@Stable
class BackPreview internal constructor(
    private val scope: CoroutineScope,
) {
    private enum class Phase { Resting, Following, Committed }

    private var phase by mutableStateOf(Phase.Resting)

    /** Where the finger has it. */
    private var held by mutableFloatStateOf(0f)

    /** What is left of the last gesture, which a new one takes over from without a jump. */
    private var left by mutableFloatStateOf(0f)
    private var settling: Job? = null

    internal var motion = FetchMotion()

    /** 0 at rest, up to 1 at the end of the gesture. Read it while drawing: it follows the finger. */
    val progress: Float get() = maxOf(held, left)

    /** Which way the finger goes: 1 to the right, from the left edge, -1 to the left, 0 from no edge. */
    var direction by mutableFloatStateOf(0f)
        private set

    /** A gesture has it: on its way, or gone through while the surface is still to leave. */
    val isEngaged: Boolean get() = phase != Phase.Resting

    internal fun follow(event: BackEventCompat) {
        phase = Phase.Following
        direction =
            when (event.swipeEdge) {
                BackEventCompat.EDGE_LEFT -> 1f
                BackEventCompat.EDGE_RIGHT -> -1f
                else -> 0f
            }
        held = BackEasing.transform(event.progress.coerceIn(0f, 1f))
    }

    /**
     * Another drag that goes back or forward has it, such as a swipe on the bar's pill, [progress] of
     * the way toward [direction]. Its owner has it [settle] once it is over.
     */
    internal fun follow(
        progress: Float,
        direction: Float,
    ) {
        phase = Phase.Following
        this.direction = direction
        held = progress.coerceIn(0f, 1f)
    }

    /** The gesture went through. Back without a gesture (a button) has nothing to hold on to. */
    internal fun commit() {
        if (phase != Phase.Following) return
        settling?.cancel()
        left = progress
        held = 0f
        phase = Phase.Committed
    }

    /** The gesture was called off, or its surface is no longer the one Back is for. */
    internal fun release() {
        if (phase == Phase.Following) settle()
    }

    /** Springs back into place, from wherever it is. */
    internal fun settle() {
        settling?.cancel()
        left = progress
        held = 0f
        phase = Phase.Resting
        if (left == 0f) return
        settling =
            scope.launch {
                animate(left, 0f, animationSpec = motion.quick(FetchMotion.FRACTION_THRESHOLD)) { value, _ ->
                    left = value
                }
            }
    }

    /** At rest at once, for the surface's next time. */
    internal fun reset() {
        settling?.cancel()
        held = 0f
        left = 0f
        phase = Phase.Resting
    }
}

@Composable
internal fun rememberBackPreview(): BackPreview {
    val scope = rememberCoroutineScope()
    val motion = FetchTheme.motion
    val preview = remember(scope) { BackPreview(scope) }
    SideEffect { preview.motion = motion }
    return preview
}

/** What Back would do now: the surface it previews on, and what happens once it goes through. */
@Stable
internal class BackStep(
    val preview: BackPreview,
    val onBack: () -> Unit,
)

/**
 * Takes Back while there is a [step], leaving it to whoever is next, or to Android, without one. The
 * step's preview follows the gesture. If another surface takes the step's place meanwhile, the
 * gesture ends in nothing, rather than in something it did not show.
 */
@Composable
internal fun BackStepHandler(step: BackStep?) {
    val latest by rememberUpdatedState(step)
    val preview = step?.preview
    if (preview != null) DisposableEffect(preview) { onDispose { preview.release() } }
    PredictiveBackHandler(enabled = step != null) { events ->
        val started = latest?.preview
        try {
            events.collect { event -> if (latest?.preview === started) started?.follow(event) }
        } catch (cancelled: CancellationException) {
            started?.release()
            throw cancelled
        }
        val now = latest
        if (now != null && now.preview === started) {
            now.preview.commit()
            now.onBack()
        }
    }
}

/**
 * Keeps [preview] in step with its surface; compose it as long as the surface is there. Opened again
 * on its way out, the surface springs back into place, and once gone it is ready for the next time.
 */
@Composable
internal fun BackPreviewSurface(
    preview: BackPreview,
    open: Boolean,
) {
    LaunchedEffect(preview, open) { if (open) preview.settle() }
    DisposableEffect(preview) { onDispose { preview.reset() } }
}

/**
 * A sheet drawing back toward the edge it came from as [back] goes on: the bottom one, or with [side] the left
 * (-1) or right (1) one. It stays as solid as it
 * is: held there, a faded one would mix the page's text with its own. With reduced motion it fades a
 * little instead of moving. For a layer as large as the screen, so the fade never cuts the
 * sheet's shadow; [alpha] is what the layer has otherwise.
 */
internal fun GraphicsLayerScope.drawSheetBack(
    back: BackPreview,
    motion: FetchMotion,
    alpha: Float = 1f,
    side: Float = 0f,
) {
    val progress = back.progress
    this.alpha = alpha
    if (motion.reducedMotion) {
        this.alpha *= 1f - SHEET_FADE * progress
        return
    }
    val scale = 1f - SHEET_SHRINK * progress
    scaleX = scale
    scaleY = scale
    transformOrigin = if (side == 0f) TransformOrigin(0.5f, 1f) else TransformOrigin((side + 1f) / 2, 0.5f)
    val drop = SHEET_DROP.toPx() * progress
    if (side == 0f) translationY = drop else translationX = drop * side
}

/** Material's curve for back previews: they answer the finger's first move and then hold back. */
private val BackEasing = CubicBezierEasing(0.1f, 0.1f, 0f, 1f)

private const val SHEET_SHRINK = 0.08f
private const val SHEET_FADE = 0.2f
private val SHEET_DROP = 24.dp
