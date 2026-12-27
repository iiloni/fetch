package org.iloni.fetch.ui.window

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.toSize
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlassFade
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A window called [title] where [state] has it, with a [handle] at the edge while it is parked. What is around it stays in
 * use: nothing lies under it. It stands clear of the system's bars, of the [barRoom] the browser's bar takes and of the
 * keyboard. At a side its inner edge resizes it; at the top its [content] has an [EdgeWindowGrip] at its foot.
 *
 * The handle keeps out of the way while not [handleShown], and [handleShift] along the edge from the middle, for another
 * that is there. At the top the last [foot] of the window becomes the status bar's glass, from whose middle the handle hangs
 * ([ParkShelf]): a window that is glass all over [leavesFootToShelf], and one with glass only there has none of its own then.
 * [beside] is the window whose handle may hang there too. Assistive technology has [pullLabel] and [closeLabel] for it.
 * The [content] leaves the composition with the window, so what is to outlast that is kept elsewhere.
 */
@Composable
internal fun EdgeWindow(
    state: EdgeWindowState,
    title: String,
    sizing: EdgeWindowSizing,
    barRoom: Dp,
    onClose: () -> Unit,
    handle: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    handleShown: Boolean = true,
    handleShift: Dp = 0.dp,
    beside: EdgeWindowState? = null,
    overKeyboard: Dp = FetchTheme.spacing.pillMargin,
    foot: Dp = FetchTheme.shapes.radii.dockedSheet,
    pullLabel: String = stringResource(R.string.library_pull_out),
    closeLabel: String = stringResource(R.string.library_close),
    content: @Composable () -> Unit,
) {
    val motion = FetchTheme.motion
    val park = state.park
    val edge = state.edge
    val screen = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    val statusBar = with(density) { edgeInset(ScreenEdge.Top).toPx() }
    state.statusBar = statusBar
    state.foot = with(density) { foot.toPx() }
    val isJoined by remember(state) { derivedStateOf { state.morph > 0f } }
    // One shelf for both of two handles there: a second glass over the same strip would show.
    val isOnOther by remember(state, beside) { derivedStateOf { state.isOnShelfOf(beside) } }
    val hasOther by remember(state, beside) { derivedStateOf { beside?.isOnShelfOf(state) == true } }
    val slide = state.swipe
    val shift = animateDpAsState(handleShift, motion.bar(), label = "handleShift")
    LaunchedEffect(state, edge) { slide.by = 0f }
    if (state.isThere) {
        Box(modifier.fillMaxSize().comesAndGoes(state).parkingRoom(park)) {
            if (!edge.isSide && !isOnOther) {
                ParkShelf(
                    state,
                    shown = handleShown && !state.isAside,
                    beside = beside?.takeIf { hasOther },
                )
            }
            Box(Modifier.standingAt(rememberEdgeWindowPlan(state, sizing, barRoom, overKeyboard)).movedBy(park)) {
                ParkHandle(
                    title = title,
                    pullLabel = pullLabel,
                    closeLabel = closeLabel,
                    park = park,
                    shown = handleShown && !state.isAside,
                    onPull = { park.onPark(false) },
                    onClose = onClose,
                    modifier =
                        Modifier
                            .align(edge.inner)
                            .onSizeChanged { state.handleWidth = it.width }
                            .offset {
                                val along = shift.value.toPx().roundToInt()
                                if (edge.isSide) {
                                    IntOffset(0, along)
                                } else {
                                    state.handleShift = along.toFloat()
                                    IntOffset((screen.width / 2f - state.rest.center.x).roundToInt() + along, 0)
                                }
                            },
                    swipeModifier = Modifier.slidesAway(slide, edge, onClose),
                    glass = !isJoined,
                    content = handle,
                )
                Box(Modifier.fillMaxSize().parkedAway(park.parked).fetchGlassFade { park.alpha }) { content() }
                if (!park.parked && state.canResize) {
                    // Partly over the page, so that it is no harder to hit than any other control.
                    if (edge.isSide) {
                        EdgeWindowGrip(
                            state,
                            Modifier.align(edge.inner).absoluteOffset(x = -GRIP_BREADTH / 2 * edge.outward),
                        )
                    } else {
                        Box(
                            Modifier
                                .align(edge.inner)
                                .offset(y = GRIP_BELOW)
                                .size(GRIP_REACH, GRIP_BELOW)
                                .draggedBy(state.resizing),
                        )
                    }
                }
            }
        }
    }
}

/**
 * What resizes the window of [state] from its inner edge, and past its least size parks it. At a side it lies on the
 * window's outline, and is as strong as text to be seen there.
 */
@Composable
internal fun EdgeWindowGrip(
    state: EdgeWindowState,
    modifier: Modifier = Modifier,
) {
    val isSide = state.edge.isSide
    val label = stringResource(R.string.window_resize)
    val larger = stringResource(if (isSide) R.string.window_wider else R.string.window_taller)
    val smaller = stringResource(if (isSide) R.string.window_narrower else R.string.window_shorter)
    Box(
        modifier
            .then(if (isSide) Modifier.size(GRIP_BREADTH, GRIP_LENGTH) else Modifier.fillMaxWidth().height(GRIP_FOOT))
            .draggedBy(state.resizing)
            .semantics {
                contentDescription = label
                customActions =
                    listOf(larger to STEP, smaller to -STEP).map { (name, step) ->
                        CustomAccessibilityAction(name) {
                            state.resizeBy(step)
                            true
                        }
                    }
            }.testTag(WINDOW_GRIP_TAG),
        contentAlignment = Alignment.Center,
    ) {
        val colors = FetchTheme.colors
        if (isSide) {
            Box(
                Modifier
                    // It is on the window's other side at once as that crosses the screen, and shows as it gets there.
                    .graphicsLayer { alpha = (1f - state.crossingLeft).coerceIn(0f, 1f) }
                    .size(LINE_DEPTH, LINE_LENGTH)
                    .background(colors.content, CircleShape)
                    .testTag(WINDOW_LINE_TAG),
            )
        } else {
            Box(
                Modifier
                    // Gone before the window's foot is the status bar's glass.
                    .graphicsLayer { alpha = (1f - state.park.drawnOut / LINE_GONE).coerceIn(0f, 1f) }
                    .size(LINE_LENGTH, LINE_DEPTH)
                    .background(colors.contentMuted.copy(alpha = LINE_ALPHA), CircleShape),
            )
        }
    }
}

/** Has the window come in from its edge, and go there, as [EdgeWindowState.presence] has it, and cross to the other side. */
private fun Modifier.comesAndGoes(state: EdgeWindowState): Modifier =
    layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        layout(placeable.width, placeable.height) {
            placeable.placeWithLayer((state.slide + state.crossing).round()) { alpha = state.sight.coerceIn(0f, 1f) }
        }
    }

/**
 * Where the window of [state] is to rest on the screen, from all that has a say in it. Whatever is laid out with the window,
 * though it is drawn elsewhere, asks its own plan ([settle]) for the same frame's answer.
 */
@Stable
internal class EdgeWindowPlan(
    val state: EdgeWindowState,
    private val sizing: EdgeWindowSizing,
    private val clear: WindowInsets,
    private val keyboard: WindowInsets,
    private val margin: Dp,
    private val density: Density,
    private val direction: LayoutDirection,
) {
    private var screen by mutableStateOf(IntSize.Zero)

    /** The room above a [keyboard] that high, in pixels, and all there is without one. */
    private fun roomOver(
        keyboard: Int,
        screen: IntSize = this.screen,
    ): Rect =
        with(density) {
            val room = clearOf(screen.toSize())
            if (keyboard <= 0) return room
            val above = minOf(room.bottom, screen.height - keyboard - margin.toPx())
            room.copy(bottom = maxOf(above, room.top))
        }

    /** Has the window rest where it is to in a [screen] that large, as it is laid out or something that goes with it is. */
    fun settle(screen: IntSize): Rect =
        with(density) {
            this@EdgeWindowPlan.screen = screen
            val room = roomOver(0)
            val sizes = sizing(state.edge, DpSize(room.width.toDp(), room.height.toDp()))
            state.place(
                room = roomOver(keyboard.getBottom(this)),
                clear = room.size,
                breadth = breadthAt(state.edge),
                least = sizes.least.toPx(),
                first = sizes.first.toPx(),
                most = sizes.most.toPx(),
            )
            state.rest
        }

    /**
     * Where the window would rest at [edge] of a [screen] that large, for what goes there ahead of it, over a [keyboard]
     * that high, by default the one that is there. Nothing is settled by asking, so it can be done while drawing.
     */
    fun restAt(
        edge: ScreenEdge,
        screen: IntSize,
        keyboard: Int = this.keyboard.getBottom(density),
    ): Rect =
        with(density) {
            val room = roomOver(0, screen)
            val sizes = sizing(edge, DpSize(room.width.toDp(), room.height.toDp()))
            state.restAt(
                edge = edge,
                room = roomOver(keyboard, screen),
                clear = room.size,
                breadth = breadthAt(edge),
                least = sizes.least.toPx(),
                first = sizes.first.toPx(),
                most = sizes.most.toPx(),
            )
        }

    private fun clearOf(screen: Size): Rect =
        with(density) {
            val left = clear.getLeft(this, direction).toFloat()
            val top = clear.getTop(this).toFloat()
            Rect(
                left,
                top,
                maxOf(screen.width - clear.getRight(this, direction), left),
                maxOf(screen.height - clear.getBottom(this), top),
            )
        }

    private fun breadthAt(edge: ScreenEdge): Float =
        if (edge.isSide) Float.MAX_VALUE else with(density) { MAX_BREADTH.toPx() }

    /** What the contents of the window are laid out for over a [keyboard] that high ([EdgeWindowState.settledSize]). */
    fun settledSize(keyboard: Int = 0): Size = state.settledSize(roomOver(keyboard))
}

/** The [EdgeWindowPlan] of [state] over a bar that takes [barRoom], and [overKeyboard] above the keyboard. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun rememberEdgeWindowPlan(
    state: EdgeWindowState,
    sizing: EdgeWindowSizing,
    barRoom: Dp,
    overKeyboard: Dp = FetchTheme.spacing.pillMargin,
): EdgeWindowPlan {
    val spacing = FetchTheme.spacing
    val isSide = state.edge.isSide
    // In line with the bar at a side, and a little wider than it at the top.
    val across = if (isSide) spacing.gutter else spacing.sm
    val top = if (isSide) spacing.pillMargin else spacing.sm
    val gap = if (isSide) 0.dp else spacing.sm
    val bars = WindowInsets.systemBarsIgnoringVisibility
    val cutout = WindowInsets.displayCutout
    val ime = WindowInsets.ime
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val bottom = barRoom + gap
    return remember(state, sizing, bars, cutout, ime, across, top, bottom, overKeyboard, density, direction) {
        val around = WindowInsets(left = across, top = top, right = across, bottom = bottom)
        EdgeWindowPlan(state, sizing, bars.union(cutout).add(around), ime, overKeyboard, density, direction)
    }
}

/** Lays the window out where its [plan] is to have it rest. */
private fun Modifier.standingAt(plan: EdgeWindowPlan): Modifier =
    // Read while laying out, as the keyboard's height changes with every frame of its way.
    layout { measurable, constraints ->
        val rest = plan.settle(IntSize(constraints.maxWidth, constraints.maxHeight))
        val window = measurable.measure(Constraints.fixed(rest.width.roundToInt(), rest.height.roundToInt()))
        layout(constraints.maxWidth, constraints.maxHeight) {
            window.place(rest.left.roundToInt(), rest.top.roundToInt())
        }
    }

/** How far a handle has been swiped along its edge, of the way that has it let go of. */
internal class SlideAway {
    var by by mutableFloatStateOf(0f)

    fun isFar(density: Density): Boolean = abs(by) >= with(density) { SLIDE_AWAY.toPx() }

    fun alpha(density: Density): Float = (1f - abs(by) / (with(density) { SLIDE_AWAY.toPx() } * 3)).coerceIn(0f, 1f)
}

/** Lets a parked window's handle be swiped along the [edge] it is at, which closes the window. */
@Composable
private fun Modifier.slidesAway(
    slide: SlideAway,
    edge: ScreenEdge,
    onClose: () -> Unit,
): Modifier {
    val haptics = FetchTheme.haptics
    val motion = FetchTheme.motion
    val density = LocalDensity.current
    val close by rememberUpdatedState(onClose)
    val fast = with(density) { SLIDE_VELOCITY.toPx() }
    return this
        .graphicsLayer {
            if (edge.isSide) translationY = slide.by else translationX = slide.by
            alpha = slide.alpha(this)
        }.draggable(
            state = rememberDraggableState { slide.by += it },
            orientation = if (edge.isSide) Orientation.Vertical else Orientation.Horizontal,
            onDragStopped = { velocity ->
                if (slide.isFar(density) || abs(velocity) >= fast) {
                    haptics.pillSnap()
                    close()
                } else {
                    animate(slide.by, 0f, animationSpec = motion.quick()) { value, _ ->
                        slide.by = value
                    }
                }
            },
        )
}

/** A window at the top is no wider than a sheet. */
private val MAX_BREADTH = 640.dp

private val GRIP_BREADTH = 48.dp
private val GRIP_LENGTH = 72.dp
private val GRIP_FOOT = 20.dp

/** What the grip at a window's foot has of the page below it, and how much of its breadth. */
private val GRIP_BELOW = 28.dp
internal val GRIP_REACH = 96.dp
private val LINE_LENGTH = 36.dp
private val LINE_DEPTH = 4.dp
private const val LINE_ALPHA = 0.5f

/** The share of the window's way out by which the line at its foot has faded. */
private const val LINE_GONE = 0.2f

/** What one step of assistive technology makes of its size, of the room there is. */
private const val STEP = 0.15f

/** How far a handle is swiped to be let go of, or how fast (per second). */
private val SLIDE_AWAY = 48.dp
private val SLIDE_VELOCITY = 800.dp

const val WINDOW_GRIP_TAG = "window_grip"
const val WINDOW_LINE_TAG = "window_line"
