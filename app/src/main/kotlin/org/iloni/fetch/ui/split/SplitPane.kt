package org.iloni.fetch.ui.split

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.iloni.fetch.browser.SplitSlot
import org.iloni.fetch.core.design.FetchGlassMode
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.tier.LayoutTier
import org.iloni.fetch.tier.WindowGeometry
import kotlin.math.roundToInt

/** What [window] in [tier] gives two panes, over a bar [barHeight] tall. */
@Composable
internal fun rememberSplitRoom(
    tier: LayoutTier,
    window: WindowGeometry,
    barHeight: Dp,
): SplitRoom {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val bars = WindowInsets.systemBarsIgnoringVisibility
    val sides = bars.union(WindowInsets.displayCutout)
    val left = sides.getLeft(density, direction)
    val right = sides.getRight(density, direction)
    val top = bars.getTop(density)
    val foot = with(density) { bars.getBottom(this).toDp() } + barHeight + FetchTheme.spacing.pillMargin * 2
    return remember(tier, window, density, left, right, top, foot) {
        with(density) {
            SplitRoom.of(
                tier,
                SplitWindow(
                    width = window.widthDp,
                    height = window.heightDp,
                    insetLeft = left.toDp().value,
                    insetTop = top.toDp().value,
                    insetRight = right.toDp().value,
                    foot = foot.value,
                ),
            )
        }
    }
}

/** Tells [view] how large the page area is, and what is around the panes in it. */
@Composable
internal fun Modifier.splitArea(view: SplitView): Modifier {
    val room = view.room
    val insets = WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout)
    val top = WindowInsets.systemBarsIgnoringVisibility
    val corner = FetchTheme.shapes.radii.card
    return layout { measurable, constraints ->
        view.area =
            PaneArea(
                width = constraints.maxWidth.toFloat(),
                height = constraints.maxHeight.toFloat(),
                insetLeft = insets.getLeft(this, layoutDirection).toFloat(),
                insetTop = top.getTop(this).toFloat(),
                insetRight = insets.getRight(this, layoutDirection).toFloat(),
                margin = room.margin.dp.toPx(),
                gap = room.gap.dp.toPx(),
                corner = corner.toPx(),
                axis = room.axis,
                foot = room.foot.dp.toPx(),
            )
        val placeable = measurable.measure(constraints)
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }
}

/**
 * Lays the page out in its pane of [view] and draws it where [motion] has it: scaled, cut to round
 * corners, and veiled in Fetch's background while it is not at the width it was laid out for, unless
 * [paneBlur] blurs it. The focused pane is ringed in the accent, if [isPaired] with another. A page on [side] null fills the
 * screen, untouched unless a tab is dragged over it. Where a page ends before its pane does, [ground] goes on
 * below it until it is laid out anew.
 */
@Composable
internal fun Modifier.splitPane(
    view: SplitView,
    motion: PaneMotion,
    side: SplitSlot?,
    isActive: Boolean,
    isClosing: Boolean,
    isPrivate: Boolean,
    ground: () -> Color? = { null },
    isPaired: Boolean = true,
): Modifier {
    val colors = FetchTheme.colors
    val blurs = FetchTheme.glass.mode == FetchGlassMode.Blur
    val reduced = FetchTheme.motion.reducedMotion
    val rest = view.restOf(side, isActive)
    val veil = if (isPrivate) colors.privateSurface else colors.background
    val ringColor = if (isPrivate) colors.privateAccent else colors.accent
    val ring =
        animateFloatAsState(
            if (side != null && isPaired && isActive && !view.isMaximized) 1f else 0f,
            FetchTheme.motion.quick(),
            label = "paneRing",
        )

    fun target() = view.targetOf(side, isActive, isClosing)

    fun frame() = motion.frameIn(view, side, isActive, isClosing)

    return layout { measurable, constraints ->
        val bounds = rest?.let(view.area::bounds)
        val width = bounds?.width?.roundToInt() ?: constraints.maxWidth
        val height = bounds?.height?.roundToInt() ?: constraints.maxHeight
        val placeable = measurable.measure(Constraints.fixed(width.coerceAtLeast(0), height.coerceAtLeast(0)))
        layout(constraints.maxWidth, constraints.maxHeight) {
            placeable.placeWithLayer(bounds?.left?.roundToInt() ?: 0, bounds?.top?.roundToInt() ?: 0) {
                val frame = frame() ?: return@placeWithLayer
                scaleX = frame.scale
                scaleY = frame.scale
                transformOrigin =
                    TransformOrigin(
                        if (width > 0) frame.pivot.x / width else 0.5f,
                        if (height > 0) frame.pivot.y / height else 0.5f,
                    )
                translationX = frame.shift.x
                translationY = frame.shift.y
                shape = PaneShape(frame.clip)
                clip = true
            }
        }
    }.drawWithContent {
        val frame = frame()
        if (frame != null && frame.clip.bottom > size.height) {
            val below = Size(size.width, frame.clip.bottom - size.height)
            drawRect(ground() ?: veil, topLeft = Offset(0f, size.height), size = below)
        }
        drawContent()
        if (frame == null) return@drawWithContent
        val soft = if (blurs || reduced) 0f else motion.softness(frame)
        if (soft > 0f) drawRect(veil, alpha = soft * VEIL_ALPHA)
        val clip = frame.clip

        fun outline(
            width: Float,
            color: Color,
            alpha: Float,
        ) {
            // As wide on the screen however the page is scaled, and inside its edge.
            val drawn = width / frame.scale
            val size = Size(clip.width - drawn, clip.height - drawn)
            if (size.minDimension <= 0f) return
            drawRoundRect(
                color = color,
                topLeft = Offset(clip.left + drawn / 2, clip.top + drawn / 2),
                size = size,
                cornerRadius = CornerRadius((clip.topLeftCornerRadius.x - drawn / 2).coerceAtLeast(0f)),
                alpha = alpha,
                style = Stroke(drawn),
            )
        }
        outline(1.dp.toPx(), colors.border, motion.poseIn(view, target()).card.coerceIn(0f, 1f))
        if (ring.value > 0f) outline(PANE_RING.toPx(), ringColor, ring.value)
    }.then(
        if (rest == null) {
            Modifier
        } else {
            // A pane is clear of the system's bars already: a page of Fetch's own in it is, too. The upper one
            // ends above those at the window's foot, and the keyboard.
            val isAbove = view.room.axis == SplitAxis.Down && side == SplitSlot.First
            val sides = WindowInsetsSides.Top + WindowInsetsSides.Horizontal
            Modifier
                .consumeWindowInsets(
                    WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout).only(sides),
                ).then(
                    if (isAbove) {
                        Modifier.consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
                    } else {
                        Modifier
                    },
                )
        },
    )
}

/**
 * Blurs the page itself while [splitPane] draws it at another width than it was laid out for. Its own
 * modifier, on just the page: blurred along with the empty strip beside or above it, its edge would wash out.
 */
@Composable
internal fun Modifier.paneBlur(
    view: SplitView,
    motion: PaneMotion,
    side: SplitSlot?,
    isActive: Boolean,
    isClosing: Boolean,
): Modifier {
    if (FetchTheme.glass.mode != FetchGlassMode.Blur || FetchTheme.motion.reducedMotion) return this
    return graphicsLayer {
        val radius = motion.softness(motion.frameIn(view, side, isActive, isClosing)) * MAX_BLUR.toPx()
        // Clamped, so the page's edges stay solid instead of fading into the blur.
        renderEffect = if (radius >= 1f) BlurEffect(radius, radius, TileMode.Clamp) else null
    }
}

/** Null for a page that simply fills the screen: there is nothing to do to it. */
private fun PaneMotion.frameIn(
    view: SplitView,
    side: SplitSlot?,
    isActive: Boolean,
    isClosing: Boolean,
): PaneFrame? {
    val rest = view.restOf(side, isActive)
    val pose = poseIn(view, view.targetOf(side, isActive, isClosing))
    return if (rest == null && pose == PanePose.Full) null else view.area.frame(rest, pose)
}

/** How far the page is from looking as it is, from 0 to 1. */
private fun PaneMotion.softness(frame: PaneFrame?): Float =
    if (frame == null) 0f else maxOf(frame.strain, haze).coerceIn(0f, 1f)

/**
 * Gives the pane, or another page that shares the screen, the focus as soon as it is touched, and before what the
 * touch does in it, or when a keyboard moves into it. Losing the focus, it lets go of the keys: they go where the
 * bar acts. A page alone on the screen has no [tag].
 */
@Composable
internal fun Modifier.focusesPane(
    tag: String?,
    isActive: Boolean,
    title: String,
    onFocus: () -> Unit,
): Modifier {
    val focus = LocalFocusManager.current
    val inputMode = LocalInputModeManager.current
    val latest by rememberUpdatedState(onFocus)
    val waiting = tag != null && !isActive
    val isWaiting by rememberUpdatedState(waiting)
    var hasFocus by remember { mutableStateOf(false) }
    var letsGo by remember { mutableStateOf(false) }
    LaunchedEffect(waiting) {
        if (!waiting || !hasFocus) return@LaunchedEffect
        // Used by keyboard, Android gives the focus to the first that can have it at once, often this pane again.
        letsGo = true
        focus.clearFocus(force = true)
        letsGo = false
    }
    return onFocusChanged {
        val gained = it.hasFocus && !hasFocus
        hasFocus = it.hasFocus
        if (gained && isWaiting && !letsGo && inputMode.inputMode == InputMode.Keyboard) latest()
    }.then(
        if (tag == null) {
            Modifier
        } else {
            Modifier
                .semantics {
                    paneTitle = title
                    testTag = tag
                }.pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        if (isWaiting) latest()
                    }
                }
        },
    )
}

private class PaneShape(
    private val clip: RoundRect,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline = Outline.Rounded(clip)

    override fun equals(other: Any?): Boolean = other is PaneShape && other.clip == clip

    override fun hashCode(): Int = clip.hashCode()
}

/** The ring of the pane with the focus. */
internal val PANE_RING = 2.dp

/** Enough that a page's text becomes color alone. */
private val MAX_BLUR = 24.dp
private const val VEIL_ALPHA = 0.88f

const val SPLIT_FIRST_TAG = "split_first"
const val SPLIT_SECOND_TAG = "split_second"
