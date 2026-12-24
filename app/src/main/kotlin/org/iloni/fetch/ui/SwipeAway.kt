package org.iloni.fetch.ui

import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.DraggableState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.SuspendingPointerInputModifierNode
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.TraversableNode
import androidx.compose.ui.node.findNearestAncestor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.iloni.fetch.core.design.FetchHaptics
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchTheme
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sqrt

/** How a surface goes with the finger that swipes it away ([SwipeAway]). */
@Immutable
internal class SwipeFeel private constructor(
    /** The share of the finger's way the surface goes. */
    val follow: Float,
    /** The furthest it goes under the finger. */
    val reach: Dp,
    /** The most of the finger's way that letting go needs to dismiss it. */
    val dismissDistance: Dp,
    /**
     * Whether a swipe right after the content scrolled dismisses only once it has slowed down. Swipes
     * through a long page follow each other quickly, and the last often finds it at its end already.
     */
    val waitsForRest: Boolean,
    /** Whether a second finger calls the gesture off. */
    val oneFinger: Boolean,
) {
    companion object {
        /** A floating sheet, which the finger carries. */
        val Sheet =
            SwipeFeel(
                follow = 1f,
                reach = Dp.Infinity,
                dismissDistance = 140.dp,
                waitsForRest = false,
                oneFinger = false,
            )

        /** A full screen, which holds back as it does in Catch and Throw. */
        val Screen =
            SwipeFeel(
                follow = 0.75f,
                reach = 180.dp,
                dismissDistance = 110.dp,
                waitsForRest = true,
                oneFinger = true,
            )
    }
}

/**
 * Dismisses a floating sheet or a full screen by swiping it up or down, or a window at the screen's side by
 * swiping it out over that side ([axis], [outward]). The surface follows the
 * finger, as its [feel] has it, from anywhere its content does not scroll, and from a list only when
 * the gesture starts at the end it pulls against: one that has scrolled the list never takes the
 * surface along.
 *
 * Letting go past the threshold dismisses at once, so what is underneath is back in use, while the
 * surface finishes its way out by itself ([isLeaving]). Its host keeps it composed until then and leaves
 * out its own exit ([ownsExit]). One that does not leave the screen ([leavesScreen]) springs back instead.
 */
@Stable
internal class SwipeAway(
    private val scope: CoroutineScope,
    private val feel: SwipeFeel = SwipeFeel.Sheet,
    val axis: Orientation = Orientation.Vertical,
) {
    private enum class Phase { Resting, Leaving, Gone }

    /** How far below its place the sheet is, or right of it, in pixels; negative above or left of it. */
    var offset by mutableFloatStateOf(0f)
        private set

    private var phase by mutableStateOf(Phase.Resting)

    /** Swiped away, and still on its way off the screen. */
    val isLeaving: Boolean get() = phase == Phase.Leaving

    /** Where it was let go to leave, and the offset it leaves for. */
    var leftFrom = 0f
        private set
    private var leftFor = 0f

    /** How far it is on its way out, from 0 to 1. Read it while drawing. */
    val left: Float
        get() = if (phase == Phase.Resting) 0f else ((offset - leftFrom) / (leftFor - leftFrom)).coerceIn(0f, 1f)

    /** Whether the swipe takes the sheet off the screen, rather than its host's exit. */
    val ownsExit: Boolean get() = phase != Phase.Resting

    /** Whether the sheet is open, not on its way out. */
    var enabled = false

    /** The only way it goes along its [axis], as the sign of its [offset]; 0 for either. */
    var outward = 0f

    /** Whether it goes off the screen once dismissed, rather than back to its place under its host's own exit. */
    var leavesScreen = true

    /** How far it goes on from an offset to be gone, when that is not off the screen's edge. */
    var wayOut: (offset: Float) -> Float? = { null }
    var motion = FetchMotion()
    var density = Density(1f)
    lateinit var haptics: FetchHaptics
    lateinit var onDismiss: () -> Unit

    /** The sheet's place at rest, whatever [offset] it is drawn at. */
    var place: LayoutCoordinates? = null

    /** Its size along the [axis]. */
    private val extent: Float get() =
        place
            ?.takeIf { it.isAttached }
            ?.size
            ?.let { if (axis == Orientation.Vertical) it.height else it.width }
            ?.toFloat() ?: 0f

    /** Fades with the distance, so the page comes through as the sheet lets go of it. */
    val alpha: Float
        get() = extent.let { if (it > 0f) 1f - (abs(offset) / it).coerceAtMost(1f) * SWIPE_FADE else 1f }

    /** A finger is down on the sheet. Scrolling by anything else (a wheel, TalkBack) never moves it. */
    private var isHeld = false
    private var contentScrolled = false
    private var pastThreshold = false
    private var moving: Job? = null

    /** How fast the finger goes along the [axis], in pixels a second. */
    private var speed: () -> Float = { 0f }

    /** Runs from the content's last move until it counts as resting. */
    private var resting: Job? = null

    /** The content had come to rest before the finger went down. */
    private var wasResting = true

    /** Whether a drag of the finger that is down would move it. */
    val isDraggable: Boolean get() = isHeld && enabled && phase == Phase.Resting

    val draggableState = DraggableState(::drag)

    val connection =
        object : NestedScrollConnection {
            override fun onPreScroll(
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (source != NestedScrollSource.UserInput || !isDraggable || offset == 0f) return Offset.Zero
                // Away from its place the sheet has the finger. Once back, the rest is the list's.
                val to = offset + available.y * feel.follow
                val taken = if (sign(to) == sign(offset)) available.y else -offset / feel.follow
                drag(taken)
                return Offset(0f, taken)
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (consumed.y != 0f) onScrolled()
                if (source != NestedScrollSource.UserInput || !isDraggable) return Offset.Zero
                if (consumed.y != 0f) contentScrolled = true
                if (contentScrolled || available.y == 0f) return Offset.Zero
                drag(available.y)
                return Offset(0f, available.y)
            }

            // The finger's speed went to the sheet; the list must not fling with it too.
            override suspend fun onPreFling(available: Velocity): Velocity =
                if (offset != 0f) Velocity(0f, available.y) else Velocity.Zero
        }

    private fun onScrolled() {
        if (!feel.waitsForRest) return
        resting?.cancel()
        resting = scope.launch { delay(RESTING_MILLIS) }
    }

    /** A finger went down, and moves along the [axis] at [speed]. */
    fun hold(speed: () -> Float) {
        this.speed = speed
        isHeld = true
        contentScrolled = false
        pastThreshold = false
        wasResting = resting?.isActive != true
    }

    /** [fingers] are down on the surface. */
    fun onFingers(fingers: Int) {
        if (feel.oneFinger && fingers > 1) callOff()
    }

    /** Springs back, and lets the finger have nothing more of the surface until it is put down again. */
    fun callOff() {
        val dragged = isDraggable && offset != 0f
        isHeld = false
        if (dragged) settle(velocity = 0f)
    }

    /** Ends a gesture under way with the surface in its place at once: it is no longer the one that was held. */
    fun drop() {
        if (!isHeld || phase != Phase.Resting) return
        isHeld = false
        moving?.cancel()
        offset = 0f
    }

    fun drag(delta: Float) {
        if (!isDraggable || delta == 0f) return
        moving?.cancel()
        val reach = with(density) { feel.reach.toPx() }
        offset =
            (offset + delta * feel.follow)
                .coerceIn(if (outward > 0f) 0f else -reach, if (outward < 0f) 0f else reach)
        val past = abs(offset) >= dismissDistance() && (pastThreshold || isMeant())
        if (past && !pastThreshold) haptics.pillSnap()
        pastThreshold = past
    }

    /** The finger let go at [released] pixels per second, or the system [cancelled] the gesture. */
    fun release(
        released: Float,
        cancelled: Boolean = false,
    ) {
        val velocity = if (feel.waitsForRest) speed() else released
        val dragged = isDraggable && offset != 0f
        isHeld = false
        // One tapped on its way back keeps going.
        if (!dragged || moving?.isActive == true) return
        if (!wasResting) onScrolled()
        when {
            cancelled -> settle(velocity = 0f)
            dismisses(velocity) -> leave(velocity)
            else -> settle(velocity)
        }
    }

    /** Brings a sheet opened again before it was gone back to its place, from wherever it is. */
    fun reopen() {
        phase = Phase.Resting
        settle(velocity = 0f)
    }

    /** Ready for the next sheet, once this one is no longer composed. */
    fun reset() {
        moving?.cancel()
        resting?.cancel()
        isHeld = false
        offset = 0f
        phase = Phase.Resting
    }

    /** How far from its place letting go dismisses it. */
    private fun dismissDistance(): Float =
        with(density) { minOf(extent * DISMISS_FRACTION, feel.dismissDistance.toPx()) * feel.follow }

    /** Whether the finger is pulling the surface away, not still scrolling to the content's end. */
    private fun isMeant(): Boolean =
        wasResting || speed() * sign(offset) < with(density) { FLING_VELOCITY.toPx() } * SLOWED

    private fun dismisses(velocity: Float): Boolean =
        with(density) {
            val distance = abs(offset)
            val outward = velocity * sign(offset)
            val fling = FLING_VELOCITY.toPx()
            when {
                extent <= 0f || outward <= -fling -> false
                distance >= dismissDistance() -> pastThreshold || isMeant()
                else -> wasResting && outward >= fling && distance >= MIN_FLING_DISTANCE.toPx() * feel.follow
            }
        }

    private fun leave(velocity: Float) {
        if (!leavesScreen) {
            if (!pastThreshold) haptics.pillSnap()
            onDismiss()
            settle(velocity = 0f)
            return
        }
        val place = place ?: return
        val direction = sign(offset)
        val clearance = with(density) { CLEARANCE.toPx() }
        leftFrom = offset
        leftFor =
            wayOut(offset)?.let { offset + direction * it } ?: (direction * wayOffScreen(place, direction, clearance))
        if (!pastThreshold) haptics.pillSnap()
        phase = Phase.Leaving
        moving =
            scope.launch {
                // Out of sight before the clearance, so the spring need not crawl through its tail.
                animate(
                    initialValue = offset,
                    targetValue = leftFor,
                    initialVelocity = direction * (velocity * direction * feel.follow).coerceAtLeast(0f),
                    animationSpec = motion.sheet(clearance),
                ) { value, _ -> offset = value }
                // Still open: whoever was told to dismiss it did not.
                if (enabled) reopen() else phase = Phase.Gone
            }
        enabled = false
        onDismiss()
    }

    private fun wayOffScreen(
        place: LayoutCoordinates,
        direction: Float,
        clearance: Float,
    ): Float {
        val root = place.findRootCoordinates()
        val at = root.localPositionOf(place, Offset.Zero).along(axis)
        val screen = if (axis == Orientation.Vertical) root.size.height else root.size.width
        return clearance + if (direction > 0f) screen - at else at + extent
    }

    private fun settle(velocity: Float) {
        moving?.cancel()
        if (offset == 0f) return
        // Any faster, and the sheet would swing past its place.
        val fastest = sqrt(motion.sheet.stiffness) * abs(offset)
        moving =
            scope.launch {
                animate(
                    initialValue = offset,
                    targetValue = 0f,
                    initialVelocity = (velocity * feel.follow).coerceIn(-fastest, fastest),
                    animationSpec = motion.sheet(SETTLED_WITHIN),
                ) { value, _ -> offset = value }
            }
    }

    private companion object {
        const val SWIPE_FADE = 0.5f

        /** The share of its height a sheet is dragged to be dismissed, up to a thumb's easy reach. */
        const val DISMISS_FRACTION = 0.25f

        /** Per second. A flick dismisses short of that, but not the tail of a brisk scroll. */
        val FLING_VELOCITY = 800.dp
        val MIN_FLING_DISTANCE = 32.dp

        /** At this share of a flick's speed, a finger at the end its content has only just reached means to go on. */
        const val SLOWED = 0.4f

        /** How long the content must have been still for a flick to count. */
        const val RESTING_MILLIS = 500L

        /** How far past the screen's edge a sheet leaves, which takes its shadow along. */
        val CLEARANCE = 32.dp

        /** Pixels from its place at which a sheet springing back has arrived. */
        const val SETTLED_WITHIN = 0.5f
    }
}

/** A [SwipeAway] for a sheet that is [open], calling [onDismiss] as it is swiped away. */
@Composable
internal fun rememberSwipeAway(
    open: Boolean,
    onDismiss: () -> Unit,
    feel: SwipeFeel = SwipeFeel.Sheet,
    leavesScreen: Boolean = true,
    axis: Orientation = Orientation.Vertical,
    outward: Float = 0f,
): SwipeAway {
    val scope = rememberCoroutineScope()
    val swipe = remember(scope, feel, axis) { SwipeAway(scope, feel, axis) }
    val motion = FetchTheme.motion
    val haptics = FetchTheme.haptics
    val density = LocalDensity.current
    SideEffect {
        swipe.enabled = open
        swipe.leavesScreen = leavesScreen
        swipe.outward = outward
        swipe.motion = motion
        swipe.haptics = haptics
        swipe.density = density
        swipe.onDismiss = onDismiss
    }
    return swipe
}

/**
 * Lets [swipe] move the sheet: by its lists through nested scroll, and by the rest of it directly. [sideways]
 * moves it over the screen's side instead, while that is enabled, from anywhere but what [keepsSidewaysDrags].
 * Goes after the sheet's size and before its glass.
 */
internal fun Modifier.swipeToDismiss(
    swipe: SwipeAway,
    sideways: SwipeAway,
): Modifier =
    this
        .onPlaced {
            swipe.place = it
            sideways.place = it
        }.offset { IntOffset(sideways.offset.roundToInt(), swipe.offset.roundToInt()) }
        .contentSwipes(swipe)
        .then(SidewaysSwipeElement(sideways))
        .pointerInput(sideways) { followFinger(sideways) { true } }
        .draggable(swipe.draggableState, Orientation.Vertical)
        .pointerInput(sideways) { dragSideways(sideways) }

/**
 * Like `draggable`, but a finger the [swipe] has no use for is left alone altogether: were its drag taken for
 * nothing, a list scrolled a little askew would stand still.
 */
private suspend fun PointerInputScope.dragSideways(swipe: SwipeAway) =
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if (!swipe.isDraggable) return@awaitEachGesture
        val start =
            awaitHorizontalTouchSlopOrCancellation(down.id) { change, over ->
                change.consume()
                swipe.drag(over)
            } ?: return@awaitEachGesture
        horizontalDrag(start.id) { change ->
            swipe.drag(change.positionChange().x)
            change.consume()
        }
    }

/**
 * Leaves sideways drags in here to the rows, whether or not one has a use for them: none moves the window around it
 * ([swipeToDismiss]).
 */
internal fun Modifier.keepsSidewaysDrags(): Modifier = this then KeepsSidewaysDragsElement

private data class SidewaysSwipeElement(
    private val swipe: SwipeAway,
) : ModifierNodeElement<SidewaysSwipeNode>() {
    override fun create() = SidewaysSwipeNode(swipe)

    override fun update(node: SidewaysSwipeNode) {
        node.swipe = swipe
    }
}

/** Where what [keepsSidewaysDrags] finds the swipe of the window it is in. */
private class SidewaysSwipeNode(
    var swipe: SwipeAway,
) : Modifier.Node(),
    TraversableNode {
    override val traverseKey: Any get() = SidewaysSwipeNode

    companion object Key
}

private data object KeepsSidewaysDragsElement : ModifierNodeElement<KeepsSidewaysDragsNode>() {
    override fun create() = KeepsSidewaysDragsNode()

    override fun update(node: KeepsSidewaysDragsNode) = Unit
}

private class KeepsSidewaysDragsNode : DelegatingNode() {
    init {
        delegate(
            SuspendingPointerInputModifierNode {
                awaitEachGesture {
                    // The window has had it already, on its way in.
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    (findNearestAncestor(SidewaysSwipeNode) as? SidewaysSwipeNode)?.swipe?.callOff()
                }
            },
        )
    }
}

/**
 * Lets the scrolling content inside move the surface [swipe] belongs to, which draws itself at its offset
 * and tells it its place. A finger that goes down where it [canStart] none is left to the content.
 */
internal fun Modifier.contentSwipes(
    swipe: SwipeAway,
    canStart: PointerInputScope.(down: PointerInputChange) -> Boolean = { true },
): Modifier =
    this
        .nestedScroll(swipe.connection)
        .pointerInput(swipe) { followFinger(swipe, canStart) }

/** Tells [swipe] when a finger takes and leaves the sheet, and how fast, whoever handles the drag. */
private suspend fun PointerInputScope.followFinger(
    swipe: SwipeAway,
    canStart: PointerInputScope.(down: PointerInputChange) -> Boolean,
) {
    val input = this
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (!input.canStart(down)) return@awaitEachGesture
        val tracker = VelocityTracker()
        val speed = FingerSpeed(down.uptimeMillis, swipe.axis)
        swipe.hold(speed::now)
        var finger = down.id
        // Added up from the moves: positions are relative to the sheet, which goes with the finger.
        var travelled = 0f
        tracker.addPosition(down.uptimeMillis, Offset.Zero)
        var cancelled: Boolean
        do {
            // A cancelled gesture arrives as fingers lifting, consumed before anyone has seen it.
            val first = awaitPointerEvent(PointerEventPass.Initial)
            cancelled = first.changes.all { !it.pressed && it.isConsumed }
            first.changes.firstOrNull { it.id == finger }?.let(speed::onEvent)
            swipe.onFingers(first.changes.count { it.pressed })
            // After the list and the drag have had the event, so the last move counts.
            val event = awaitPointerEvent(PointerEventPass.Final)
            val change = event.changes.firstOrNull { it.id == finger }
            if (change != null && change.pressed) {
                travelled += change.positionChangeIgnoreConsumed().along(swipe.axis)
                tracker.addPosition(change.uptimeMillis, Offset(0f, travelled))
            } else {
                event.changes.firstOrNull { it.pressed }?.let {
                    finger = it.id
                    tracker.resetTracking()
                }
            }
        } while (event.changes.any { it.pressed })
        swipe.release(tracker.calculateVelocity().y, cancelled)
    }
}

/**
 * How fast a finger that went down at [downAt] goes, by everything the screen felt of it. There is one move to a
 * frame, and by those alone a quick swipe on slow frames seems to stand still. A few moves in a row say too little
 * as well: until there are more, it is how far the finger has come.
 */
private class FingerSpeed(
    private val downAt: Long,
    private val axis: Orientation,
) {
    private val tracker = VelocityTracker()
    private var firstMove = 0L
    private var lastMove = 0L
    private var travelled = 0f
    private var heardAt = downAt

    init {
        tracker.addPosition(downAt, Offset.Zero)
    }

    fun onEvent(change: PointerInputChange) {
        val from = travelled - change.previousPosition.along(axis)
        change.historical.forEach { moveTo(from + it.position.along(axis), it.uptimeMillis) }
        // One that lifts is said to be where it was, which is no move.
        moveTo(from + change.position.along(axis), change.uptimeMillis)
        heardAt = change.uptimeMillis
    }

    private fun moveTo(
        to: Float,
        at: Long,
    ) {
        if (to == travelled) return
        travelled = to
        if (firstMove == 0L) firstMove = at
        lastMove = at
        tracker.addPosition(at, Offset(0f, to))
    }

    /** In pixels a second, down the screen or to the right being positive. */
    fun now(): Float =
        when {
            heardAt - lastMove > RESTED_MILLIS -> 0f
            lastMove - firstMove >= TRACKED_MILLIS -> tracker.calculateVelocity().y
            else -> travelled * MILLIS_PER_SECOND / (lastMove - downAt).coerceAtLeast(1L)
        }

    private companion object {
        const val RESTED_MILLIS = 50L
        const val TRACKED_MILLIS = 40L
        const val MILLIS_PER_SECOND = 1_000f
    }
}

private fun Offset.along(axis: Orientation): Float = if (axis == Orientation.Vertical) y else x
