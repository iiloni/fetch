package org.iloni.fetch.ui.split

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import kotlinx.coroutines.delay
import org.iloni.fetch.R
import org.iloni.fetch.browser.SplitSide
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
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.rememberBackPreview
import kotlin.math.roundToInt

@Immutable
internal data class SplitActions(
    val onRatio: (Float) -> Unit,
    val onSwap: () -> Unit,
    /** Leaves the split view with the pane on that side on screen. The other tab stays open. */
    val onKeep: (SplitSide) -> Unit,
)

/**
 * The handle between the panes, slim enough to stand clear of both. Dragged, it resizes them, ticking
 * as a pane is about to close and where the middle holds it; past that, letting go leaves the other
 * pane alone on screen. Tapped, it grows into an upright glass pill with two buttons, swap sides and
 * end the split view, whose names show while one is held. Assistive technology moves it as a slider,
 * and has the same actions on it.
 */
@Composable
internal fun SplitDivider(
    view: SplitView,
    visible: Boolean,
    focused: SplitSide,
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
                Grip(view, menu, focused, actions, onOpen = { open = it })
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
    @param:StringRes val label: Int,
    val tag: String,
) {
    Swap(FetchIcons.Swap, R.string.split_swap, SPLIT_SWAP_TAG),
    Exit(FetchIcons.SplitExit, R.string.split_exit, SPLIT_EXIT_TAG),
}

/** What the handle opens into: it starts as large as the handle, under it, and grows from there. */
@Composable
private fun SplitPill(
    view: SplitView,
    menu: FetchPopover,
    focused: SplitSide,
    actions: SplitActions,
    onDone: () -> Unit,
    onName: (option: SplitOption, show: Boolean) -> Unit,
) {
    val title = stringResource(R.string.split_menu)
    val grows = !FetchTheme.motion.reducedMotion
    val line = FetchTheme.colors.contentMuted
    Box(
        Modifier
            .onDivider(view)
            .then(if (grows) Modifier.grownFromHandle(menu) else Modifier.fetchPopover(menu) { TransformOrigin.Center })
            .fetchGlassThick(FetchTheme.glass, CircleShape)
            .clip(CircleShape)
            // The handle it grows out of, giving way to the buttons.
            .drawBehind {
                drawHandle(
                    line,
                    HANDLE_WIDTH,
                    HANDLE_HEIGHT,
                    (1f - menu.grown / REVEAL_FROM).coerceIn(0f, 1f),
                )
            }.consumeTaps()
            .semantics { paneTitle = title }
            .testTag(SPLIT_MENU_TAG),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                // At its full size from the start: the pill uncovers the buttons rather than squeezing them.
                .requiredSize(PILL_WIDTH, PILL_HEIGHT)
                .graphicsLayer { alpha = if (grows) menu.revealed else 1f }
                .padding(PILL_INSET),
        ) {
            SplitOption.entries.forEach { option ->
                SplitButton(
                    option = option,
                    enabled = menu.isOpen,
                    onClick = {
                        onDone()
                        when (option) {
                            SplitOption.Swap -> actions.onSwap()
                            SplitOption.Exit -> actions.onKeep(focused)
                        }
                    },
                    onName = { onName(option, it) },
                )
            }
        }
    }
}

/** Held, or under a mouse, it says what it does ([onName]); let go of then, it does nothing. */
@Composable
private fun SplitButton(
    option: SplitOption,
    enabled: Boolean,
    onClick: () -> Unit,
    onName: (Boolean) -> Unit,
) {
    val haptics = FetchTheme.haptics
    val label = stringResource(option.label)
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val hovered by interactions.collectIsHoveredAsState()
    var held by remember { mutableStateOf(false) }
    LaunchedEffect(held, pressed) {
        if (held && !pressed) {
            delay(TOOLTIP_LINGER_MS)
            held = false
        }
    }
    val latestOnName by rememberUpdatedState(onName)
    LaunchedEffect(held || hovered) { latestOnName(held || hovered) }
    Box(
        Modifier
            .size(BUTTON_HEIGHT)
            .clip(CircleShape)
            .combinedClickable(
                interactionSource = interactions,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                hapticFeedbackEnabled = false,
                onLongClick = {
                    haptics.holdArm()
                    held = true
                },
                onClick = onClick,
            ).semantics { contentDescription = label }
            .testTag(option.tag),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = option.icon,
            contentDescription = null,
            tint = FetchTheme.colors.content,
            modifier = Modifier.size(22.dp),
        )
    }
}

/** The name of the button held, beside it: to its right, or where there is no room there, to its left. */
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
    var onRight by remember { mutableStateOf(true) }
    Text(
        text = stringResource(option.label),
        style = FetchTheme.typography.label,
        color = FetchTheme.colors.content,
        maxLines = 1,
        modifier =
            Modifier
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                    val center = view.area.xOf(view.liveRatio)
                    val reach = (PILL_WIDTH / 2 + TOOLTIP_GAP).toPx()
                    onRight = center + reach + placeable.width <= constraints.maxWidth
                    val x = if (onRight) center + reach else center - reach - placeable.width
                    val row = option.ordinal - (SplitOption.entries.size - 1) / 2f
                    val y = (constraints.maxHeight - placeable.height) / 2f + row * BUTTON_HEIGHT.toPx()
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        placeable.place(x.roundToInt(), y.roundToInt())
                    }
                }.fetchPopover(tooltip) { TransformOrigin(if (onRight) 0f else 1f, 0.5f) }
                .fetchGlassThick(FetchTheme.glass, CircleShape)
                .padding(horizontal = FetchTheme.spacing.md, vertical = FetchTheme.spacing.sm)
                .testTag(SPLIT_TOOLTIP_TAG),
    )
}

/** Centered on the line between the panes, wherever that is. */
private fun Modifier.onDivider(view: SplitView): Modifier =
    layout { measurable, constraints ->
        val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
        val x = view.area.xOf(view.liveRatio) - placeable.width / 2f
        layout(constraints.maxWidth, constraints.maxHeight) {
            placeable.place(x.roundToInt(), (constraints.maxHeight - placeable.height) / 2)
        }
    }

private fun Modifier.grownFromHandle(menu: FetchPopover): Modifier =
    layout { measurable, _ ->
        // The spring goes a little past both ends: never thinner than the handle.
        val grown = menu.grown.coerceAtLeast(0f)
        val width = lerp(HANDLE_WIDTH, PILL_WIDTH, grown).roundToPx()
        val height = lerp(HANDLE_HEIGHT, PILL_HEIGHT, grown).roundToPx()
        val placeable = measurable.measure(Constraints.fixed(width, height))
        layout(width, height) { placeable.place(0, 0) }
    }

/** The buttons come in once the pill is wide enough to hold them, and are gone before it is not. */
private val FetchPopover.revealed: Float get() = ((grown - REVEAL_FROM) / (1f - REVEAL_FROM)).coerceIn(0f, 1f)

@Composable
private fun Grip(
    view: SplitView,
    menu: FetchPopover,
    focused: SplitSide,
    actions: SplitActions,
    onOpen: (Boolean) -> Unit,
) {
    val haptics = FetchTheme.haptics
    val minPane = with(LocalDensity.current) { MIN_PANE.toPx() }
    val latest by rememberUpdatedState(actions)
    var ratio by remember { mutableFloatStateOf(view.ratio) }
    // What letting go now would do; each change is felt.
    var end by remember { mutableStateOf<DividerEnd?>(null) }
    val interactions = remember { MutableInteractionSource() }

    fun minShare() = minPaneShare(view.area.width, minPane)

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
                latest.onKeep(result.side.opposite)
            }
        }
        end = null
    }

    // Gone under the finger (a fold, a link from another app), it is never told that the drag ended.
    DisposableEffect(view) { onDispose { view.release() } }

    val label = stringResource(R.string.split_divider)
    val share = stringResource(R.string.split_share, (view.ratio * 100).roundToInt())
    val swap = stringResource(R.string.split_swap)
    val exit = stringResource(R.string.split_exit)
    Box(
        Modifier
            .onDivider(view)
            .size(GRIP_WIDTH, GRIP_HEIGHT)
            .draggable(
                state =
                    rememberDraggableState { delta ->
                        ratio += if (view.area.width > 0f) delta / view.area.width else 0f
                        view.divide(ratio)
                        feel(settleDivider(ratio, minShare()))
                    },
                orientation = Orientation.Horizontal,
                interactionSource = interactions,
                onDragStarted = {
                    onOpen(false)
                    ratio = view.ratio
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
                .size(HANDLE_WIDTH_HELD, HANDLE_HEIGHT_HELD)
                .drawBehind {
                    if (menu.isPresent) return@drawBehind
                    drawHandle(
                        color = color,
                        width = lerp(HANDLE_WIDTH, HANDLE_WIDTH_HELD, held),
                        height = lerp(HANDLE_HEIGHT, HANDLE_HEIGHT_HELD, held),
                    )
                },
        )
    }
}

private fun DrawScope.drawHandle(
    color: Color,
    width: Dp,
    height: Dp,
    alpha: Float = 1f,
) {
    val handle = Size(width.toPx(), height.toPx())
    drawRoundRect(
        color = color,
        topLeft = Offset((size.width - handle.width) / 2, (size.height - handle.height) / 2),
        size = handle,
        cornerRadius = CornerRadius(handle.width / 2),
        alpha = alpha,
    )
}

/** A page narrower than this no longer reads as one. */
private val MIN_PANE = 280.dp
private val GRIP_WIDTH = 48.dp
private val GRIP_HEIGHT = 112.dp

/** Clear of the panes on either side of the gap it stands in, also while it is held. */
private val HANDLE_WIDTH = 4.dp
private val HANDLE_HEIGHT = 48.dp
private val HANDLE_WIDTH_HELD = 6.dp
private val HANDLE_HEIGHT_HELD = 72.dp

private val BUTTON_HEIGHT = 48.dp
private val PILL_INSET = 4.dp
private val PILL_WIDTH = BUTTON_HEIGHT + PILL_INSET * 2
private val PILL_HEIGHT = BUTTON_HEIGHT * SplitOption.entries.size + PILL_INSET * 2
private const val REVEAL_FROM = 0.4f

private val TOOLTIP_GAP = 8.dp

/** How long a name stays after the finger lifts, to be read. */
private const val TOOLTIP_LINGER_MS = 1_000L

const val SPLIT_DIVIDER_TAG = "split_divider"
const val SPLIT_MENU_TAG = "split_menu"
const val SPLIT_MENU_SCRIM_TAG = "split_menu_scrim"
const val SPLIT_SWAP_TAG = "split_swap"
const val SPLIT_EXIT_TAG = "split_exit"
const val SPLIT_TOOLTIP_TAG = "split_tooltip"
