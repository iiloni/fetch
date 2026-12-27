package org.iloni.fetch.ui.window

import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.BackPreview

/** How far a window reaches from the edge it stands at: at [least], when it [first] opens and at [most]. */
@Immutable
internal data class EdgeWindowSizes(
    val least: Dp,
    val first: Dp,
    val most: Dp,
)

/**
 * A window that stands at an edge of the screen with the page in use around it: where it [rest]s, where it is on the
 * screen now ([bounds]), how large the user has made it, and its being parked over that edge ([park]). It draws nothing,
 * so whatever is in it, or goes with it, can follow it. [EdgeWindow] is one with contents of its own.
 */
@Stable
internal class EdgeWindowState(
    val park: EdgePark,
    /** The sizes the user has chosen, by whether it stands at a side, as shares of the room there is. */
    private val chosen: SnapshotStateMap<Boolean, Float>,
) {
    val edge: ScreenEdge get() = park.edge

    /** Something else has the room for a moment. It is still open, and comes back by itself. */
    var isAside by mutableStateOf(false)
        internal set

    /**
     * How much of its glass over the status bar has come down there, from 0 to 1 ([ParkShelf]): it does while the window's top
     * goes up over the bar, so that the icons have the one or the other under them.
     */
    val shelf: Float
        get() =
            when {
                edge.isSide -> 0f
                park.drawnOut == 1f -> 1f
                rest.top <= 0f -> 0f
                else -> (-park.offset.y / rest.top).coerceIn(0f, 1f)
            }

    /** Whether the status bar's icons lie on its glass rather than on the page. */
    val isUnderStatusBar: Boolean get() = presence.targetState && shelf >= HALF

    /** Whether its handle hangs from the top of the screen, down to [PARK_HANDLE_DEPTH] below the status bar. */
    val isParkedAtTop: Boolean get() = edge == ScreenEdge.Top && park.parked && presence.targetState

    /** Where it stands, parked or not, in the pixels of the screen. */
    var rest by mutableStateOf(Rect.Zero)
        private set

    /** Where it is drawn. */
    val bounds: Rect get() = rest.translate(park.offset)

    /** Whether it is on the screen, by how far. */
    val presence = MutableTransitionState(false)

    /** Its room along the way it is parked, while no keyboard takes any of it. */
    private var length = 0f
    private var least = 0f
    private var most = 0f

    /** How far it reached as a finger took it that then parked it, for when it comes back. */
    private var before: Float? = null

    private val reach: Float get() = if (edge.isSide) rest.width else rest.height

    /** Whether there is more than one size for it. */
    val canResize: Boolean get() = !rest.isEmpty && most > least

    /**
     * Settles where it stands in [room], of which it takes no more than [breadth] along its edge. [clear] is the room
     * there is without the keyboard, and [sizes] in pixels are for that, so a keyboard only borrows from it.
     */
    fun place(
        room: Rect,
        clear: Size,
        breadth: Float,
        least: Float,
        first: Float,
        most: Float,
    ) {
        length = if (edge.isSide) clear.width else clear.height
        // Rather small than larger than there is room for.
        this.most = most.coerceIn(minOf(least, length), length)
        this.least = minOf(least, this.most)
        val size = (chosen[edge.isSide]?.let { it * length } ?: first).coerceIn(this.least, this.most)
        rest = edgeWindowRest(edge, room, size, breadth)
    }

    /** Makes it larger or smaller, by a [share] of the room there is. */
    fun resizeBy(share: Float) = resizeTo(reach + share * length)

    private fun resizeTo(size: Float) {
        if (length > 0f) chosen[edge.isSide] = size.coerceIn(least, most) / length
    }

    /** What a finger on its foot or inner side does: it makes it larger, or smaller, and past the least size parks it. */
    val resizing: EdgeDrag =
        object : EdgeDrag {
            private var from = 0f
            private var wanted = 0f
            private var past = 0f

            override val isSideways: Boolean get() = park.isSideways
            override val isDraggable: Boolean get() = park.isDraggable && !park.parked

            override fun hold() {
                park.hold()
                from = reach
                wanted = reach
                past = 0f
                before = null
            }

            override fun drag(delta: Float) {
                wanted = (wanted - delta * edge.outward).coerceAtMost(most)
                resizeTo(wanted)
                val out = (least - wanted).coerceAtLeast(0f)
                park.drag((out - past) * edge.outward)
                past = out
            }

            override fun release(velocity: Float) {
                val goes = past > 0f || park.isFlungOut(velocity)
                before = from.takeIf { goes }
                park.letGo(velocity, moved = goes)
            }

            override fun callOff() {
                park.callOff()
                if (wanted != from) resizeTo(from)
            }
        }

    /** Out of sight, it takes the size again that it had before it was made small on its way out. */
    fun onParked() {
        before?.let(::resizeTo)
        before = null
    }

    /** Parks it from where a Back gesture ([back]) has it. */
    fun parkFrom(back: BackPreview) {
        park.takeOver()
        back.reset()
        park.onPark(true)
    }

    companion object {
        private const val HALF = 0.5f

        /** How much of its way out a whole Back gesture takes it, short of going through. */
        const val BACK_LEAN = 0.4f
    }
}

/** Where a window of that [size] at that [edge] stands in [room], no more than [breadth] along the edge. */
internal fun edgeWindowRest(
    edge: ScreenEdge,
    room: Rect,
    size: Float,
    breadth: Float,
): Rect {
    val width = minOf(if (edge.isSide) size else breadth, room.width).coerceAtLeast(0f)
    val height = minOf(if (edge.isSide) breadth else size, room.height).coerceAtLeast(0f)
    return when (edge) {
        ScreenEdge.Top -> Rect(Offset(room.center.x - width / 2, room.top), Size(width, height))
        ScreenEdge.Left -> Rect(Offset(room.left, room.bottom - height), Size(width, height))
        ScreenEdge.Right -> Rect(Offset(room.right - width, room.bottom - height), Size(width, height))
    }
}

/**
 * The state of a window that is [open] at an [edge], or [parked] over it, and out of the way while [aside]. It goes over
 * to another edge, as in a fold, without a move and parked or not as it was. [back] has it lean out as far as the gesture is.
 */
@Composable
internal fun rememberEdgeWindowState(
    edge: ScreenEdge,
    open: Boolean,
    parked: Boolean,
    aside: Boolean,
    onPark: (Boolean) -> Unit,
    back: BackPreview,
): EdgeWindowState {
    val park = rememberEdgePark(parked, open, edge, floats = true, onPark = onPark)
    val chosen = rememberSaveable(saver = ChosenSizes) { mutableStateMapOf<Boolean, Float>() }
    val state = remember(park) { EdgeWindowState(park, chosen) }
    val still = FetchTheme.motion.reducedMotion
    SideEffect {
        state.isAside = aside
        state.presence.targetState = open && !aside
        park.lean = { if (still) 0f else back.progress * EdgeWindowState.BACK_LEAN }
    }
    LaunchedEffect(state) { snapshotFlow { park.out == 1f }.collect { if (it) state.onParked() } }
    val isGone = !open && state.presence.isIdle && !state.presence.currentState
    LaunchedEffect(state, isGone) { if (isGone) park.reset() }
    return state
}

private val ChosenSizes =
    listSaver<SnapshotStateMap<Boolean, Float>, Any>(
        save = { sizes -> sizes.flatMap { (isSide, share) -> listOf(isSide, share) } },
        restore = { saved ->
            mutableStateMapOf<Boolean, Float>().apply {
                saved.chunked(2).forEach { (isSide, share) -> put(isSide as Boolean, share as Float) }
            }
        },
    )

/** What a window's sizes are, by the room there is. */
internal typealias EdgeWindowSizing = (edge: ScreenEdge, clear: DpSize) -> EdgeWindowSizes
