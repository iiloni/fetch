package org.iloni.fetch.ui.window

import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberTransition
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import org.iloni.fetch.core.design.FetchMotion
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

    /** How high the status bar is, and how much of the window's foot becomes the glass there ([ParkShelf]), in pixels. */
    var statusBar by mutableFloatStateOf(0f)
    var foot by mutableFloatStateOf(0f)

    /** How far the window's foot is on its way to be the status bar's glass, from 0, the window's still, to 1. */
    val morph: Float
        get() {
            if (edge.isSide || statusBar == 0f) return 0f
            if (park.drawnOut == 1f) return 1f
            val way = minOf(with(park.density) { MORPH.toPx() }, park.wholeWay * MORPH_MOST)
            return if (way <= 0f) 0f else (1f - park.reach / way).coerceIn(0f, 1f)
        }

    /** How much of the status bar has its glass, from 0 to 1: the window's foot goes up over it. */
    val shelf: Float
        get() =
            when {
                edge.isSide -> 0f
                park.drawnOut == 1f -> 1f
                morph == 0f -> 0f
                else -> ((statusBar - park.reach + foot) / statusBar).coerceIn(0f, 1f)
            }

    /** The same, as much of it as is to be seen while the window comes and goes. */
    val shelfInSight: Float get() = shelf * sight.coerceIn(0f, 1f)

    /** Whether the status bar's icons lie on its glass rather than on the page. */
    val isUnderStatusBar: Boolean get() = presence.targetState && shelf >= HALF

    /** Its handle: how wide that is, how far from the middle of the edge, and how far a swipe has it. */
    var handleWidth by mutableIntStateOf(0)
    var handleShift by mutableFloatStateOf(0f)
    val swipe = SlideAway()

    /** Whether it is parked for good at the top, in sight, with no finger on its handle. */
    private val isSettledAtTop: Boolean
        get() = isParkedAtTop && park.out == 1f && sight == 1f && swipe.by == 0f

    /** Whether the [ParkShelf] of [other], which has the say, is there for its handle too. */
    fun isOnShelfOf(other: EdgeWindowState?): Boolean =
        other != null && !hasShelf && other.hasShelf && isSettledAtTop && other.isSettledAtTop

    /** Of two windows with handles at the top, the one whose shelf they both hang from. */
    var hasShelf by mutableStateOf(false)

    /** Whether its handle hangs from the top of the screen, down to [PARK_HANDLE_DEPTH] below the status bar. */
    val isParkedAtTop: Boolean get() = edge == ScreenEdge.Top && park.parked && presence.targetState

    /** Where it stands, parked or not, in the pixels of the screen. */
    var rest by mutableStateOf(Rect.Zero)
        private set

    /** Where it is drawn. */
    val bounds: Rect get() = rest.translate(park.offset + crossing)

    /** How far it is from its place on its way over from the other side. */
    val crossing: Offset get() = crossedFrom?.let { Offset((it - rest.left) * crossingLeft, 0f) } ?: Offset.Zero

    /** The share of that way it has yet to go. */
    var crossingLeft by mutableFloatStateOf(0f)
        private set
    private var crossedFrom by mutableStateOf<Float?>(null)
    private var cross: Job? = null

    /** Has it go over to the side it is given now from where it is drawn. Asked for before that side is laid out. */
    internal fun crossOver(
        scope: CoroutineScope,
        motion: FetchMotion,
    ) {
        crossedFrom = bounds.left
        crossingLeft = 1f
        cross?.cancel()
        cross =
            scope.launch {
                animate(1f, 0f, animationSpec = motion.pane(FetchMotion.FRACTION_THRESHOLD)) { value, _ ->
                    crossingLeft = value
                }
                crossedFrom = null
            }
    }

    /** Whether it is on the screen, by how far. */
    val presence = MutableTransitionState(false)

    /**
     * What is to be in it is on the screen already, about where it opens: it opens there, and only what goes with that
     * fades in.
     */
    var opensInPlace by mutableStateOf(false)
        internal set

    /** Whether any of it may be on the screen: it is there, or still on its way in or out. */
    val isThere: Boolean
        get() = opensInPlace || presence.currentState || presence.targetState || !presence.isIdle

    /** How much of it is to be seen while it comes and goes, from 0 to 1, and how far from its place it is then. */
    val sight: Float get() = sightOf.value
    val slide: Offset get() = if (opensInPlace) Offset.Zero else edge.toward(slideOf.value * edge.outward)
    internal var sightOf: State<Float> = mutableFloatStateOf(0f)
    internal var slideOf: State<Float> = mutableFloatStateOf(0f)

    /** Its room along the way it is parked, while no keyboard takes any of it. */
    private var length by mutableFloatStateOf(0f)
    private var least = 0f
    private var most = 0f
    private var first = 0f
    private var breadth = 0f

    /** How far it reached as the finger on it now took it to resize it, or null without one. */
    private var held by mutableStateOf<Float?>(null)
    private var isDragged by mutableStateOf(false)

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
        this.first = first
        this.breadth = breadth
        rest = restAt(edge, room, clear, breadth, least, first, most)
    }

    /** Where it would stand at [edge], given what [place] is, without having it go there. */
    fun restAt(
        edge: ScreenEdge,
        room: Rect,
        clear: Size,
        breadth: Float,
        least: Float,
        first: Float,
        most: Float,
    ): Rect {
        val reach = reachIn(edge.isSide, if (edge.isSide) clear.width else clear.height, least, first, most)
        return edgeWindowRest(edge, room, reach, breadth)
    }

    private fun chosenReach(): Float = reachIn(edge.isSide, length, least, first, most)

    /** How far a window at a side or not reaches in [length] of room: as far as the user has made it, or the [first] time. */
    private fun reachIn(
        isSide: Boolean,
        length: Float,
        least: Float,
        first: Float,
        most: Float,
    ): Float {
        val largest = most.coerceIn(minOf(least, length), length)
        return (chosen[isSide]?.let { it * length } ?: first).coerceIn(minOf(least, largest), largest)
    }

    /**
     * How large to lay out what is in it, in [room]: what takes long to lay out, as a page does, keeps its size
     * while a finger resizes the window, and is only cut off or followed by its own color meanwhile.
     */
    fun settledSize(room: Rect): Size =
        edgeWindowRest(edge, room, held?.takeIf { isResizing } ?: chosenReach(), breadth).size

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

            private fun take() {
                if (!isResizing) held = from
                isDragged = true
            }

            override fun drag(delta: Float) {
                take()
                wanted = (wanted - delta * edge.outward).coerceAtMost(most)
                resizeTo(wanted)
                val out = (least - wanted).coerceAtLeast(0f)
                park.drag((out - past) * edge.outward)
                past = out
            }

            override fun release(velocity: Float) {
                val goes = past > 0f || park.isFlungOut(velocity)
                before = from.takeIf { goes }
                isDragged = false
                park.letGo(velocity, moved = goes)
            }

            override fun callOff() {
                park.callOff()
                if (wanted != from) resizeTo(from)
                isDragged = false
            }
        }

    /** Out of sight, it takes the size again that it had before it was made small on its way out. */
    fun onParked() {
        before?.let(::resizeTo)
        before = null
        held = null
    }

    /** Whether a finger is making it larger or smaller, or has it on its way out by that. */
    val isResizing: Boolean get() = held != null && (isDragged || park.out > 0f)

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

        /** How far from the top its foot begins to become the status bar's glass, and the most of its way that may be. */
        private val MORPH = 200.dp
        private const val MORPH_MOST = 0.75f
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
 * The state of a window that is [open] at an [edge], or [parked] over it, and out of the way while [aside]. It crosses the
 * screen to the other side, and goes over to any other edge, as in a fold, without a move, parked or not as it was. [back]
 * has it lean out as far as the gesture is.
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
    val scope = rememberCoroutineScope()
    val motion = FetchTheme.motion
    // What the state has is the edge until now.
    val crosses = edge.isSide && state.edge.isSide && edge != state.edge
    SideEffect {
        if (crosses && open && !aside && !still && park.out == 0f && state.presence.currentState) {
            state.crossOver(scope, motion)
        }
        state.isAside = aside
        state.presence.targetState = open && !aside
        if (!open || aside) state.opensInPlace = false
        park.lean = { if (still) 0f else back.progress * EdgeWindowState.BACK_LEAN }
    }
    val transition = rememberTransition(state.presence, label = "edgeWindow")
    val travel = with(LocalDensity.current) { TRAVEL.toPx() }
    state.sightOf = transition.animateFloat({ motion.quick() }, label = "sight") { if (it) 1f else 0f }
    state.slideOf = transition.animateFloat({ motion.sheet(1f) }, label = "slide") { if (it || still) 0f else travel }
    LaunchedEffect(state) { snapshotFlow { park.out == 1f }.collect { if (it) state.onParked() } }
    LaunchedEffect(state) {
        snapshotFlow { state.presence.isIdle && state.presence.currentState }
            .filter { it }
            .collect { state.opensInPlace = false }
    }
    val isGone = !open && state.presence.isIdle && !state.presence.currentState
    LaunchedEffect(state, isGone) {
        if (!isGone) return@LaunchedEffect
        park.reset()
        state.swipe.by = 0f
    }
    return state
}

/** How far from its place a window comes in as it fades in, and goes. */
private val TRAVEL = 160.dp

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
