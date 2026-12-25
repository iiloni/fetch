package org.iloni.fetch.ui.window

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.VectorConverter
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.iloni.fetch.core.design.FetchMotion

/** How a floating window looks at one moment. */
@Immutable
internal data class FloatingPose(
    /** Where it is drawn, in the pixels of what holds it. */
    val bounds: Rect,
    val alpha: Float,
    /** How much it is there, from 0 to 1: how far what is under it is dimmed. */
    val presence: Float,
    val controlsAlpha: Float,
    /** How far its controls are from their place. */
    val controlsShift: Offset,
)

/**
 * A window that floats over the page: it grows out of [origin], what opened it, follows a finger that drags it
 * away or a [back] gesture, and shrinks back into [origin] when dismissed ([leave]), or opens to fill a place
 * of its own ([fill]). What is in it is laid out once, for its place at [rest], and only ever drawn elsewhere.
 *
 * With reduced motion it only fades, though it still stays under a finger. [startsOpen] has it there from the
 * first frame, as after an activity was recreated.
 */
@Stable
internal class FloatingWindow(
    private val scope: CoroutineScope,
    private val back: () -> Float,
    startsOpen: Boolean = false,
) {
    /** Where it comes to rest. */
    var rest by mutableStateOf(Rect.Zero)

    /** What it grows out of; without one it only comes a little closer as it fades in. */
    var origin by mutableStateOf<Rect?>(null)

    var motion by mutableStateOf(FetchMotion())

    private val opened = Animatable(if (startsOpen) 1f else 0f)

    /** Where the finger, or what is left of a drag called off, has it. */
    private var dragged by mutableStateOf(Offset.Zero)
    private var grabbed by mutableStateOf(Offset.Zero)

    /** How far off it already was when the finger took hold. */
    private var heldFrom = Offset.Zero
    private var springingBack: Job? = null

    private class Exit(
        val from: FloatingPose,
        to: Rect,
        /** It fills [to] rather than going back there. */
        val fills: Boolean,
        /** It goes into something the user sees, solid until it is nearly there. */
        val lands: Boolean,
        val progress: Animatable<Float, AnimationVector1D> = Animatable(0f),
    ) {
        var to by mutableStateOf(to)
    }

    private var exit by mutableStateOf<Exit?>(null)

    /** How opaque the window is once it fills its place, on its way to showing what is under it. */
    private val filled = Animatable(1f)

    /** Whether it is on its way out, or in its place there. */
    val isLeaving: Boolean get() = exit != null

    val isFilling: Boolean get() = exit?.fills == true

    /** How far it is from its place at rest to the one it [fills][fill]. */
    val fillFraction: Float
        get() = exit?.takeIf { it.fills && it.to != it.from.bounds && !motion.reducedMotion }?.progress?.value ?: 0f

    /** Likewise, as time goes: also for one that stays where it is and only fades. For what comes in along with it. */
    val fillProgress: Float get() = exit?.takeIf { it.fills }?.progress?.value ?: 0f

    /** Whether it is in its place, with nothing moving it. */
    val isAtRest: Boolean
        get() = exit == null && opened.value == 1f && !opened.isRunning && dragged == Offset.Zero && back() == 0f

    /** Read it while drawing: it changes with every frame and every move of a finger. */
    val pose: FloatingPose
        get() {
            val exit = exit ?: return openPose()
            val progress = exit.progress.value
            val from = exit.from
            val still = motion.reducedMotion
            return FloatingPose(
                bounds = if (still || exit.to == from.bounds) from.bounds else lerp(from.bounds, exit.to, progress),
                alpha =
                    when {
                        exit.fills -> from.alpha * filled.value
                        exit.lands && !still -> from.alpha * ((1f - progress) / FADE_OUT).coerceIn(0f, 1f)
                        else -> from.alpha * (1f - progress).coerceIn(0f, 1f)
                    },
                presence = from.presence * (1f - progress).coerceIn(0f, 1f),
                controlsAlpha = from.controlsAlpha * (1f - progress * CONTROLS_PACE).coerceIn(0f, 1f),
                controlsShift = from.controlsShift,
            )
        }

    private fun openPose(): FloatingPose {
        val open = opened.value
        val shown = open.coerceIn(0f, 1f)
        val back = back()
        val far = (dragged.getDistance() / FAR_SHARE / rest.minDimension.coerceAtLeast(1f)).coerceIn(0f, 1f)
        val held = held(back, far)
        val origin = origin
        val still = motion.reducedMotion
        return FloatingPose(
            bounds =
                when {
                    still -> held
                    origin == null -> held.scaled(NEAR_SCALE + (1f - NEAR_SCALE) * open, held.center)
                    else -> lerp(origin, held, open)
                },
            alpha =
                when {
                    still -> shown * (1f - BACK_FADE * back)
                    origin == null -> shown
                    else -> (shown / FADE_IN).coerceAtMost(1f)
                },
            presence = shown * (1f - BACK_LIGHT * back) * (1f - DRAG_LIGHT * far),
            controlsAlpha =
                ((shown - CONTROLS_FROM) / (1f - CONTROLS_FROM)).coerceIn(0f, 1f) *
                    (1f - BACK_LIGHT * back) * (1f - DRAG_LIGHT * far),
            controlsShift = dragged,
        )
    }

    /** Its place at rest, as far off as a Back gesture and a finger have it. */
    private fun held(
        back: Float,
        far: Float,
    ): Rect {
        var bounds = rest
        if (!motion.reducedMotion && back > 0f) {
            val toward = (origin?.center ?: rest.bottomCenter) - rest.center
            bounds = bounds.scaled(1f - BACK_SHRINK * back, rest.center).translate(toward * (BACK_LEAN * back))
        }
        if (dragged == Offset.Zero) return bounds
        val scale = if (motion.reducedMotion) 1f else 1f - DRAG_SHRINK * far
        return bounds.scaled(scale, grabbed).translate(dragged)
    }

    /** Comes out of what opened it. */
    suspend fun open() {
        if (opened.value == 1f) return
        opened.animateTo(
            1f,
            if (motion.reducedMotion) motion.quick() else motion.bar(FetchMotion.FRACTION_THRESHOLD),
        )
    }

    /** A finger takes hold of it [at] a point of what holds it. */
    fun grab(at: Offset) {
        springingBack?.cancel()
        // Taken again on its way back, it goes on from where it is.
        if (dragged == Offset.Zero) grabbed = at
        heldFrom = dragged
    }

    /** The finger is [by] from where it took hold. */
    fun dragTo(by: Offset) {
        if (exit == null) dragged = heldFrom + by
    }

    /**
     * The finger lets go at [velocity] pixels per second. True if that dismisses the window, which then stays
     * where it is until it [leaves][leave]; otherwise it springs back.
     */
    fun release(
        velocity: Offset,
        density: Density,
    ): Boolean {
        val far = with(density) { DISMISS_DISTANCE.toPx() }
        val fast = with(density) { DISMISS_VELOCITY.toPx() }
        // A flick back toward its place is a change of mind, however fast.
        val onward = velocity.x * dragged.x + velocity.y * dragged.y >= 0f
        if (onward && (dragged.getDistance() > far || (dragged != Offset.Zero && velocity.getDistance() > fast))) {
            return true
        }
        springBack()
        return false
    }

    fun springBack() {
        springingBack?.cancel()
        if (dragged == Offset.Zero) return
        val from = Animatable(dragged, Offset.VectorConverter)
        springingBack = scope.launch { from.animateTo(Offset.Zero, motion.quick()) { dragged = value } }
    }

    /** Goes back into what it came out of, from wherever it is, and returns once it is out of sight. */
    suspend fun leave() {
        val origin = origin
        val from = pose
        start(Exit(from, origin ?: from.bounds.scaled(NEAR_SCALE, from.bounds.center), false, lands = origin != null))
        exit?.progress?.animateTo(
            1f,
            if (motion.reducedMotion || origin == null) motion.quick() else motion.pane(LEFT_THRESHOLD),
        )
    }

    /**
     * Opens to [place] from wherever it is, or stays there without one; [finishFilling] does the rest. Has effect at once, so what is
     * drawn for it can be there in the same frame. [atOnce] puts it there without a way.
     */
    fun fill(
        place: Rect?,
        atOnce: Boolean = false,
    ) {
        val from = pose
        start(Exit(from, place ?: from.bounds, true, lands = true, Animatable(if (atOnce) 1f else 0f)))
    }

    /** The place it opens to has become [place], as in a fold: it goes on to that from where it is. */
    fun refill(place: Rect) {
        exit?.takeIf { it.fills && it.to != it.from.bounds }?.to = place
    }

    /** With reduced motion it stays where it is: it goes by fading alone. */
    suspend fun finishFilling() {
        val progress = exit?.takeIf { it.fills }?.progress ?: return
        if (progress.value < 1f) progress.animateTo(1f, if (motion.reducedMotion) motion.quick() else motion.zoom())
    }

    /** Lets what is under it show through, once that has taken its place. */
    suspend fun fadeOut() {
        filled.animateTo(0f, motion.quick())
    }

    private fun start(exit: Exit) {
        springingBack?.cancel()
        this.exit = exit
    }

    internal companion object {
        /** How far it has to be dragged to go, or how fast (per second). */
        val DISMISS_DISTANCE = 56.dp
        val DISMISS_VELOCITY = 900.dp

        /** A window with nothing to come out of is this much smaller as it comes in. */
        const val NEAR_SCALE = 0.94f

        /** It is solid by here on its way out of its origin, and starts to fade this far from it. */
        const val FADE_IN = 0.15f
        const val FADE_OUT = 0.35f

        /** Its controls come in once it has room for them, and go ahead of it. */
        const val CONTROLS_FROM = 0.4f
        const val CONTROLS_PACE = 3f

        /** What a whole Back gesture does to it, short of going through. */
        const val BACK_SHRINK = 0.14f
        const val BACK_LEAN = 0.08f
        const val BACK_FADE = 0.2f
        const val BACK_LIGHT = 0.3f

        /** What a drag does to it, over this share of its shorter side. */
        const val FAR_SHARE = 0.8f
        const val DRAG_SHRINK = 0.2f
        const val DRAG_LIGHT = 0.5f

        /** Where its way out counts as over: it has long faded. */
        const val LEFT_THRESHOLD = 0.01f
    }
}

/** This rect at [scale] about [pivot]. */
internal fun Rect.scaled(
    scale: Float,
    pivot: Offset,
): Rect =
    Rect(
        left = pivot.x + (left - pivot.x) * scale,
        top = pivot.y + (top - pivot.y) * scale,
        right = pivot.x + (right - pivot.x) * scale,
        bottom = pivot.y + (bottom - pivot.y) * scale,
    )

/**
 * Draws the content of a [window], laid out for its place at rest, where it is now: as wide as it is there and
 * cut to its height and to corners of [radius], from its top on.
 */
internal fun GraphicsLayerScope.drawFloating(
    window: FloatingWindow,
    radius: Dp,
) {
    val pose = window.pose
    val scale = (pose.bounds.width / size.width.coerceAtLeast(1f)).coerceAtLeast(MIN_SCALE)
    alpha = pose.alpha
    transformOrigin = TransformOrigin(0f, 0f)
    scaleX = scale
    scaleY = scale
    translationX = pose.bounds.left - window.rest.left
    translationY = pose.bounds.top - window.rest.top
    clip = true
    val height = pose.bounds.height / scale
    shape = BoundsShape(Rect(0f, 0f, size.width, height), minOf(radius.toPx() / scale, height / 2))
}

/** Something at no size at all has no inverse, for touches to be found in it. */
private const val MIN_SCALE = 0.01f

/** A rounded rect at [bounds] of whatever it shapes. */
internal class BoundsShape(
    private val bounds: Rect,
    private val radius: Float,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline = Outline.Rounded(RoundRect(bounds, CornerRadius(radius)))
}
