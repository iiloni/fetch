package org.iloni.fetch.ui.split

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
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
import androidx.compose.ui.unit.dp
import org.iloni.fetch.R
import org.iloni.fetch.browser.SplitSide
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlass
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.core.design.fetchPopover
import org.iloni.fetch.core.design.rememberFetchPopover
import org.iloni.fetch.ui.DismissScrim
import org.iloni.fetch.ui.browser.MenuItem
import org.iloni.fetch.ui.browser.MenuRow
import org.iloni.fetch.ui.consumeTaps
import org.iloni.fetch.ui.icons.FetchIcons
import kotlin.math.roundToInt

@Immutable
internal data class SplitActions(
    val onRatio: (Float) -> Unit,
    val onSwap: () -> Unit,
    /** Leaves the split view with the pane on that side on screen. The other tab stays open. */
    val onKeep: (SplitSide) -> Unit,
    /** Closes the tab in the pane without the focus. */
    val onCloseOther: () -> Unit,
)

/**
 * The glass grip between the panes. Dragged, it resizes them, ticking as a pane is about to close and
 * where the middle holds it; past that, letting go leaves the other pane alone on screen. Tapped, it
 * offers to swap sides, end the split view or close the other tab. Assistive technology moves it as a
 * slider, and has the same actions on it.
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
    var menuOpen by remember { mutableStateOf(false) }
    if (!visible) menuOpen = false
    Box(modifier.fillMaxSize()) {
        val menu = rememberFetchPopover(menuOpen)
        if (menuOpen) DismissScrim({ menuOpen = false }, Modifier.testTag(SPLIT_MENU_SCRIM_TAG))
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(motion.quick()),
            exit = fadeOut(motion.quick()),
        ) {
            Box(Modifier.fillMaxSize()) { Grip(view, focused, actions, onTap = { menuOpen = !menuOpen }) }
        }
        if (menu.isPresent) {
            val title = stringResource(R.string.split_menu)
            val rows = splitMenuItems(focused, actions) { menuOpen = false }
            Column(
                Modifier
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                        val x = view.area.xOf(view.liveRatio) + (GRIP_WIDTH / 2 + 4.dp).toPx()
                        // To its right, or where there is no room for it there, to its left.
                        val fits = x + placeable.width <= constraints.maxWidth
                        val left = if (fits) x else 2 * view.area.xOf(view.liveRatio) - x - placeable.width
                        layout(constraints.maxWidth, constraints.maxHeight) {
                            placeable.place(
                                left.roundToInt().coerceAtLeast(0),
                                (constraints.maxHeight - placeable.height) / 2,
                            )
                        }
                    }.fetchPopover(menu) { TransformOrigin(0f, 0.5f) }
                    .width(MENU_WIDTH)
                    .fetchGlassThick(FetchTheme.glass, FetchTheme.shapes.sheet)
                    .consumeTaps()
                    .semantics { paneTitle = title }
                    .testTag(SPLIT_MENU_TAG)
                    .padding(vertical = FetchTheme.spacing.xs),
            ) {
                rows.forEach { MenuRow(it, live = menu.isOpen) }
            }
        }
        BackHandler(enabled = menuOpen) { menuOpen = false }
    }
}

@Composable
private fun splitMenuItems(
    focused: SplitSide,
    actions: SplitActions,
    onDone: () -> Unit,
): List<MenuItem> =
    listOf(
        MenuItem(
            label = stringResource(R.string.split_swap),
            icon = FetchIcons.Swap,
            onClick = {
                onDone()
                actions.onSwap()
            },
            tag = SPLIT_SWAP_TAG,
        ),
        MenuItem(
            label = stringResource(R.string.split_exit),
            icon = FetchIcons.SplitExit,
            onClick = {
                onDone()
                actions.onKeep(focused)
            },
            tag = SPLIT_EXIT_TAG,
        ),
        MenuItem(
            label = stringResource(R.string.split_close_other),
            icon = FetchIcons.Close,
            onClick = {
                onDone()
                actions.onCloseOther()
            },
            tag = SPLIT_CLOSE_TAG,
        ),
    )

@Composable
private fun Grip(
    view: SplitView,
    focused: SplitSide,
    actions: SplitActions,
    onTap: () -> Unit,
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

    val label = stringResource(R.string.split_divider)
    val share = stringResource(R.string.split_share, (view.ratio * 100).roundToInt())
    val swap = stringResource(R.string.split_swap)
    val exit = stringResource(R.string.split_exit)
    val close = stringResource(R.string.split_close_other)
    Box(
        Modifier
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                val x = view.area.xOf(view.liveRatio) - placeable.width / 2f
                layout(constraints.maxWidth, constraints.maxHeight) {
                    placeable.place(x.roundToInt(), (constraints.maxHeight - placeable.height) / 2)
                }
            }.size(GRIP_WIDTH, GRIP_HEIGHT)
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
                    ratio = view.ratio
                    end = settleDivider(ratio, minShare())
                    view.divide(ratio)
                },
                onDragStopped = { letGo() },
            ).clickable(interactionSource = null, indication = null, role = Role.Button, onClick = onTap)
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
                        CustomAccessibilityAction(close) {
                            latest.onCloseOther()
                            true
                        },
                    )
            }.testTag(SPLIT_DIVIDER_TAG),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(KNOB_WIDTH, KNOB_HEIGHT).fetchGlass(FetchTheme.glass, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .size(KNOB_LINE_WIDTH, KNOB_LINE_HEIGHT)
                    .background(FetchTheme.colors.contentMuted, CircleShape),
            )
        }
    }
}

/** A page narrower than this no longer reads as one. */
private val MIN_PANE = 280.dp
private val GRIP_WIDTH = 48.dp
private val GRIP_HEIGHT = 112.dp
private val KNOB_WIDTH = 16.dp
private val KNOB_HEIGHT = 64.dp
private val KNOB_LINE_WIDTH = 4.dp
private val KNOB_LINE_HEIGHT = 32.dp
private val MENU_WIDTH = 232.dp

const val SPLIT_DIVIDER_TAG = "split_divider"
const val SPLIT_MENU_TAG = "split_menu"
const val SPLIT_MENU_SCRIM_TAG = "split_menu_scrim"
const val SPLIT_SWAP_TAG = "split_swap"
const val SPLIT_EXIT_TAG = "split_exit"
const val SPLIT_CLOSE_TAG = "split_close"
