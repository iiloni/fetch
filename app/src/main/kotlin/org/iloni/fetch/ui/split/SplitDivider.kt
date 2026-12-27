package org.iloni.fetch.ui.split

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import org.iloni.fetch.R
import org.iloni.fetch.browser.SplitSlot
import org.iloni.fetch.core.design.FetchPopover
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.core.design.fetchPopover
import org.iloni.fetch.core.design.rememberFetchPopover
import org.iloni.fetch.ui.BackPreviewSurface
import org.iloni.fetch.ui.BackStep
import org.iloni.fetch.ui.BackStepHandler
import org.iloni.fetch.ui.DismissScrim
import org.iloni.fetch.ui.consumeTaps
import org.iloni.fetch.ui.holdToName
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.rememberBackPreview
import org.iloni.fetch.ui.rememberHoldToName
import kotlin.math.roundToInt

@Immutable
internal data class SplitActions(
    val onRatio: (Float) -> Unit,
    val onSwap: () -> Unit,
    /** Leaves the split view with the pane on that side on screen. The other tab stays open. */
    val onKeep: (SplitSlot) -> Unit,
    /** The focused pane into a window over the other one. */
    val onFloat: () -> Unit,
)

/**
 * The handle between the panes, slim enough to stand clear of both. Dragged, it resizes them, ticking
 * as a pane is about to close and where the middle holds it; past that, letting go leaves the other
 * pane alone on screen. Tapped, it grows into a glass pill along the divider with three buttons, swap the
 * panes, float the focused one and end the split view, whose names show while one is held. Assistive technology moves it as a
 * slider, and has the same actions on it. Between panes one above the other all of it lies down.
 */
@Composable
internal fun SplitDivider(
    view: SplitView,
    visible: Boolean,
    focused: SplitSlot,
    actions: SplitActions,
    modifier: Modifier = Modifier,
) {
    val motion = FetchTheme.motion
    var open by remember { mutableStateOf(false) }
    if (!visible) open = false
    val back = rememberBackPreview()
    val menu = rememberFetchPopover(open, back = { back.progress })
    // The button whose name shows.
    var named by remember { mutableStateOf<SplitOption?>(null) }
    Box(modifier.fillMaxSize()) {
        if (open) DismissScrim({ open = false }, Modifier.testTag(SPLIT_MENU_SCRIM_TAG))
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(motion.quick()),
            exit = fadeOut(motion.quick()),
        ) {
            Box(Modifier.fillMaxSize()) {
                // Another one where the panes lie the other way: a drag does not go on through a fold.
                key(view.room.axis) { Grip(view, menu, focused, actions, onOpen = { open = it }) }
                // Over the grip, whose touch area is as large as the pill.
                if (menu.isPresent) {
                    BackPreviewSurface(back, open)
                    SplitPill(
                        view = view,
                        menu = menu,
                        focused = focused,
                        actions = actions,
                        onDone = { open = false },
                        onName = { option, show ->
                            if (show) {
                                named = option
                            } else if (named == option) {
                                named = null
                            }
                        },
                    )
                }
                SplitTooltip(view, named.takeIf { open })
            }
        }
        BackStepHandler(BackStep(back) { open = false }.takeIf { open })
    }
}

/** One button of the pill the handle grows into. */
private enum class SplitOption(
    val icon: ImageVector,
    @param:StringRes private val across: Int,
    @param:StringRes private val down: Int,
    val tag: String,
    /** Drawn for panes side by side: turned, they are one above the other. */
    val turns: Boolean = true,
) {
    Swap(FetchIcons.Swap, R.string.split_swap, R.string.split_swap_down, SPLIT_SWAP_TAG),
    Float(
        FetchIcons.FloatingWindow,
        R.string.floating_window,
        R.string.floating_window,
        SPLIT_FLOAT_TAG,
        turns = false,
    ),
    Exit(FetchIcons.SplitExit, R.string.split_exit, R.string.split_exit, SPLIT_EXIT_TAG),
    ;

    @StringRes
    fun label(axis: SplitAxis): Int = if (axis == SplitAxis.Across) across else down
}

/** [along] the divider and [across] it: upright between panes side by side, lying down between the others. */
private fun SplitAxis.sizeOf(
    along: Dp,
    across: Dp,
): DpSize = if (this == SplitAxis.Across) DpSize(across, along) else DpSize(along, across)

/** What the handle opens into: it starts as large as the handle, under it, and grows from there. */
@Composable
private fun SplitPill(
    view: SplitView,
    menu: FetchPopover,
    focused: SplitSlot,
    actions: SplitActions,
    onDone: () -> Unit,
    onName: (option: SplitOption, show: Boolean) -> Unit,
) {
    val title = stringResource(R.string.split_menu)
    val grows = !FetchTheme.motion.reducedMotion
    val line = FetchTheme.colors.contentMuted
    val axis = view.room.axis
    val size = axis.sizeOf(PILL_LENGTH, PILL_DEPTH)

    @Composable
    fun Buttons() {
        SplitOption.entries.forEach { option ->
            SplitButton(
                option = option,
                axis = axis,
                enabled = menu.isOpen,
                onClick = {
                    onDone()
                    when (option) {
                        SplitOption.Swap -> actions.onSwap()
                        SplitOption.Float -> actions.onFloat()
                        SplitOption.Exit -> actions.onKeep(focused)
                    }
                },
                onName = { onName(option, it) },
            )
        }
    }
    Box(
        Modifier
            .onDivider(view)
            .then(
                if (grows) {
                    Modifier.grownFromHandle(
                        menu,
                        axis,
                    )
                } else {
                    Modifier.fetchPopover(menu) { TransformOrigin.Center }
                },
            ).fetchGlassThick(FetchTheme.glass, CircleShape)
            .clip(CircleShape)
            // The handle it grows out of, giving way to the buttons.
            .drawBehind {
                drawHandle(
                    line,
                    axis.sizeOf(HANDLE_LENGTH, HANDLE_DEPTH),
                    (1f - menu.grown / REVEAL_FROM).coerceIn(0f, 1f),
                )
            }.consumeTaps()
            .semantics { paneTitle = title }
            .testTag(SPLIT_MENU_TAG),
        contentAlignment = Alignment.Center,
    ) {
        val inside =
            Modifier
                // At its full size from the start: the pill uncovers the buttons rather than squeezing them.
                .requiredSize(size)
                .graphicsLayer { alpha = if (grows) menu.revealed else 1f }
                .padding(PILL_INSET)
        if (axis == SplitAxis.Across) Column(inside) { Buttons() } else Row(inside) { Buttons() }
    }
}

/** Held, or under a mouse, it says what it does ([onName]); let go of then, it does nothing. */
@Composable
private fun SplitButton(
    option: SplitOption,
    axis: SplitAxis,
    enabled: Boolean,
    onClick: () -> Unit,
    onName: (Boolean) -> Unit,
) {
    val label = stringResource(option.label(axis))
    val hold = rememberHoldToName(onName)
    Box(
        Modifier
            .size(BUTTON_SIZE)
            .clip(CircleShape)
            .holdToName(hold, enabled, onClick)
            .semantics { contentDescription = label }
            .testTag(option.tag),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = option.icon,
            contentDescription = null,
            tint = FetchTheme.colors.content,
            modifier = Modifier.size(22.dp).rotate(if (axis == SplitAxis.Down && option.turns) 90f else 0f),
        )
    }
}

/**
 * The name of the button held, beside the pill: to its right, or where there is no room there, to its left. Over one
 * that lies down, clear of the finger.
 */
@Composable
private fun SplitTooltip(
    view: SplitView,
    named: SplitOption?,
) {
    // Kept for the way out.
    var last by remember { mutableStateOf(named) }
    if (named != null) last = named
    val tooltip = rememberFetchPopover(named != null)
    val option = last ?: return
    if (!tooltip.isPresent) return
    val axis = view.room.axis
    var onRight by remember { mutableStateOf(true) }
    Text(
        text = stringResource(option.label(axis)),
        style = FetchTheme.typography.label,
        color = FetchTheme.colors.content,
        maxLines = 1,
        modifier =
            Modifier
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                    val center = view.area.along(view.liveRatio)
                    val reach = (PILL_DEPTH / 2 + TOOLTIP_GAP).toPx()
                    val button = (option.ordinal - (SplitOption.entries.size - 1) / 2f) * BUTTON_SIZE.toPx()
                    onRight = center + reach + placeable.width <= constraints.maxWidth
                    val x =
                        when {
                            axis == SplitAxis.Down -> (constraints.maxWidth - placeable.width) / 2f + button
                            onRight -> center + reach
                            else -> center - reach - placeable.width
                        }
                    val y =
                        when (axis) {
                            SplitAxis.Down -> center - reach - placeable.height
                            SplitAxis.Across -> (constraints.maxHeight - placeable.height) / 2f + button
                        }
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        placeable.place(x.roundToInt(), y.roundToInt())
                    }
                }.fetchPopover(tooltip) {
                    when {
                        axis == SplitAxis.Down -> TransformOrigin(0.5f, 1f)
                        onRight -> TransformOrigin(0f, 0.5f)
                        else -> TransformOrigin(1f, 0.5f)
                    }
                }.fetchGlassThick(FetchTheme.glass, CircleShape)
                .padding(horizontal = FetchTheme.spacing.md, vertical = FetchTheme.spacing.sm)
                .testTag(SPLIT_TOOLTIP_TAG),
    )
}

/** Centered on the line between the panes, wherever that is. */
private fun Modifier.onDivider(view: SplitView): Modifier =
    layout { measurable, constraints ->
        val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
        val at = view.area.along(view.liveRatio).roundToInt()
        layout(constraints.maxWidth, constraints.maxHeight) {
            if (view.room.axis == SplitAxis.Across) {
                placeable.place(at - placeable.width / 2, (constraints.maxHeight - placeable.height) / 2)
            } else {
                placeable.place((constraints.maxWidth - placeable.width) / 2, at - placeable.height / 2)
            }
        }
    }

private fun Modifier.grownFromHandle(
    menu: FetchPopover,
    axis: SplitAxis,
): Modifier =
    layout { measurable, _ ->
        // The spring goes a little past both ends: never thinner than the handle.
        val grown = menu.grown.coerceAtLeast(0f)
        val size =
            axis.sizeOf(
                along = lerp(HANDLE_LENGTH, PILL_LENGTH, grown),
                across = lerp(HANDLE_DEPTH, PILL_DEPTH, grown),
            )
        val width = size.width.roundToPx()
        val height = size.height.roundToPx()
        val placeable = measurable.measure(Constraints.fixed(width, height))
        layout(width, height) { placeable.place(0, 0) }
    }

/** The buttons come in once the pill is wide enough to hold them, and are gone before it is not. */
private val FetchPopover.revealed: Float get() = ((grown - REVEAL_FROM) / (1f - REVEAL_FROM)).coerceIn(0f, 1f)

@Composable
private fun Grip(
    view: SplitView,
    menu: FetchPopover,
    focused: SplitSlot,
    actions: SplitActions,
    onOpen: (Boolean) -> Unit,
) {
    val haptics = FetchTheme.haptics
    val axis = view.room.axis
    val latest by rememberUpdatedState(actions)
    // The finger's place on the way, in pixels: a share is not the same distance everywhere.
    var at by remember { mutableFloatStateOf(0f) }
    var ratio by remember { mutableFloatStateOf(view.ratio) }
    // What letting go now would do; each change is felt.
    var end by remember { mutableStateOf<DividerEnd?>(null) }
    val interactions = remember { MutableInteractionSource() }

    fun minShare() = view.room.leastShare

    fun feel(next: DividerEnd) {
        val before = end
        val isEven = next == DividerEnd.Keep(0.5f)
        val changed = (before is DividerEnd.Dismiss) != (next is DividerEnd.Dismiss)
        if (before != null && (changed || (isEven && before != next))) haptics.pillSnap()
        end = next
    }

    fun letGo() {
        when (val result = settleDivider(ratio, minShare())) {
            is DividerEnd.Keep -> {
                view.settle(result.ratio)
                latest.onRatio(result.ratio)
            }

            is DividerEnd.Dismiss -> {
                view.settle(ratio)
                latest.onKeep(result.slot.opposite)
            }
        }
        end = null
    }

    // Gone under the finger (a fold, a link from another app), it is never told that the drag ended.
    DisposableEffect(view) { onDispose { view.release() } }

    val label = stringResource(R.string.split_divider)
    val share =
        stringResource(
            if (axis == SplitAxis.Across) R.string.split_share else R.string.split_share_down,
            (view.ratio * 100).roundToInt(),
        )
    val swap = stringResource(SplitOption.Swap.label(axis))
    val float = stringResource(SplitOption.Float.label(axis))
    val exit = stringResource(SplitOption.Exit.label(axis))
    Box(
        Modifier
            .onDivider(view)
            .size(axis.sizeOf(GRIP_LENGTH, GRIP_DEPTH))
            .draggable(
                state =
                    rememberDraggableState { delta ->
                        at += delta
                        ratio = view.area.shareOf(at)
                        view.divide(ratio)
                        feel(settleDivider(ratio, minShare()))
                    },
                orientation = if (axis == SplitAxis.Across) Orientation.Horizontal else Orientation.Vertical,
                interactionSource = interactions,
                onDragStarted = {
                    onOpen(false)
                    ratio = view.ratio
                    at = view.area.along(ratio)
                    end = settleDivider(ratio, minShare())
                    view.divide(ratio)
                },
                onDragStopped = { letGo() },
            ).clickable(interactionSource = null, indication = null, role = Role.Button, onClick = { onOpen(true) })
            .semantics {
                contentDescription = label
                stateDescription = share
                progressBarRangeInfo = ProgressBarRangeInfo(view.ratio, 0f..1f)
                setProgress { asked ->
                    val least = minShare()
                    latest.onRatio(asked.coerceIn(least, 1f - least))
                    true
                }
                customActions =
                    listOf(
                        CustomAccessibilityAction(swap) {
                            latest.onSwap()
                            true
                        },
                        CustomAccessibilityAction(float) {
                            latest.onFloat()
                            true
                        },
                        CustomAccessibilityAction(exit) {
                            latest.onKeep(focused)
                            true
                        },
                    )
            }.testTag(SPLIT_DIVIDER_TAG),
        contentAlignment = Alignment.Center,
    ) {
        // Thicker and longer in the hand.
        val held by animateFloatAsState(if (view.isDividing) 1f else 0f, FetchTheme.motion.bar(), label = "handle")
        val color = FetchTheme.colors.contentMuted
        Box(
            Modifier
                .size(axis.sizeOf(HANDLE_LENGTH_HELD, HANDLE_DEPTH_HELD))
                .drawBehind {
                    if (menu.isPresent) return@drawBehind
                    drawHandle(
                        color = color,
                        handle =
                            axis.sizeOf(
                                along = lerp(HANDLE_LENGTH, HANDLE_LENGTH_HELD, held),
                                across = lerp(HANDLE_DEPTH, HANDLE_DEPTH_HELD, held),
                            ),
                    )
                },
        )
    }
}

/** The handle at rest, around [at], for what stands in for it. */
internal fun DrawScope.drawSplitHandle(
    color: Color,
    axis: SplitAxis,
    at: Offset,
    alpha: Float,
) = drawHandle(color, axis.sizeOf(HANDLE_LENGTH, HANDLE_DEPTH), alpha, at)

private fun DrawScope.drawHandle(
    color: Color,
    handle: DpSize,
    alpha: Float = 1f,
    at: Offset = center,
) {
    val drawn = handle.toSize()
    drawRoundRect(
        color = color,
        topLeft = at - Offset(drawn.width / 2, drawn.height / 2),
        size = drawn,
        cornerRadius = CornerRadius(drawn.minDimension / 2),
        alpha = alpha,
    )
}

// Along the divider and across it, whichever way it lies.
private val GRIP_LENGTH = 112.dp
private val GRIP_DEPTH = 48.dp

/** Clear of the panes on either side of the gap it stands in, also while it is held. */
private val HANDLE_LENGTH = 48.dp
private val HANDLE_DEPTH = 4.dp
private val HANDLE_LENGTH_HELD = 72.dp
private val HANDLE_DEPTH_HELD = 6.dp

private val BUTTON_SIZE = 48.dp
private val PILL_INSET = 4.dp
private val PILL_DEPTH = BUTTON_SIZE + PILL_INSET * 2
private val PILL_LENGTH = BUTTON_SIZE * SplitOption.entries.size + PILL_INSET * 2
private const val REVEAL_FROM = 0.4f

private val TOOLTIP_GAP = 8.dp

const val SPLIT_DIVIDER_TAG = "split_divider"
const val SPLIT_MENU_TAG = "split_menu"
const val SPLIT_MENU_SCRIM_TAG = "split_menu_scrim"
const val SPLIT_SWAP_TAG = "split_swap"
const val SPLIT_FLOAT_TAG = "split_float"
const val SPLIT_EXIT_TAG = "split_exit"
const val SPLIT_TOOLTIP_TAG = "split_tooltip"
