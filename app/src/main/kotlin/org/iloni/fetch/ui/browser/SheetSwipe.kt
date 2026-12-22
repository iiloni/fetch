package org.iloni.fetch.ui.browser

import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.DraggableState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.iloni.fetch.core.design.FetchHaptics
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchTheme
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sqrt

/**
 * Dismisses a floating sheet by swiping it up or down ([swipeToDismiss]). The sheet follows the
 * finger from anywhere its content does not scroll, and from a list only when the gesture starts
 * at the end it pulls against: one that has scrolled the list never takes the sheet along.
 *
 * Letting go past the threshold dismisses at once, so the browser is back in use, while the sheet
 * finishes its way out by itself ([isLeaving]). Its host keeps it composed until then and leaves
 * out its own exit ([ownsExit]).
 */
@Stable
internal class SheetSwipe(
    private val scope: CoroutineScope,
) {
    private enum class Phase { Resting, Leaving, Gone }

    /** How far below its place the sheet is, in pixels; negative above it. */
    var offset by mutableFloatStateOf(0f)
        private set

    private var phase by mutableStateOf(Phase.Resting)

    /** Swiped away, and still on its way off the screen. */
    val isLeaving: Boolean get() = phase == Phase.Leaving

    /** Whether the swipe takes the sheet off the screen, rather than its host's exit. */
    val ownsExit: Boolean get() = phase != Phase.Resting

    /** Whether the sheet is open, not on its way out. */
    var enabled = false
    var motion = FetchMotion()
    var density = Density(1f)
    lateinit var haptics: FetchHaptics
    lateinit var onDismiss: () -> Unit

    /** The sheet's place at rest, whatever [offset] it is drawn at. */
    var place: LayoutCoordinates? = null

    private val height: Float get() =
        place
            ?.takeIf { it.isAttached }
            ?.size
            ?.height
            ?.toFloat() ?: 0f

    /** Fades with the distance, so the page comes through as the sheet lets go of it. */
    val alpha: Float
        get() = height.let { if (it > 0f) 1f - (abs(offset) / it).coerceAtMost(1f) * SWIPE_FADE else 1f }

    /** A finger is down on the sheet. Scrolling by anything else (a wheel, TalkBack) never moves it. */
    private var isHeld = false
    private var contentScrolled = false
    private var pastThreshold = false
    private var moving: Job? = null

    private val isDraggable: Boolean get() = isHeld && enabled && phase == Phase.Resting

    val draggableState = DraggableState(::drag)

    val connection =
        object : NestedScrollConnection {
            override fun onPreScroll(
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (source != NestedScrollSource.UserInput || !isDraggable || offset == 0f) return Offset.Zero
                // Away from its place the sheet has the finger. Once back, the rest is the list's.
                val to = offset + available.y
                val taken = if (sign(to) == sign(offset)) available.y else -offset
                drag(taken)
                return Offset(0f, taken)
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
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

    fun hold() {
        isHeld = true
        contentScrolled = false
        pastThreshold = false
    }

    fun drag(delta: Float) {
        if (!isDraggable || delta == 0f) return
        moving?.cancel()
        offset += delta
        val past = abs(offset) >= dismissDistance()
        if (past && !pastThreshold) haptics.pillSnap()
        pastThreshold = past
    }

    /** The finger let go at [velocity] pixels per second, or the system [cancelled] the gesture. */
    fun release(
        velocity: Float,
        cancelled: Boolean = false,
    ) {
        val dragged = isDraggable && offset != 0f
        isHeld = false
        // One tapped on its way back keeps going.
        if (!dragged || moving?.isActive == true) return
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
        isHeld = false
        offset = 0f
        phase = Phase.Resting
    }

    private fun dismissDistance(): Float =
        with(density) { minOf(height * DISMISS_FRACTION, MAX_DISMISS_DISTANCE.toPx()) }

    private fun dismisses(velocity: Float): Boolean =
        with(density) {
            val distance = abs(offset)
            val outward = velocity * sign(offset)
            val fling = FLING_VELOCITY.toPx()
            when {
                height <= 0f || outward <= -fling -> false
                distance >= dismissDistance() -> true
                else -> outward >= fling && distance >= MIN_FLING_DISTANCE.toPx()
            }
        }

    private fun leave(velocity: Float) {
        val place = place ?: return
        val direction = sign(offset)
        val root = place.findRootCoordinates()
        val top = root.localPositionOf(place, Offset.Zero).y
        val clearance = with(density) { CLEARANCE.toPx() }
        val way = clearance + if (direction > 0f) root.size.height - top else top + place.size.height
        if (!pastThreshold) haptics.pillSnap()
        phase = Phase.Leaving
        moving =
            scope.launch {
                // Out of sight before the clearance, so the spring need not crawl through its tail.
                animate(
                    initialValue = offset,
                    targetValue = direction * way,
                    initialVelocity = direction * (velocity * direction).coerceAtLeast(0f),
                    animationSpec = motion.sheet(clearance),
                ) { value, _ -> offset = value }
                // Still open: whoever was told to dismiss it did not.
                if (enabled) reopen() else phase = Phase.Gone
            }
        enabled = false
        onDismiss()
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
                    initialVelocity = velocity.coerceIn(-fastest, fastest),
                    animationSpec = motion.sheet(SETTLED_WITHIN),
                ) { value, _ -> offset = value }
            }
    }

    private companion object {
        const val SWIPE_FADE = 0.5f

        /** The share of its height a sheet is dragged to be dismissed, up to a thumb's easy reach. */
        const val DISMISS_FRACTION = 0.25f
        val MAX_DISMISS_DISTANCE = 140.dp

        /** Per second. A flick dismisses short of that, but not the tail of a brisk scroll. */
        val FLING_VELOCITY = 800.dp
        val MIN_FLING_DISTANCE = 32.dp

        /** How far past the screen's edge a sheet leaves, which takes its shadow along. */
        val CLEARANCE = 32.dp

        /** Pixels from its place at which a sheet springing back has arrived. */
        const val SETTLED_WITHIN = 0.5f
    }
}

/** A [SheetSwipe] for a sheet that is [open], calling [onDismiss] as it is swiped away. */
@Composable
internal fun rememberSheetSwipe(
    open: Boolean,
    onDismiss: () -> Unit,
): SheetSwipe {
    val scope = rememberCoroutineScope()
    val swipe = remember(scope) { SheetSwipe(scope) }
    val motion = FetchTheme.motion
    val haptics = FetchTheme.haptics
    val density = LocalDensity.current
    SideEffect {
        swipe.enabled = open
        swipe.motion = motion
        swipe.haptics = haptics
        swipe.density = density
        swipe.onDismiss = onDismiss
    }
    return swipe
}

/**
 * Lets [swipe] move the sheet: by its lists through nested scroll, and by the rest of it directly.
 * Goes after the sheet's size and before its glass.
 */
internal fun Modifier.swipeToDismiss(swipe: SheetSwipe): Modifier =
    this
        .onPlaced { swipe.place = it }
        .offset { IntOffset(0, swipe.offset.roundToInt()) }
        .nestedScroll(swipe.connection)
        .pointerInput(swipe) { followFinger(swipe) }
        .draggable(swipe.draggableState, Orientation.Vertical)

/** Tells [swipe] when a finger takes and leaves the sheet, and how fast, whoever handles the drag. */
private suspend fun PointerInputScope.followFinger(swipe: SheetSwipe) =
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        swipe.hold()
        val tracker = VelocityTracker()
        var finger = down.id
        // Added up from the moves: positions are relative to the sheet, which goes with the finger.
        var travelled = 0f
        tracker.addPosition(down.uptimeMillis, Offset.Zero)
        var cancelled: Boolean
        do {
            // A cancelled gesture arrives as fingers lifting, consumed before anyone has seen it.
            cancelled = awaitPointerEvent(PointerEventPass.Initial).changes.all { !it.pressed && it.isConsumed }
            // After the list and the drag have had the event, so the last move counts.
            val event = awaitPointerEvent(PointerEventPass.Final)
            val change = event.changes.firstOrNull { it.id == finger }
            if (change != null && change.pressed) {
                travelled += change.positionChangeIgnoreConsumed().y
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
