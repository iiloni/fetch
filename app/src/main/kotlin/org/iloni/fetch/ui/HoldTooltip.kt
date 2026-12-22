package org.iloni.fetch.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.core.design.fetchPopover
import org.iloni.fetch.core.design.rememberFetchPopover
import kotlin.math.roundToInt

/** A button that says what it does while it is held, and for a moment after, or under a mouse. */
@Stable
internal class HoldToName(
    val interactions: MutableInteractionSource,
) {
    internal var held by mutableStateOf(false)
}

/** Has [onName] told when the button's name should show, and when no longer. */
@Composable
internal fun rememberHoldToName(onName: (Boolean) -> Unit): HoldToName {
    val hold = remember { HoldToName(MutableInteractionSource()) }
    val pressed by hold.interactions.collectIsPressedAsState()
    val hovered by hold.interactions.collectIsHoveredAsState()
    LaunchedEffect(hold.held, pressed) {
        if (hold.held && !pressed) {
            delay(LINGER_MS)
            hold.held = false
        }
    }
    val latestOnName by rememberUpdatedState(onName)
    LaunchedEffect(hold.held || hovered) { latestOnName(hold.held || hovered) }
    return hold
}

/** A tap does what the button does; holding it only says what that is, and let go of then it does nothing. */
@Composable
internal fun Modifier.holdToName(
    hold: HoldToName,
    enabled: Boolean,
    onClick: () -> Unit,
): Modifier {
    val haptics = FetchTheme.haptics
    return combinedClickable(
        interactionSource = hold.interactions,
        indication = LocalIndication.current,
        enabled = enabled,
        role = Role.Button,
        hapticFeedbackEnabled = false,
        onLongClick = {
            haptics.holdArm()
            hold.held = true
        },
        onClick = onClick,
    )
}

/** The one name showing among a screen's icon buttons, which [HoldTooltip] draws. */
@Stable
internal class HoldTooltipState {
    internal data class Named(
        val button: Any,
        val label: String,
        /** In the root's pixels. */
        val bounds: Rect,
    )

    internal var named by mutableStateOf<Named?>(null)
}

/** [holdToName] for a button called [label], whose name shows in [tooltips]. */
@Composable
internal fun Modifier.holdToName(
    tooltips: HoldTooltipState,
    label: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
): Modifier {
    val button =
        remember {
            object {
                var place: LayoutCoordinates? = null
            }
        }

    fun forget() {
        if (tooltips.named?.button === button) tooltips.named = null
    }
    val hold =
        rememberHoldToName { show ->
            val place = button.place?.takeIf { it.isAttached }
            if (show && place != null) {
                tooltips.named = HoldTooltipState.Named(button, label, place.boundsInRoot())
            } else {
                forget()
            }
        }
    // A button that goes takes its name along.
    DisposableEffect(tooltips) { onDispose { forget() } }
    return onPlaced { button.place = it }.holdToName(hold, enabled, onClick)
}

/**
 * The name of the button held, on thick glass just below it, or above one in the lower half, and clear
 * of the sides. Lay it over the whole screen, last.
 */
@Composable
internal fun HoldTooltip(
    tooltips: HoldTooltipState,
    modifier: Modifier = Modifier,
) {
    val named = tooltips.named
    // Kept for the way out.
    var last by remember { mutableStateOf(named) }
    if (named != null) last = named
    val popover = rememberFetchPopover(named != null)
    val shown = last ?: return
    if (!popover.isPresent) return
    val spacing = FetchTheme.spacing
    var origin by remember { mutableStateOf(Offset.Zero) }
    var pivot by remember { mutableStateOf(TransformOrigin.Center) }
    Text(
        text = shown.label,
        style = FetchTheme.typography.label,
        color = FetchTheme.colors.content,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier =
            modifier
                .fillMaxSize()
                .onPlaced { origin = it.positionInRoot() }
                .layout { measurable, constraints ->
                    val margin = spacing.sm.roundToPx()
                    val room = (constraints.maxWidth - margin * 2).coerceAtLeast(0)
                    val tip = measurable.measure(constraints.copy(minWidth = 0, maxWidth = room, minHeight = 0))
                    val button = shown.bounds.translate(-origin)
                    val gap = GAP.toPx()
                    val below = button.center.y < constraints.maxHeight / 2f
                    val x =
                        (button.center.x - tip.width / 2f)
                            .roundToInt()
                            .coerceIn(margin, (constraints.maxWidth - tip.width - margin).coerceAtLeast(margin))
                    val y = if (below) button.bottom + gap else button.top - gap - tip.height
                    pivot =
                        TransformOrigin(
                            ((button.center.x - x) / tip.width.coerceAtLeast(1)).coerceIn(0f, 1f),
                            if (below) 0f else 1f,
                        )
                    layout(constraints.maxWidth, constraints.maxHeight) { tip.place(x, y.roundToInt()) }
                }.fetchPopover(popover) { pivot }
                .fetchGlassThick(FetchTheme.glass, CircleShape)
                .padding(horizontal = spacing.md, vertical = spacing.sm)
                .testTag(HOLD_TOOLTIP_TAG),
    )
}

private val GAP = 8.dp

/** Long enough to be read after letting go. */
private const val LINGER_MS = 1_000L

const val HOLD_TOOLTIP_TAG = "hold_tooltip"
