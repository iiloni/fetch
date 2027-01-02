package org.iloni.fetch.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.core.design.fetchPopover
import org.iloni.fetch.core.design.rememberFetchPopover
import org.iloni.fetch.ui.bar.GestureAction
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
class HoldTooltipState {
    internal data class Named(
        val button: Any,
        val label: String,
        /** In the root's pixels. */
        val bounds: Rect,
    )

    internal var named by mutableStateOf<Named?>(null)
}

/**
 * [holdToName] for a button called [label], whose name shows in [tooltips]. With a [hold], holding it does
 * that instead, and says so where nothing else would; its name still shows under a mouse. If it is not
 * [namedByHold] either, a hold is a tap like any other. A [hold] needs no [enabled] tap: it is all there is
 * to a button without one.
 */
@Composable
internal fun Modifier.holdToName(
    tooltips: HoldTooltipState,
    label: String,
    enabled: Boolean = true,
    hold: GestureAction? = null,
    namedByHold: Boolean = hold == null,
    onClick: () -> Unit,
): Modifier {
    val button =
        remember {
            object {
                var place: LayoutCoordinates? = null

                /** Whether this press can be a hold. */
                var holds = false
            }
        }

    fun forget() {
        if (tooltips.named?.button === button) tooltips.named = null
    }

    fun say(text: String) {
        val place = button.place?.takeIf { it.isAttached } ?: return forget()
        tooltips.named = HoldTooltipState.Named(button, text, place.boundsInRoot())
    }
    // Set as a hold is done, and said until its button is let go rather than the name.
    val done = remember { mutableStateOf<String?>(null) }
    val naming =
        rememberHoldToName { show ->
            if (show) {
                say(done.value ?: label)
            } else {
                done.value = null
                forget()
            }
        }
    // Under a mouse that is still there, the name comes back.
    LaunchedEffect(naming.held) {
        if (naming.held || done.value == null) return@LaunchedEffect
        done.value = null
        if (tooltips.named?.button === button) say(label)
    }
    // A button that goes takes its name along.
    DisposableEffect(tooltips) { onDispose { forget() } }
    val haptics = FetchTheme.haptics
    val perform =
        hold?.let {
            {
                haptics.holdArm()
                it.onPerform()
                it.done?.let { text ->
                    done.value = text
                    naming.held = true
                    // Under a mouse its name shows already.
                    say(text)
                }
                Unit
            }
        }
    val latestPerform by rememberUpdatedState(perform)
    val pressed by naming.interactions.collectIsPressedAsState()
    // As it was when the finger came down: a hold can leave itself nothing more to do, and a button that
    // stopped taking holds there would let go of the touch, for the bar to swipe with.
    if (!pressed) button.holds = perform != null
    // Dimmed, it takes no clicks, and only those tell of a mouse; a button that can still be held does so itself.
    val namedByMouse = if (enabled || perform != null) Modifier else Modifier.hoverable(naming.interactions)
    val placed = onPlaced { button.place = it }.then(namedByMouse)
    return when {
        perform == null && namedByHold -> {
            placed.holdToName(naming, enabled, onClick)
        }

        perform != null && !enabled -> {
            placed.holdOnly(naming.interactions, hold.label, perform)
        }

        else -> {
            placed.combinedClickable(
                interactionSource = naming.interactions,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                hapticFeedbackEnabled = false,
                onLongClickLabel = hold?.label,
                onLongClick = if (button.holds) ({ latestPerform?.invoke() }) else null,
                onClick = onClick,
            )
        }
    }
}

/** A button that can only be held: a tap on it has nothing to do now, which assistive technology is told. */
@Composable
private fun Modifier.holdOnly(
    interactions: MutableInteractionSource,
    label: String?,
    onHold: () -> Unit,
): Modifier {
    val latestOnHold by rememberUpdatedState(onHold)
    val unavailable = stringResource(R.string.button_unavailable)
    return semantics(mergeDescendants = true) {
        role = Role.Button
        stateDescription = unavailable
        onLongClick(label) {
            latestOnHold()
            true
        }
    }.hoverable(interactions)
        .indication(interactions, LocalIndication.current)
        .pointerInput(interactions) {
            detectTapGestures(
                onPress = { at ->
                    val press = PressInteraction.Press(at)
                    interactions.emit(press)
                    var end: PressInteraction = PressInteraction.Cancel(press)
                    try {
                        if (tryAwaitRelease()) end = PressInteraction.Release(press)
                    } finally {
                        // Also for a button that changes or goes under the finger.
                        interactions.tryEmit(end)
                    }
                },
                onLongPress = { latestOnHold() },
            )
        }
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
