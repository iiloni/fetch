package org.iloni.fetch.ui.window

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animate
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideIn
import androidx.compose.animation.slideOut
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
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
 * The handle keeps out of the way while not [handleShown], and [handleShift] along a side from the middle, for another
 * that is there. At the top it hangs from the middle of the status bar, which has the window's glass meanwhile ([ParkShelf]).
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
    content: @Composable () -> Unit,
) {
    val motion = FetchTheme.motion
    val park = state.park
    val edge = state.edge
    val away =
        with(LocalDensity.current) { edge.toward(TRAVEL.toPx() * edge.outward).round() }
    val screen = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    val statusBar = with(density) { edgeInset(ScreenEdge.Top).toPx() }
    val isJoined by remember(state, statusBar, density) {
        derivedStateOf { !state.edge.isSide && state.isShelfJoined(statusBar, density) }
    }
    AnimatedVisibility(
        visibleState = state.presence,
        modifier = modifier.fillMaxSize(),
        enter =
            fadeIn(motion.quick()) +
                if (motion.reducedMotion) EnterTransition.None else slideIn(motion.sheet()) { away },
        exit =
            fadeOut(motion.quick()) +
                if (motion.reducedMotion) ExitTransition.None else slideOut(motion.sheet()) { away },
    ) {
        val slide = remember(edge, density) { SlideAway(with(density) { SLIDE_AWAY.toPx() }) }
        var handleWidth by remember { mutableIntStateOf(0) }
        Box(Modifier.fillMaxSize().parkingRoom(park)) {
            if (!edge.isSide) {
                ParkShelf(
                    state,
                    statusBar,
                    handleWidth,
                    shown = !state.isAside,
                    slid = { slide.by },
                    alpha = { slide.alpha },
                )
            }
            Box(Modifier.standingAt(state, sizing, barRoom).movedBy(park)) {
                ParkHandle(
                    title = title,
                    park = park,
                    shown = handleShown && !state.isAside,
                    onPull = { park.onPark(false) },
                    onClose = onClose,
                    modifier =
                        Modifier
                            .align(edge.inner)
                            .onSizeChanged { handleWidth = it.width }
                            .then(
                                if (edge.isSide) {
                                    Modifier.offset(y = handleShift)
                                } else {
                                    Modifier.offset {
                                        IntOffset((screen.width / 2f - state.rest.center.x).roundToInt(), 0)
                                    }
                                },
                            ),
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

/** What resizes the window of [state] from its inner edge, and past its least size parks it. */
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
        val line = if (isSide) Modifier.size(LINE_DEPTH, LINE_LENGTH) else Modifier.size(LINE_LENGTH, LINE_DEPTH)
        Box(line.background(FetchTheme.colors.contentMuted.copy(alpha = LINE_ALPHA), CircleShape))
    }
}

/** Lays the window out where [state] is to have it rest, and tells it so. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Modifier.standingAt(
    state: EdgeWindowState,
    sizing: EdgeWindowSizing,
    barRoom: Dp,
): Modifier {
    val spacing = FetchTheme.spacing
    val isSide = state.edge.isSide
    // In line with the bar at a side, and a little wider than it at the top.
    val across = if (isSide) spacing.gutter else spacing.sm
    val top = if (isSide) spacing.pillMargin else spacing.sm
    val gap = if (isSide) 0.dp else spacing.sm
    val clear =
        WindowInsets.systemBarsIgnoringVisibility
            .union(WindowInsets.displayCutout)
            .add(WindowInsets(left = across, top = top, right = across, bottom = barRoom + gap))
    val keyboard = WindowInsets.ime.add(WindowInsets(bottom = spacing.pillMargin))
    // Read while laying out, as the keyboard's height changes with every frame of its way.
    return layout { measurable, constraints ->
        val left = clear.getLeft(this, layoutDirection).toFloat()
        val right = constraints.maxWidth - clear.getRight(this, layoutDirection).toFloat()
        val start = clear.getTop(this).toFloat()
        val foot = constraints.maxHeight - clear.getBottom(this).toFloat()
        val overKeyboard = minOf(foot, constraints.maxHeight - keyboard.getBottom(this).toFloat())
        val room = Size((right - left).coerceAtLeast(0f), (foot - start).coerceAtLeast(0f))
        val sizes = sizing(state.edge, DpSize(room.width.toDp(), room.height.toDp()))
        state.place(
            room = Rect(left, start, left + room.width, maxOf(overKeyboard, start)),
            clear = room,
            breadth = if (isSide) Float.MAX_VALUE else MAX_BREADTH.toPx(),
            least = sizes.least.toPx(),
            first = sizes.first.toPx(),
            most = sizes.most.toPx(),
        )
        val rest = state.rest
        val window =
            measurable.measure(Constraints.fixed(rest.width.roundToInt(), rest.height.roundToInt()))
        layout(constraints.maxWidth, constraints.maxHeight) {
            window.place(rest.left.roundToInt(), rest.top.roundToInt())
        }
    }
}

/** How far a handle has been swiped along its edge, of the way that has it let go of. */
private class SlideAway(
    private val far: Float,
) {
    var by by mutableFloatStateOf(0f)
    val isFar: Boolean get() = abs(by) >= far
    val alpha: Float get() = (1f - abs(by) / (far * 3)).coerceIn(0f, 1f)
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
            alpha = slide.alpha
        }.draggable(
            state = rememberDraggableState { slide.by += it },
            orientation = if (edge.isSide) Orientation.Vertical else Orientation.Horizontal,
            onDragStopped = { velocity ->
                if (slide.isFar || abs(velocity) >= fast) {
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

/** How far from its place a window comes in as it fades in, and goes. */
private val TRAVEL = 160.dp

/** A window at the top is no wider than a sheet. */
private val MAX_BREADTH = 640.dp

private val GRIP_BREADTH = 48.dp
private val GRIP_LENGTH = 72.dp
private val GRIP_FOOT = 20.dp

/** What the grip at a window's foot has of the page below it, and how much of its breadth. */
private val GRIP_BELOW = 28.dp
private val GRIP_REACH = 120.dp
private val LINE_LENGTH = 36.dp
private val LINE_DEPTH = 4.dp
private const val LINE_ALPHA = 0.5f

/** What one step of assistive technology makes of its size, of the room there is. */
private const val STEP = 0.15f

/** How far a handle is swiped to be let go of, or how fast (per second). */
private val SLIDE_AWAY = 48.dp
private val SLIDE_VELOCITY = 800.dp

const val WINDOW_GRIP_TAG = "window_grip"
