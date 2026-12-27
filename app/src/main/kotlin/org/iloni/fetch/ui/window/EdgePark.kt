package org.iloni.fetch.ui.window

import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.input.nestedscroll.nestedScrollModifierNode
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.SuspendingPointerInputModifierNode
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.SemanticsModifierNode
import androidx.compose.ui.node.TraversableNode
import androidx.compose.ui.node.findNearestAncestor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.iloni.fetch.core.design.FetchHaptics
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchTheme
import kotlin.math.abs
import kotlin.math.sqrt

/** What a finger dragging along one axis moves ([draggedBy]). */
internal interface EdgeDrag {
    val isSideways: Boolean

    /** Whether a drag of the finger that is down would move it. */
    val isDraggable: Boolean

    fun hold()

    fun drag(delta: Float)

    /** The finger let go at [velocity] pixels a second, to the right or down. */
    fun release(velocity: Float)

    /** Goes back to where it was taken from, and lets the finger have nothing more of it. */
    fun callOff()
}

/**
 * Pushes a window at an [edge] of the screen out over that edge and pulls it back in. Out there it is parked: still what
 * it was, scrolled where it was, with only a [ParkHandle] left at the edge. The window follows the finger either way, and
 * its owner is told as it is let go past the threshold ([onPark]), while it finishes its way by itself.
 */
@Stable
internal class EdgePark(
    private val scope: CoroutineScope,
    parked: Boolean,
) : EdgeDrag {
    /** How far out it is, from 0 in its place to 1 parked: a share, so that it holds whatever the screen's size. */
    var out by mutableFloatStateOf(if (parked) 1f else 0f)
        private set

    /** How far it goes to be parked, in pixels. */
    private var travel by mutableFloatStateOf(0f)

    /** Where it rests, or is on its way to. */
    private var heading = parked

    /** Whether it can be pushed out here, and not only pulled in. */
    var floats by mutableStateOf(false)

    /** Whether its owner has it parked. */
    var parked by mutableStateOf(parked)
    var enabled = false
    var edge by mutableStateOf(ScreenEdge.Right)

    /** How far out something else has it lean, such as a Back gesture, as a share like [out]. */
    var lean: () -> Float = { 0f }
    var motion = FetchMotion()
    var density = Density(1f)
    lateinit var haptics: FetchHaptics
    lateinit var onPark: (Boolean) -> Unit

    private var room: LayoutCoordinates? = null
    private var isHeld = false
    private var isDragged = false
    private var pastThreshold = false
    private var moving: Job? = null

    override val isSideways: Boolean get() = edge.isSide

    override val isDraggable: Boolean get() = isHeld && enabled && (floats || parked)

    /** How far out it is drawn. */
    val drawnOut: Float get() = maxOf(out, lean())

    /** How far from its place it is drawn, in pixels. */
    val offset: Offset get() = edge.toward(drawnOut * travel * edge.outward)

    /** All of its way, in pixels. */
    val wholeWay: Float get() = travel

    /** How far its inner side is drawn from the edge, in pixels. */
    val reach: Float get() = (1f - drawnOut) * travel

    /** Fades the window in and out right at the screen's edge, where its shadow would otherwise tell of it. */
    val alpha: Float
        get() =
            if (travel <=
                0f
            ) {
                1f - drawnOut
            } else {
                (reach / with(density) { EDGE_FADE.toPx() }).coerceIn(0f, 1f)
            }

    fun onRoom(coordinates: LayoutCoordinates) {
        room = coordinates
    }

    /** Measures the way out from the window's [place] at rest. */
    fun onPlace(place: LayoutCoordinates) {
        val room = room?.takeIf { it.isAttached } ?: return
        val at = room.localPositionOf(place, Offset.Zero)
        travel =
            when (edge) {
                ScreenEdge.Top -> at.y + place.size.height
                ScreenEdge.Left -> at.x + place.size.width
                ScreenEdge.Right -> room.size.width - at.x
            }
    }

    override fun hold() {
        isHeld = true
        isDragged = false
        pastThreshold = false
    }

    override fun drag(delta: Float) {
        if (!isDraggable || travel <= 0f) return
        moving?.cancel()
        isDragged = true
        out = (out + delta * edge.outward / travel).coerceIn(0f, 1f)
        val past = isPast()
        if (past && !pastThreshold) haptics.pillSnap()
        pastThreshold = past
    }

    override fun release(velocity: Float) = letGo(velocity, isDragged)

    /** Whether letting go at [velocity] sends it out from wherever it is. */
    fun isFlungOut(velocity: Float): Boolean = velocity * edge.outward >= with(density) { FLING_VELOCITY.toPx() }

    /** Lets go of it, if the finger has [moved] it, or what it is part of. */
    fun letGo(
        velocity: Float,
        moved: Boolean,
    ) {
        val dragged = moved && isDraggable
        isHeld = false
        isDragged = false
        if (!dragged) return
        val speed = velocity * edge.outward
        val fling = with(density) { FLING_VELOCITY.toPx() }
        val target =
            when {
                speed >= fling -> true
                speed <= -fling -> false
                else -> isPast() != parked
            }
        if (target != parked) {
            if (!pastThreshold) haptics.pillSnap()
            onPark(target)
        }
        go(target, speed)
    }

    override fun callOff() {
        val dragged = isDragged
        isHeld = false
        isDragged = false
        if (dragged) go(parked, speed = 0f)
    }

    /** Its owner has it [parked] or not: by the finger that has just let go of it, or by something else. */
    fun follow(parked: Boolean) {
        if (heading == parked) return
        if (motion.reducedMotion) {
            moving?.cancel()
            heading = parked
            out = if (parked) 1f else 0f
        } else {
            go(parked, speed = 0f)
        }
    }

    /** Takes it over from what has it [lean], where that has it. */
    fun takeOver() {
        moving?.cancel()
        out = drawnOut
    }

    /** Ready for the next window, once this one is no longer composed. */
    fun reset() {
        moving?.cancel()
        isHeld = false
        isDragged = false
        heading = false
        out = 0f
    }

    private fun isPast(): Boolean {
        val way = abs(out - if (parked) 1f else 0f) * travel
        return way >= minOf(travel * PARK_FRACTION, with(density) { PARK_DISTANCE.toPx() })
    }

    private fun go(
        parked: Boolean,
        speed: Float,
    ) {
        moving?.cancel()
        heading = parked
        val target = if (parked) 1f else 0f
        if (out == target || travel <= 0f) {
            out = target
            return
        }
        // Any faster, and it would swing past its place.
        val fastest = sqrt(motion.pane.stiffness) * abs(target - out)
        moving =
            scope.launch {
                animate(
                    initialValue = out,
                    targetValue = target,
                    initialVelocity = (speed / travel).coerceIn(-fastest, fastest),
                    animationSpec = motion.pane(FetchMotion.FRACTION_THRESHOLD),
                ) { value, _ -> out = value }
            }
    }

    companion object {
        /** How much of a window is on the screen by the time it is all there. */
        val EDGE_FADE = 8.dp

        /** The share of its way a window is moved to be let go on it, up to a thumb's easy reach. */
        private const val PARK_FRACTION = 0.25f
        private val PARK_DISTANCE = 140.dp

        /** Per second. A flick is enough short of that. */
        private val FLING_VELOCITY = 800.dp
    }
}

/** An [EdgePark] for a window that is [open] at an [edge], and can be pushed out over it where it [floats]. */
@Composable
internal fun rememberEdgePark(
    parked: Boolean,
    open: Boolean,
    edge: ScreenEdge,
    floats: Boolean,
    onPark: (Boolean) -> Unit,
): EdgePark {
    val scope = rememberCoroutineScope()
    val park = remember(scope) { EdgePark(scope, parked && open) }
    val motion = FetchTheme.motion
    val haptics = FetchTheme.haptics
    val density = LocalDensity.current
    SideEffect {
        park.enabled = open
        park.parked = parked
        park.floats = floats
        park.edge = edge
        park.motion = motion
        park.haptics = haptics
        park.density = density
        park.onPark = onPark
    }
    // A finger that has it across a fold no longer has the window it took.
    LaunchedEffect(park, floats, edge) { park.callOff() }
    // One dismissed goes from where it is.
    LaunchedEffect(park, parked, open) { if (open) park.follow(parked) }
    return park
}

/** The screen a window [park]s at the edge of. */
internal fun Modifier.parkingRoom(park: EdgePark): Modifier = onPlaced(park::onRoom)

/** Draws the window, and what goes with it, where [park] has it. */
internal fun Modifier.movedBy(park: EdgePark): Modifier =
    this
        .onPlaced(park::onPlace)
        .offset { park.offset.round() }
        .then(EdgeParkElement(park))

/**
 * Lets a drag toward the edge or away from it, from anywhere but what [keepsSidewaysDrags], push the window out, or pull
 * it in. What scrolls in here along the way out keeps its drags, but for one toward the edge that finds it with nowhere
 * further to go from the start.
 */
internal fun Modifier.parksWhenPushed(park: EdgePark): Modifier = this.then(PushedOnElement(park)).draggedBy(park)

/** Lets a finger move [drag] from here, along its axis. */
internal fun Modifier.draggedBy(drag: EdgeDrag): Modifier = pointerInput(drag) { dragAlong(drag) }

/**
 * Unlike `draggable`, leaves a finger [drag] has no use for alone altogether: were its drag taken for nothing, a list
 * scrolled a little askew would stand still.
 */
private suspend fun PointerInputScope.dragAlong(drag: EdgeDrag) =
    awaitEachGesture {
        // On its way in, so that a row under the finger has the last word (KeepsSidewaysDragsNode).
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        drag.hold()
        // One that something in here takes for itself is nothing to call off: that may be moving the window too.
        var isMoving = false
        try {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (!drag.isDraggable) return@awaitEachGesture
            val isSideways = drag.isSideways
            val tracker = VelocityTracker()
            // Added up from the moves: positions are relative to the window, which goes with the finger.
            var travelled = 0f
            val onSlop = { change: PointerInputChange, over: Float ->
                change.consume()
                isMoving = true
                travelled = over
                tracker.addPosition(change.uptimeMillis, Offset(over, 0f))
                drag.drag(over)
            }
            val start =
                (
                    if (isSideways) {
                        awaitHorizontalTouchSlopOrCancellation(down.id, onSlop)
                    } else {
                        awaitVerticalTouchSlopOrCancellation(down.id, onSlop)
                    }
                ) ?: return@awaitEachGesture
            while (true) {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == start.id }
                // Taken by something else, or by the system, which has it lift consumed.
                if (change == null || change.isConsumed) break
                val delta = change.positionChangeIgnoreConsumed().let { if (isSideways) it.x else it.y }
                travelled += delta
                tracker.addPosition(change.uptimeMillis, Offset(travelled, 0f))
                if (delta != 0f) drag.drag(delta)
                if (change.changedToUpIgnoreConsumed()) {
                    isMoving = false
                    drag.release(tracker.calculateVelocity().x)
                    break
                }
                change.consume()
            }
        } finally {
            if (isMoving) drag.callOff()
        }
    }

/**
 * Leaves sideways drags in here to the row this is, whether or not it has a use for them: none moves the window around
 * it ([parksWhenPushed]). One up or down does, where that is the way out.
 */
internal fun Modifier.keepsSidewaysDrags(): Modifier = this then KeepsSidewaysDragsElement

/** Offers parking the window this is in as an action called [label], for those who cannot push it there. */
internal fun Modifier.offersParking(label: String): Modifier = this then OffersParkingElement(label)

private data class PushedOnElement(
    private val park: EdgePark,
) : ModifierNodeElement<PushedOnNode>() {
    override fun create() = PushedOnNode(park)

    override fun update(node: PushedOnNode) {
        node.park = park
    }
}

/**
 * Hands a finger on a list the window around it instead, if the list has nowhere to go as the finger sets off, and then
 * for as long as it is down. A list that comes to its end under the finger, or flung, stays there.
 */
private class PushedOnNode(
    var park: EdgePark,
) : DelegatingNode(),
    NestedScrollConnection {
    /** Whether the finger that is down has the window; null until it has moved the list, or failed to. */
    private var hasWindow: Boolean? = null

    init {
        delegate(nestedScrollModifierNode(this, dispatcher = null))
        delegate(
            SuspendingPointerInputModifierNode {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    // Its list may have gone from under the last one.
                    if (hasWindow == true) park.callOff()
                    hasWindow = null
                }
            },
        )
    }

    override fun onPreScroll(
        available: Offset,
        source: NestedScrollSource,
    ): Offset = if (hasWindow == true && source == NestedScrollSource.UserInput) push(available) else Offset.Zero

    override fun onPostScroll(
        consumed: Offset,
        available: Offset,
        source: NestedScrollSource,
    ): Offset {
        if (hasWindow != null || source != NestedScrollSource.UserInput || park.isSideways) return Offset.Zero
        // Not as offsets: a list that has not moved says -0, which as one is not 0.
        val isAtEnd = consumed.y == 0f
        // A drag begins with a move of nothing, which tells nothing.
        if (isAtEnd && available.y == 0f) return Offset.Zero
        val isOutward = available.y * park.edge.outward > 0f
        hasWindow = isAtEnd && isOutward && park.floats && !park.parked
        return if (hasWindow == true) push(available) else Offset.Zero
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (hasWindow != true) return Velocity.Zero
        hasWindow = false
        park.release(available.y)
        return available
    }

    private fun push(available: Offset): Offset {
        park.drag(available.y)
        return available
    }
}

private data class EdgeParkElement(
    private val park: EdgePark,
) : ModifierNodeElement<EdgeParkNode>() {
    override fun create() = EdgeParkNode(park)

    override fun update(node: EdgeParkNode) {
        node.park = park
    }
}

/** Where what is in a window finds its [EdgePark]. */
private class EdgeParkNode(
    var park: EdgePark,
) : Modifier.Node(),
    TraversableNode {
    override val traverseKey: Any get() = EdgeParkNode

    companion object Key
}

private fun DelegatableNode.nearestPark(): EdgePark? = (findNearestAncestor(EdgeParkNode) as? EdgeParkNode)?.park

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
                    nearestPark()?.takeIf { it.isSideways }?.callOff()
                }
            },
        )
    }
}

private data class OffersParkingElement(
    private val label: String,
) : ModifierNodeElement<OffersParkingNode>() {
    override fun create() = OffersParkingNode(label)

    override fun update(node: OffersParkingNode) {
        node.label = label
    }
}

private class OffersParkingNode(
    var label: String,
) : Modifier.Node(),
    SemanticsModifierNode {
    override fun SemanticsPropertyReceiver.applySemantics() {
        val park = nearestPark()?.takeIf { it.floats && !it.parked } ?: return
        customActions =
            listOf(
                CustomAccessibilityAction(label) {
                    park.onPark(true)
                    true
                },
            )
    }
}
