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
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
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

/**
 * Which way a swipe on the pill went, once it is let go far enough (spec: The bar, Gestures). What
 * that does is the user's choice ([BarGestureActions]): [Previous] and [Next] are the tabs on either side,
 * or Back and Forward. [UpHold] is a swipe up that rests where letting go would commit; it counts while the
 * finger is still down.
 */
enum class PillSwipe { None, Previous, Next, Up, UpHold, Down }

/** What becomes of a drag that goes one way or the other. */
internal enum class PillDragUse {
    /** It is a swipe, which the pill or its follower goes along with. */
    Swipes,

    /** The gesture is off. Nothing comes of it, but it is no tap on what is under the finger either. */
    Ignored,

    /** Left to whatever is under the finger. */
    Left,
}

/** The way a drag on the pill went once it passed the touch slop; it keeps that way until released. */
enum class PillDragAxis {
    Horizontal,
    Up,
    Down,
    ;

    companion object {
        /** A drag counts as horizontal only when it moved more sideways than up or down. */
        fun of(drag: Offset): PillDragAxis =
            when {
                abs(drag.x) > abs(drag.y) -> Horizontal
                drag.y < 0f -> Up
                else -> Down
            }
    }
}

/** How far and how fast a swipe on the pill must go, in pixels and pixels per second. */
data class PillSwipePolicy(
    /** Sideways distance that commits on release. */
    val sideDistance: Float,
    /** Upward distance that commits on release. */
    val upDistance: Float,
    /** Downward distance that commits on release: less, as the screen soon ends below the bar. */
    val downDistance: Float,
    /** A flick this fast commits a shorter swipe... */
    val flingVelocity: Float,
    /** ...as long as it travelled at least this far, so a jittery tap is never a swipe. */
    val flingMinDistance: Float,
    /** How far the pill may follow a drag that leads nowhere (the end of the tabs or the history, up or down). */
    val stretch: Float,
    /**
     * How far a finger holding a swipe up may stray while it rests. More than the touch slop: a thumb
     * goes on creeping after a swipe, and would otherwise start the wait over until it is let go.
     */
    val restSlack: Float,
) {
    companion object {
        fun of(density: Density): PillSwipePolicy =
            with(density) {
                PillSwipePolicy(
                    sideDistance = 72.dp.toPx(),
                    upDistance = 48.dp.toPx(),
                    downDistance = 32.dp.toPx(),
                    flingVelocity = 900.dp.toPx(),
                    flingMinDistance = 16.dp.toPx(),
                    stretch = 28.dp.toPx(),
                    restSlack = 24.dp.toPx(),
                )
            }
    }
}

/**
 * Which way a sideways [drag] goes: dragging the pill toward the start (left in a left-to-right
 * layout) brings in the next tab, or goes forward, as turning a page does.
 */
private fun towardNext(
    dragX: Float,
    layoutDirection: LayoutDirection,
): Boolean = if (layoutDirection == LayoutDirection.Rtl) dragX > 0f else dragX < 0f

/**
 * What releasing a drag of [drag] pixels on [axis], moving at [velocity] pixels per second,
 * asks for. With zero velocity it says whether the drag has gone far enough to commit, which
 * is when the pill gives its haptic tick. A swipe toward where there is nothing does nothing.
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
                abs(drag.x) < policy.sideDistance && !flung -> PillSwipe.None
                next && hasNext -> PillSwipe.Next
                !next && hasPrevious -> PillSwipe.Previous
                else -> PillSwipe.None
            }
        }

        PillDragAxis.Up -> {
            val lift = -drag.y
            val flung = lift >= policy.flingMinDistance && -velocity.y >= policy.flingVelocity
            if (lift >= policy.upDistance || flung) PillSwipe.Up else PillSwipe.None
        }

        PillDragAxis.Down -> {
            val flung = drag.y >= policy.flingMinDistance && velocity.y >= policy.flingVelocity
            if (drag.y >= policy.downDistance || flung) PillSwipe.Down else PillSwipe.None
        }
    }

/**
 * How far a drag of [drag] pixels on [axis] pulls: the pill up or down, the pages and addresses
 * sideways. Toward a tab (or a page of the history) they follow the finger; where there is none, and up or down, they
 * stretch with resistance and never further than [PillSwipePolicy.stretch], so they feel held rather than stuck.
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

        PillDragAxis.Down -> {
            Offset(0f, rubberBand(drag.y.coerceAtLeast(0f), policy.stretch))
        }
    }

/** Moves with the sideways swipes on the pill as they happen: the pages, and the addresses with them. */
interface PillSwipeFollower {
    /**
     * The finger has pulled [offsetX] pixels to the side: all the way it went where there is
     * somewhere to go, resisting where there is not ([pillDragOffset]).
     */
    fun onDrag(offsetX: Float)

    /**
     * The drag that [onDrag] followed is over, the finger moving at [velocityX] pixels per second:
     * [swipe] says which way it goes, before it does, or [PillSwipe.None].
     */
    fun onRelease(
        swipe: PillSwipe,
        velocityX: Float,
    )
}

/**
 * Takes a swipe up on the pill or the tab strip over from where it turns up: the page that follows the finger into
 * the tab switcher. The pill then stays where it is, and nothing else comes of the swipe.
 */
interface SwipeUpFollower {
    /**
     * A finger that went down at [from], in the root's pixels, by [downMillis] swipes up. False leaves it an ordinary
     * swipe up, while there is nothing to follow it.
     */
    fun onStart(
        from: Offset,
        downMillis: Long,
    ): Boolean

    /** It has come [by] since it went down, sideways too, and may have gone back below where it did. */
    fun onDrag(
        by: Offset,
        timeMillis: Long,
    )

    /** It lifted if [released]; otherwise another finger came down, or the touch was taken away. */
    fun onEnd(
        released: Boolean,
        timeMillis: Long,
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
 * Swipes on the pill, sideways, up and down; the Expanded tier's tab strip takes the same ones up and down. With those it follows the finger
 * ([offsetY]) and settles on the bar spring, unless the [upFollower] takes the swipe up; swiped sideways, it stays put and has its [follower]
 * move. It ticks once as the swipe passes the point where releasing commits. Only a drag past the touch slop is taken, and it then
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
    private val sideways: State<PillDragUse>,
    private val upward: State<PillDragUse>,
    private val downward: State<PillDragUse>,
    /** Whether letting go of a swipe up does anything, and whether holding it does. */
    private val hasUp: State<Boolean>,
    private val hasUpHold: State<Boolean>,
    private val onSwipe: State<(PillSwipe) -> Unit>,
    private val follower: State<PillSwipeFollower?>,
    private val upFollower: State<SwipeUpFollower?>,
    /** Whether something on the element has the touch for itself, such as a tab lifted out of the strip. */
    private val yields: State<() -> Boolean>,
) {
    var offsetY by mutableFloatStateOf(0f)
        private set

    private var settling: Job? = null

    /** The element the swipes are on. Not state: only a touch asks. */
    internal var element: LayoutCoordinates? = null

    /**
     * Must run on an element the drag does not move (before the [offsetY] translation in the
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
            if (axis == PillDragAxis.Up && leadUp(down, dragStart, travelled, pass)) return@awaitEachGesture
            settling?.cancel()
            var total = travelled
            var end = DragEnd.Cancelled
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
                    ).takeUnless { it == PillSwipe.Up && !hasUp.value } ?: PillSwipe.None

                // Counted from the touch, as holding a button is, so the swipe adds nothing to the wait.
                val hold = viewConfiguration.longPressTimeoutMillis
                val rest = DragRest(policy.restSlack, restMillis = hold / 2, notBefore = down.uptimeMillis + hold)

                fun restAt(time: Long) =
                    rest.moved(
                        total,
                        time,
                        counts = axis == PillDragAxis.Up && hasUpHold.value && -total.y >= policy.upDistance,
                    )

                fun follow() {
                    val offset = pillDragOffset(axis, total, policy, hasPrevious.value, hasNext.value, layoutDirection)
                    offsetY = offset.y
                    followed?.onDrag(offset.x)
                }

                var armed = outcome() != PillSwipe.None
                if (armed) tick(axis)
                follow()
                restAt(dragStart.uptimeMillis)
                end =
                    followDrag(dragStart, pass, rest) { change ->
                        total += change.positionChange()
                        change.consume()
                        velocity.addPosition(change.uptimeMillis, down.position + total)
                        val nowArmed = outcome() != PillSwipe.None
                        if (nowArmed && !armed) tick(axis)
                        armed = nowArmed
                        follow()
                        restAt(change.uptimeMillis)
                    }
                val fling = velocity.calculateVelocity().let { Offset(it.x, it.y) }
                val result =
                    when (end) {
                        DragEnd.Released -> outcome(fling)
                        DragEnd.Held -> PillSwipe.UpHold
                        DragEnd.Cancelled -> PillSwipe.None
                    }
                if (end == DragEnd.Held) {
                    haptics.holdArm()
                } else if (result != PillSwipe.None && !armed) {
                    // A flick that never reached the distance still gets its tick.
                    tick(axis)
                }
                followed?.onRelease(result, fling.x)
                followed = null
                if (result != PillSwipe.None) onSwipe.value(result)
            } finally {
                followed?.onRelease(PillSwipe.None, velocityX = 0f)
                // Also when the gesture is cut short (the bar hides mid-drag), so the pill never
                // stays where the finger left it.
                settle()
            }
            // It has done its work: the rest of the touch is nobody else's.
            if (end == DragEnd.Held) consumeUntilUp(pass)
        }
    }

    /**
     * Has the [upFollower] go with the swipe up that [down] began and [start] made one, until the finger lifts,
     * another joins it or the touch is taken away. False if there is none to go with it now.
     */
    private suspend fun AwaitPointerEventScope.leadUp(
        down: PointerInputChange,
        start: PointerInputChange,
        travelled: Offset,
        pass: PointerEventPass,
    ): Boolean {
        val follower = upFollower.value ?: return false
        val from = element?.takeIf { it.isAttached }?.localToRoot(down.position) ?: return false
        if (!follower.onStart(from, down.uptimeMillis)) return false
        var by = travelled
        var now = start.uptimeMillis
        var released = false
        var joined = false
        try {
            follower.onDrag(by, now)
            while (true) {
                val event = awaitPointerEvent(pass)
                val change = event.changes.firstOrNull { it.id == start.id } ?: break
                now = change.uptimeMillis
                // The system's gesture and a cancelled touch come consumed.
                if (change.isConsumed) break
                if (change.changedToUpIgnoreConsumed()) {
                    released = true
                    break
                }
                joined = event.changes.count { it.pressed } > 1
                if (joined) {
                    // Nor is it for the button the other finger came down on.
                    event.changes.forEach { it.consume() }
                    break
                }
                by += change.positionChange()
                change.consume()
                follower.onDrag(by, now)
            }
        } finally {
            // Also when the gesture is cut short, by a fold or the bar going away.
            follower.onEnd(released, now)
        }
        // What is left of the touch is nobody else's.
        if (joined) consumeUntilUp(pass)
        return true
    }

    private suspend fun AwaitPointerEventScope.consumeUntilUp(pass: PointerEventPass) {
        do {
            val event = awaitPointerEvent(pass)
            event.changes.forEach { it.consume() }
        } while (event.changes.any { it.pressed })
    }

    /**
     * Waits for the drag that began at [down] to pass the touch slop a way this element takes,
     * and returns the move that passed it, consumed, with the way it went and how far it has
     * come; null when the fingers lift first or another handler takes the drag.
     *
     * On [PointerEventPass.Main] a drag that passes the slop a way the element does not take
     * is measured afresh from there, so one that wanders before going up is still a
     * swipe up. On [PointerEventPass.Initial] the element shares the drag with a scrolling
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
            if (change.isConsumed || yields.value()) return null
            if (change.changedToUpIgnoreConsumed()) {
                // Another finger still down carries the drag on.
                pointer = event.changes.firstOrNull { it.pressed }?.id ?: return null
                continue
            }
            // On [PointerEventPass.Initial] a button below that was held keeps the rest of the touch. Before
            // that a move a child takes says nothing: a list still gliding takes the first one there is.
            val childMayHaveIt =
                firstWayOnly && change.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis
            val delta = change.positionChange()
            total += delta
            sinceReset += delta
            if (sinceReset.getDistance() >= slop) {
                val way = PillDragAxis.of(total)
                val use =
                    when (way) {
                        PillDragAxis.Horizontal -> sideways.value
                        PillDragAxis.Up -> upward.value
                        PillDragAxis.Down -> downward.value
                    }
                if (use == PillDragUse.Swipes) {
                    // A finger so still until now that this is the first the button hears of the drag: it has
                    // its say before the swipe takes it.
                    if (childMayHaveIt) {
                        awaitPointerEvent(PointerEventPass.Final)
                        if (change.isConsumed) return null
                    }
                    change.consume()
                    return SwipeStart(change, way, total)
                }
                if (firstWayOnly) return null
                sinceReset = Offset.Zero
                if (use == PillDragUse.Ignored) {
                    // Ours by now, so there is no one else's claim on it to wait for.
                    change.consume()
                    continue
                }
            }
            // A move an ancestor takes after the children have seen it cancels the swipe too.
            if (pass == PointerEventPass.Main || childMayHaveIt) {
                awaitPointerEvent(PointerEventPass.Final)
                if (change.isConsumed) return null
            }
        }
    }

    /**
     * Calls [onDrag] for each move of the drag that [start] began on [pass], passing the lead to
     * another finger when it lifts, until the last finger lifts, the drag has come to [rest] for long
     * enough, or another handler or the system (its back gesture) takes it first.
     */
    private suspend fun AwaitPointerEventScope.followDrag(
        start: PointerInputChange,
        pass: PointerEventPass,
        rest: DragRest,
        onDrag: (PointerInputChange) -> Unit,
    ): DragEnd {
        var lead = start.id
        var now = start.uptimeMillis
        while (true) {
            val left = rest.left(now)
            val event =
                when {
                    left == null -> awaitPointerEvent(pass)
                    left <= 0 -> return DragEnd.Held
                    else -> withTimeoutOrNull(left) { awaitPointerEvent(pass) } ?: return DragEnd.Held
                }
            val change = event.changes.firstOrNull { it.id == lead } ?: return DragEnd.Cancelled
            now = change.uptimeMillis
            if (change.changedToUpIgnoreConsumed()) {
                // A cancelled gesture arrives as fingers lifting, already consumed.
                if (change.isConsumed) return DragEnd.Cancelled
                lead = event.changes.firstOrNull { it.pressed }?.id ?: return DragEnd.Released
                continue
            }
            if (change.isConsumed) return DragEnd.Cancelled
            if (change.positionChange() != Offset.Zero) onDrag(change)
        }
    }

    private fun settle() {
        settling?.cancel()
        val fromY = offsetY
        settling =
            scope.launch { animate(fromY, 0f, animationSpec = motion.bar()) { value, _ -> offsetY = value } }
    }

    private fun tick(axis: PillDragAxis) {
        when (axis) {
            PillDragAxis.Horizontal -> haptics.tabSwitch()
            PillDragAxis.Up, PillDragAxis.Down -> haptics.pillSnap()
        }
    }
}

/** How a drag on the pill ended. */
private enum class DragEnd { Released, Held, Cancelled }

/**
 * Tells when a drag has come to rest: no further than [slack] from where it is now for the last [restMillis], and
 * never [notBefore] a time of its own. Looking back from the finger, rather than from where it first stopped, a
 * creep never starts the wait over.
 */
internal class DragRest(
    private val slack: Float,
    private val restMillis: Long,
    private val notBefore: Long = 0,
) {
    private class Spot(
        val at: Offset,
        val time: Long,
    )

    /** Where the drag has been since it was last out of [slack]'s reach, oldest first. */
    private val spots = ArrayDeque<Spot>()

    /** The drag is at [total] by [time]. Only where it [counts] can it rest. */
    fun moved(
        total: Offset,
        time: Long,
        counts: Boolean,
    ) {
        if (!counts) {
            spots.clear()
            return
        }
        val away = spots.indexOfLast { (total - it.at).getDistance() > slack }
        repeat(away + 1) { spots.removeFirst() }
        spots.addLast(Spot(total, time))
    }

    /** How long the finger has yet to stay, as of [time]; null while it is nowhere to rest. */
    fun left(time: Long): Long? = spots.firstOrNull()?.let { maxOf(it.time + restMillis, notBefore) - time }
}

/**
 * [PillSwipeState] for the pill, reading the latest neighbors, what becomes of [sideways], [upward]
 * and [downward] drags (and whether one upward does something let go, [hasUp], or held, [hasUpHold]), the callback at each swipe, the [follower] that moves with sideways ones
 * and the [upFollower] that may take those up. A touch that
 * something else on the element took meanwhile ([yields]) is never a swipe.
 */
@Composable
internal fun rememberPillSwipeState(
    sideways: PillDragUse,
    upward: PillDragUse,
    downward: PillDragUse,
    hasPrevious: Boolean = false,
    hasNext: Boolean = false,
    hasUp: Boolean = true,
    hasUpHold: Boolean = false,
    follower: PillSwipeFollower? = null,
    upFollower: SwipeUpFollower? = null,
    yields: () -> Boolean = { false },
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
    val vertical = rememberUpdatedState(upward)
    val falling = rememberUpdatedState(downward)
    val up = rememberUpdatedState(hasUp)
    val upHold = rememberUpdatedState(hasUpHold)
    val swipe = rememberUpdatedState(onSwipe)
    val following = rememberUpdatedState(follower)
    val followingUp = rememberUpdatedState(upFollower)
    val yielding = rememberUpdatedState(yields)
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
            vertical,
            falling,
            up,
            upHold,
            swipe,
            following,
            followingUp,
            yielding,
        )
    }
}

/** Detects [state]'s swipes on this element while [enabled], on [pass] (see [PillSwipeState.detect]). */
internal fun Modifier.pillSwipes(
    state: PillSwipeState,
    enabled: Boolean,
    pass: PointerEventPass = PointerEventPass.Main,
): Modifier =
    if (enabled) {
        onPlaced { state.element = it }.pointerInput(state, pass) { with(state) { detect(pass) } }
    } else {
        this
    }

/** The move that took a swipe past the touch slop, the way it went and how far it had come. */
private data class SwipeStart(
    val change: PointerInputChange,
    val axis: PillDragAxis,
    val travelled: Offset,
)
