package org.iloni.fetch.ui.bar

import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.iloni.fetch.core.design.FetchHaptics
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchTheme
import kotlin.math.abs
import kotlin.math.sign

/** What a swipe on the pill asks for (spec: The bar, Gestures). */
enum class PillSwipe { None, PreviousTab, NextTab, TabSwitcher }

/** The way a drag on the pill went once it passed the touch slop; it keeps that way until released. */
enum class PillDragAxis {
    Horizontal,
    Up,

    /** Downward: nothing on the pill, so the drag is left alone. */
    None,
    ;

    companion object {
        /** A drag counts as horizontal only when it moved more sideways than up or down. */
        fun of(drag: Offset): PillDragAxis =
            when {
                abs(drag.x) > abs(drag.y) -> Horizontal
                drag.y < 0f -> Up
                else -> None
            }
    }
}

/** How far and how fast a swipe on the pill must go, in pixels and pixels per second. */
data class PillSwipePolicy(
    /** Sideways distance that switches tabs on release. */
    val tabDistance: Float,
    /** Upward distance that opens the tab switcher on release. */
    val switcherDistance: Float,
    /** A flick this fast commits a shorter swipe... */
    val flingVelocity: Float,
    /** ...as long as it travelled at least this far, so a jittery tap is never a swipe. */
    val flingMinDistance: Float,
    /** How far the pill may follow a drag that leads nowhere (the end of the tabs, or up). */
    val stretch: Float,
) {
    companion object {
        fun of(density: Density): PillSwipePolicy =
            with(density) {
                PillSwipePolicy(
                    tabDistance = 72.dp.toPx(),
                    switcherDistance = 48.dp.toPx(),
                    flingVelocity = 900.dp.toPx(),
                    flingMinDistance = 16.dp.toPx(),
                    stretch = 28.dp.toPx(),
                )
            }
    }
}

/**
 * Which tab a sideways [drag] moves to: dragging the pill toward the start (left in a
 * left-to-right layout) brings in the next tab, as turning a page does.
 */
private fun towardNext(
    dragX: Float,
    layoutDirection: LayoutDirection,
): Boolean = if (layoutDirection == LayoutDirection.Rtl) dragX > 0f else dragX < 0f

/**
 * What releasing a drag of [drag] pixels on [axis], moving at [velocity] pixels per second,
 * asks for. With zero velocity it says whether the drag has gone far enough to commit, which
 * is when the pill gives its haptic tick. A swipe toward a tab that does not exist does nothing.
 */
fun resolvePillSwipe(
    axis: PillDragAxis,
    drag: Offset,
    policy: PillSwipePolicy,
    hasPrevious: Boolean,
    hasNext: Boolean,
    layoutDirection: LayoutDirection = LayoutDirection.Ltr,
    velocity: Offset = Offset.Zero,
): PillSwipe =
    when (axis) {
        PillDragAxis.Horizontal -> {
            val flung =
                abs(drag.x) >= policy.flingMinDistance &&
                    abs(velocity.x) >= policy.flingVelocity &&
                    sign(velocity.x) == sign(drag.x)
            val next = towardNext(drag.x, layoutDirection)
            when {
                abs(drag.x) < policy.tabDistance && !flung -> PillSwipe.None
                next && hasNext -> PillSwipe.NextTab
                !next && hasPrevious -> PillSwipe.PreviousTab
                else -> PillSwipe.None
            }
        }

        PillDragAxis.Up -> {
            val lift = -drag.y
            val flung = lift >= policy.flingMinDistance && -velocity.y >= policy.flingVelocity
            if (lift >= policy.switcherDistance || flung) PillSwipe.TabSwitcher else PillSwipe.None
        }

        PillDragAxis.None -> {
            PillSwipe.None
        }
    }

/**
 * Where the pill is drawn while dragged [drag] pixels on [axis]. Sideways toward a tab it
 * follows the finger; toward the end of the tabs, and upward, it stretches with resistance
 * and never further than [PillSwipePolicy.stretch], so it feels held rather than stuck.
 */
fun pillDragOffset(
    axis: PillDragAxis,
    drag: Offset,
    policy: PillSwipePolicy,
    hasPrevious: Boolean,
    hasNext: Boolean,
    layoutDirection: LayoutDirection = LayoutDirection.Ltr,
): Offset =
    when (axis) {
        PillDragAxis.Horizontal -> {
            val next = towardNext(drag.x, layoutDirection)
            val open = if (next) hasNext else hasPrevious
            Offset(if (open) drag.x else rubberBand(drag.x, policy.stretch), 0f)
        }

        PillDragAxis.Up -> {
            Offset(0f, rubberBand(drag.y.coerceAtMost(0f), policy.stretch))
        }

        PillDragAxis.None -> {
            Offset.Zero
        }
    }

/** Moves with the pill's sideways swipes as they happen: the page area, which slides between tabs. */
interface PillSwipeFollower {
    /**
     * The pill is held [offsetX] pixels to the side of its place: with the finger toward a tab,
     * resisting toward the end of the tabs ([pillDragOffset]).
     */
    fun onDrag(offsetX: Float)

    /**
     * The drag that [onDrag] followed is over, the finger moving at [velocityX] pixels per second:
     * [swipe] says which tab it goes to, before that tab is selected, or [PillSwipe.None].
     */
    fun onRelease(
        swipe: PillSwipe,
        velocityX: Float,
    )
}

/** Resistance that grows with distance and approaches [limit]. */
internal fun rubberBand(
    distance: Float,
    limit: Float,
): Float {
    if (limit <= 0f || distance == 0f) return 0f
    val magnitude = abs(distance)
    return sign(distance) * limit * (1f - 1f / (magnitude * RUBBER_BAND / limit + 1f))
}

private const val RUBBER_BAND = 0.55f

/**
 * Swipes on the pill: sideways to the adjacent tab, up to the tab switcher; the Expanded
 * tier's tab strip takes the same swipe up. The pill follows the finger ([offsetX],
 * [offsetY]), ticks once as the swipe passes the point where releasing
 * commits, and settles on the bar spring. Only a drag past the touch slop is taken, and it then
 * consumes its moves, so the address, the tab count and the menu still get their taps, and a
 * swipe that starts on one of them cancels its tap instead of firing it.
 */
@Stable
internal class PillSwipeState(
    private val scope: CoroutineScope,
    private val policy: PillSwipePolicy,
    private val layoutDirection: LayoutDirection,
    private val haptics: FetchHaptics,
    private val motion: FetchMotion,
    private val hasPrevious: State<Boolean>,
    private val hasNext: State<Boolean>,
    /** Whether sideways swipes are taken; when not, sideways drags are left alone. */
    private val sideways: State<Boolean>,
    private val onSwipe: State<(PillSwipe) -> Unit>,
    private val follower: State<PillSwipeFollower?>,
) {
    var offsetX by mutableFloatStateOf(0f)
        private set
    var offsetY by mutableFloatStateOf(0f)
        private set

    private var settling: Job? = null

    /**
     * Must run on an element the drag does not move (before the [offsetX] translation in the
     * modifier chain), or the finger's positions would shrink as the pill follows them.
     *
     * On [PointerEventPass.Main] the element's children see each move first, which suits the
     * pill, whose controls only tap. On [PointerEventPass.Initial] the drag is claimed before
     * the children see it, so a scrolling child (the tab strip's list) never takes a swipe the
     * element has locked onto, and its taps are cancelled; a drag the element does not take is
     * left to the children whole.
     */
    suspend fun PointerInputScope.detect(pass: PointerEventPass = PointerEventPass.Main) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = pass)
            val (dragStart, axis, travelled) = awaitSwipeSlop(down, pass) ?: return@awaitEachGesture
            settling?.cancel()
            var total = travelled
            var result = PillSwipe.None
            var followed = follower.value.takeIf { axis == PillDragAxis.Horizontal }
            try {
                val velocity = VelocityTracker()
                velocity.addPosition(down.uptimeMillis, down.position)
                velocity.addPosition(dragStart.uptimeMillis, down.position + total)

                fun outcome(withVelocity: Offset = Offset.Zero) =
                    resolvePillSwipe(
                        axis,
                        total,
                        policy,
                        hasPrevious.value,
                        hasNext.value,
                        layoutDirection,
                        withVelocity,
                    )

                fun follow() {
                    val offset = pillDragOffset(axis, total, policy, hasPrevious.value, hasNext.value, layoutDirection)
                    offsetX = offset.x
                    offsetY = offset.y
                    followed?.onDrag(offset.x)
                }

                var armed = outcome() != PillSwipe.None
                if (armed) tick(axis)
                follow()
                val released =
                    followDrag(dragStart.id, pass) { change ->
                        total += change.positionChange()
                        change.consume()
                        velocity.addPosition(change.uptimeMillis, down.position + total)
                        val nowArmed = outcome() != PillSwipe.None
                        if (nowArmed && !armed) tick(axis)
                        armed = nowArmed
                        follow()
                    }
                val fling = velocity.calculateVelocity().let { Offset(it.x, it.y) }
                result = if (released) outcome(fling) else PillSwipe.None
                // A flick that never reached the distance still gets its tick.
                if (result != PillSwipe.None && !armed) tick(axis)
                followed?.onRelease(result, fling.x)
                followed = null
                if (result != PillSwipe.None) onSwipe.value(result)
            } finally {
                followed?.onRelease(PillSwipe.None, velocityX = 0f)
                // Also when the gesture is cut short (the bar hides mid-drag), so the pill never
                // stays where the finger left it. A new tab's pill comes in from the side the
                // swipe came from.
                val switchedTab = result == PillSwipe.NextTab || result == PillSwipe.PreviousTab
                settle(fromX = if (switchedTab) -sign(total.x) * policy.tabDistance * ENTRY_FRACTION else offsetX)
            }
        }
    }

    /**
     * Waits for the drag that began at [down] to pass the touch slop a way this element takes,
     * and returns the move that passed it, consumed, with the way it went and how far it has
     * come; null when the fingers lift first or another handler takes the drag.
     *
     * On [PointerEventPass.Main] a drag that passes the slop a way the element does not take
     * is measured afresh from there, so one that wanders before going up still opens the
     * switcher. On [PointerEventPass.Initial] the element shares the drag with a scrolling
     * child, so a drag that first goes another way is the child's for the whole gesture.
     */
    private suspend fun AwaitPointerEventScope.awaitSwipeSlop(
        down: PointerInputChange,
        pass: PointerEventPass,
    ): SwipeStart? {
        val slop = viewConfiguration.touchSlop
        val firstWayOnly = pass == PointerEventPass.Initial
        var pointer = down.id
        var total = Offset.Zero
        var sinceReset = Offset.Zero
        while (true) {
            val event = awaitPointerEvent(pass)
            val change = event.changes.firstOrNull { it.id == pointer } ?: return null
            if (change.isConsumed) return null
            if (change.changedToUpIgnoreConsumed()) {
                // Another finger still down carries the drag on.
                pointer = event.changes.firstOrNull { it.pressed }?.id ?: return null
                continue
            }
            val delta = change.positionChange()
            total += delta
            sinceReset += delta
            if (sinceReset.getDistance() >= slop) {
                val way = PillDragAxis.of(total)
                val taken = way == PillDragAxis.Up || (way == PillDragAxis.Horizontal && sideways.value)
                if (taken) {
                    change.consume()
                    return SwipeStart(change, way, total)
                }
                if (firstWayOnly) return null
                sinceReset = Offset.Zero
            }
            // A move an ancestor takes after the children have seen it cancels the swipe too.
            if (pass == PointerEventPass.Main) {
                awaitPointerEvent(PointerEventPass.Final)
                if (change.isConsumed) return null
            }
        }
    }

    /**
     * Calls [onDrag] for each move of the drag led by [pointer] on [pass], passing the lead to
     * another finger when it lifts, until the last finger lifts (true) or another handler or the
     * system (its back gesture) takes the drag first (false).
     */
    private suspend fun AwaitPointerEventScope.followDrag(
        pointer: PointerId,
        pass: PointerEventPass,
        onDrag: (PointerInputChange) -> Unit,
    ): Boolean {
        var lead = pointer
        while (true) {
            val event = awaitPointerEvent(pass)
            val change = event.changes.firstOrNull { it.id == lead } ?: return false
            if (change.changedToUpIgnoreConsumed()) {
                // A cancelled gesture arrives as fingers lifting, already consumed.
                if (change.isConsumed) return false
                lead = event.changes.firstOrNull { it.pressed }?.id ?: return true
                continue
            }
            if (change.isConsumed) return false
            if (change.positionChange() != Offset.Zero) onDrag(change)
        }
    }

    private fun settle(fromX: Float) {
        settling?.cancel()
        offsetX = fromX
        val fromY = offsetY
        settling =
            scope.launch {
                launch { animate(fromY, 0f, animationSpec = motion.bar()) { value, _ -> offsetY = value } }
                animate(fromX, 0f, animationSpec = motion.bar()) { value, _ -> offsetX = value }
            }
    }

    private fun tick(axis: PillDragAxis) {
        when (axis) {
            PillDragAxis.Horizontal -> haptics.tabSwitch()
            PillDragAxis.Up -> haptics.pillSnap()
            PillDragAxis.None -> Unit
        }
    }
}

/**
 * [PillSwipeState] for the pill, reading the latest tab neighbors, whether [sideways] swipes
 * are on, the callback at each swipe, and the [follower] that moves with sideways ones.
 */
@Composable
internal fun rememberPillSwipeState(
    hasPrevious: Boolean,
    hasNext: Boolean,
    sideways: Boolean,
    follower: PillSwipeFollower? = null,
    onSwipe: (PillSwipe) -> Unit,
): PillSwipeState {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val haptics = FetchTheme.haptics
    val motion = FetchTheme.motion
    val previous = rememberUpdatedState(hasPrevious)
    val next = rememberUpdatedState(hasNext)
    val horizontal = rememberUpdatedState(sideways)
    val swipe = rememberUpdatedState(onSwipe)
    val following = rememberUpdatedState(follower)
    return remember(scope, density, layoutDirection, haptics, motion) {
        PillSwipeState(
            scope,
            PillSwipePolicy.of(density),
            layoutDirection,
            haptics,
            motion,
            previous,
            next,
            horizontal,
            swipe,
            following,
        )
    }
}

/** Detects [state]'s swipes on this element while [enabled], on [pass] (see [PillSwipeState.detect]). */
internal fun Modifier.pillSwipes(
    state: PillSwipeState,
    enabled: Boolean,
    pass: PointerEventPass = PointerEventPass.Main,
): Modifier = if (enabled) pointerInput(state, pass) { with(state) { detect(pass) } } else this

/** The move that took a swipe past the touch slop, the way it went and how far it had come. */
private data class SwipeStart(
    val change: PointerInputChange,
    val axis: PillDragAxis,
    val travelled: Offset,
)

/** How far to the side the new tab's pill starts, as a share of the switch distance. */
private const val ENTRY_FRACTION = 0.6f
