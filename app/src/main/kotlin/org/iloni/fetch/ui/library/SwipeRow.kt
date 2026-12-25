package org.iloni.fetch.ui.library

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import org.iloni.fetch.core.design.FetchHaptics
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.window.keepsSidewaysDrags
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sqrt

/** What swiping a row to one side does, and the tile that comes up behind it. */
@Immutable
internal class SwipeAction(
    val icon: ImageVector,
    val color: Color,
    val tint: Color,
    val onSwipe: () -> Unit,
)

/**
 * A row's [content] on its tile, which follows a finger sideways: to the end for [toEnd] and to the start for
 * [toStart], or not at all to a side without an action. Behind it a tile with the action's icon and color grows.
 * Let go past the threshold, or flicked, it does the action and comes back.
 *
 * While [isOut], it stays off to the start instead: its action asks something first, or is about to take the row away.
 */
@Composable
internal fun SwipeRow(
    toEnd: SwipeAction?,
    toStart: SwipeAction?,
    modifier: Modifier = Modifier,
    isOut: () -> Boolean = { false },
    content: @Composable BoxScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    val swipe = remember(scope) { RowSwipe(scope) }
    val motion = FetchTheme.motion
    val haptics = FetchTheme.haptics
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val latestIsOut by rememberUpdatedState(isOut)
    SideEffect {
        swipe.toEnd = toEnd
        swipe.toStart = toStart
        swipe.isOut = { latestIsOut() }
        swipe.motion = motion
        swipe.haptics = haptics
        swipe.density = density
        swipe.readsLeftwards = rtl
    }
    // One no longer there takes back what the finger had of it.
    LaunchedEffect(swipe, toEnd == null, toStart == null) { swipe.fit() }
    LaunchedEffect(swipe) { snapshotFlow { latestIsOut() }.drop(1).collect { swipe.settle() } }
    // Around the tile as well as on it: where it has made way, a drag is still the row's, and never the window's.
    Box(
        modifier
            .keepsSidewaysDrags()
            .onSizeChanged { swipe.resize(it.width.toFloat()) }
            .pointerInput(swipe) { swipeSideways(swipe) }
            .pointerInput(Unit) { endHoldsSideways() },
        propagateMinConstraints = true,
    ) {
        if (swipe.isAside) {
            val atStart = swipe.side > 0f
            val action = swipe.shown(atStart)
            if (action != null) {
                Box(Modifier.matchParentSize()) {
                    SwipeReveal(
                        icon = action.icon,
                        color = action.color,
                        tint = action.tint,
                        armed = swipe.armed,
                        atStart = atStart,
                        room = { abs(swipe.offset) },
                    )
                }
            }
        }
        Box(
            Modifier.offset { IntOffset(swipe.offset.roundToInt(), 0) },
            propagateMinConstraints = true,
            content = content,
        )
    }
}

/**
 * The tile in the [room] a swiped row leaves, as wide as that room. Its icon comes up to size where letting go
 * does what it stands for.
 */
@Composable
internal fun SwipeReveal(
    icon: ImageVector,
    color: Color,
    tint: Color,
    armed: Boolean,
    atStart: Boolean,
    room: () -> Float,
) {
    val motion = FetchTheme.motion
    val size by animateFloatAsState(
        targetValue = if (armed || motion.reducedMotion) 1f else UNARMED_SCALE,
        animationSpec = motion.menu(),
        label = "revealedIcon",
    )
    Box(
        modifier =
            Modifier
                .layout { measurable, constraints ->
                    val width = (room() - TILE_GAP.toPx()).roundToInt().coerceIn(0, constraints.maxWidth)
                    val placeable = measurable.measure(Constraints.fixed(width, constraints.maxHeight))
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        placeable.placeRelative(if (atStart) 0 else constraints.maxWidth - width, 0)
                    }
                }.clip(FetchTheme.shapes.card)
                .background(color),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier =
                Modifier
                    .requiredSize(REVEALED_ICON_SIZE)
                    .graphicsLayer {
                        scaleX = size
                        scaleY = size
                    },
        )
    }
}

/** Where a row is on its way sideways. Offsets are in reading direction: towards the end is positive. */
@Stable
private class RowSwipe(
    private val scope: CoroutineScope,
) {
    var offset by mutableFloatStateOf(0f)
        private set

    /** Which side it was last off to, so that the tile behind it does not change as it lands. */
    var side by mutableFloatStateOf(0f)
        private set

    /** Letting go now does what the tile behind it stands for. */
    var armed by mutableStateOf(false)
        private set

    var toEnd by mutableStateOf<SwipeAction?>(null)
    var toStart by mutableStateOf<SwipeAction?>(null)
    var isOut: () -> Boolean = { false }
    var motion = FetchMotion()
    var density = Density(1f)
    var readsLeftwards = false
    lateinit var haptics: FetchHaptics

    private var last: SwipeAction? = null
    private var width = 0f
    private var isHeld = false
    private var moving: Job? = null

    val isAside: Boolean by derivedStateOf { offset != 0f }

    /** The action behind it on that side. It keeps showing on the way back, though the row may have lost it. */
    fun shown(atStart: Boolean): SwipeAction? = (if (atStart) toEnd else toStart)?.also { last = it } ?: last

    val canMove: Boolean get() = (toEnd != null || toStart != null) && !isOut()

    fun allows(delta: Float): Boolean = if (delta > 0f) toEnd != null else toStart != null

    fun hold() {
        moving?.cancel()
        isHeld = true
    }

    fun drag(delta: Float) {
        if (!isHeld) return
        val from = if (toStart != null) -width else 0f
        val to = if (toEnd != null) width else 0f
        offset = (offset + delta).coerceIn(from, to)
        if (offset != 0f) side = sign(offset)
        val past = abs(offset) >= with(density) { minOf(width * THRESHOLD_FRACTION, THRESHOLD.toPx()) }
        if (past && !armed) haptics.pillSnap()
        armed = past
    }

    /** The finger let go at [velocity] pixels a second towards the end. */
    fun release(velocity: Float) {
        if (!isHeld) return
        isHeld = false
        val action = if (offset > 0f) toEnd else toStart
        val speed = velocity * sign(offset)
        val fling = with(density) { FLING_VELOCITY.toPx() }
        val isFlicked = speed >= fling && abs(offset) >= with(density) { MIN_FLING_DISTANCE.toPx() }
        if (offset != 0f && action != null && speed > -fling && (armed || isFlicked)) {
            if (!armed) haptics.pillSnap()
            action.onSwipe()
        }
        settle(velocity)
    }

    /** The gesture came to nothing: something else took it, or the system. */
    fun callOff() {
        if (!isHeld) return
        isHeld = false
        settle()
    }

    /** Leaves a side it has nothing to do on any more. */
    fun fit() {
        if (isOut() || offset == 0f || allows(offset)) return
        isHeld = false
        settle()
    }

    fun resize(width: Float) {
        if (this.width > 0f && offset == -this.width) offset = -width
        this.width = width
    }

    /** To where it belongs now: its place, or off to the start. */
    fun settle(velocity: Float = 0f) {
        if (isHeld) return
        moving?.cancel()
        val target = if (isOut()) -width else 0f
        armed = target != 0f
        if (armed) side = -1f
        if (offset == target) return
        if (motion.reducedMotion) {
            offset = target
            return
        }
        // Any faster, and it would swing past its place.
        val fastest = sqrt(motion.pane.stiffness) * abs(target - offset)
        moving =
            scope.launch {
                animate(
                    initialValue = offset,
                    targetValue = target,
                    initialVelocity = velocity.coerceIn(-fastest, fastest),
                    animationSpec = motion.pane(SETTLED_WITHIN),
                ) { value, _ -> offset = value }
            }
    }

    private companion object {
        /** How far it goes to be let go on its action: a share of a narrow row, a thumb's easy reach of a wide one. */
        const val THRESHOLD_FRACTION = 0.3f
        val THRESHOLD = 96.dp

        /** Per second. A flick is enough short of that, but not the tail of a brisk scroll. */
        val FLING_VELOCITY = 800.dp
        val MIN_FLING_DISTANCE = 32.dp

        /** Pixels from its place at which it has arrived. */
        const val SETTLED_WITHIN = 0.5f
    }
}

/**
 * Unlike `draggable`, leaves a finger the row has no use for alone altogether: were its drag taken for nothing, a list
 * scrolled a little askew would stand still. And a gesture the system ends does nothing, however far it had come.
 */
private suspend fun PointerInputScope.swipeSideways(swipe: RowSwipe) =
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if (!swipe.canMove) return@awaitEachGesture
        val direction = if (swipe.readsLeftwards) -1f else 1f
        val tracker = VelocityTracker()
        var travelled = 0f
        var released = false
        try {
            val start =
                awaitHorizontalTouchSlopOrCancellation(down.id) { change, over ->
                    if (swipe.offset != 0f || swipe.allows(over * direction)) {
                        change.consume()
                        travelled = over
                        tracker.addPosition(change.uptimeMillis, Offset(over, 0f))
                        swipe.hold()
                        swipe.drag(over * direction)
                    }
                } ?: return@awaitEachGesture
            while (true) {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == start.id }
                // Taken by something else, or by the system, which has it lift consumed.
                if (change == null || change.isConsumed) break
                val delta = change.positionChangeIgnoreConsumed().x
                travelled += delta
                tracker.addPosition(change.uptimeMillis, Offset(travelled, 0f))
                if (delta != 0f) swipe.drag(delta * direction)
                if (change.changedToUpIgnoreConsumed()) {
                    released = true
                    swipe.release(tracker.calculateVelocity().x * direction)
                    break
                }
                change.consume()
            }
        } finally {
            if (!released) swipe.callOff()
        }
    }

/**
 * A finger that went sideways is no longer tapping or holding the row, whether or not it can be swiped that way: a slow
 * one would start selecting. Taken from what is in the row alone, once the list and the window have seen it.
 */
private suspend fun PointerInputScope.endHoldsSideways() =
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        while (true) {
            val change = awaitPointerEvent(PointerEventPass.Final).changes.firstOrNull { it.id == down.id }
            if (change == null || !change.pressed) break
            if (abs(change.position.x - down.position.x) > viewConfiguration.touchSlop) {
                change.consume()
                break
            }
        }
    }

private const val UNARMED_SCALE = 0.7f
private val REVEALED_ICON_SIZE = 22.dp
