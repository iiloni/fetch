package org.iloni.fetch.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.core.design.fetchPopover
import org.iloni.fetch.core.design.rememberFetchPopover
import org.iloni.fetch.ui.icons.FetchIcons

/**
 * A setting with a few options in one line: its name, and the chosen option at the end, which opens
 * the others beside it. The whole row opens them. [enabled] false mutes it while the setting does not
 * apply, still showing what is chosen.
 */
@Composable
internal fun <T> SettingsDropdownRow(
    title: String,
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    optionTag: (T) -> String? = { null },
    detail: String? = null,
    enabled: Boolean = true,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val valueColor = if (enabled) colors.accent else colors.contentMuted
    var open by remember { mutableStateOf(false) }
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = spacing.pillHeight)
                .clickable(enabled = enabled, role = Role.DropdownList) { open = true }
                .padding(horizontal = spacing.lg, vertical = spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        RowText(
            title = title,
            detail = detail,
            titleColor = if (enabled) colors.content else colors.contentMuted,
            modifier = Modifier.weight(1f),
        )
        Box {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                Text(text = label(selected), style = FetchTheme.typography.label, color = valueColor)
                Icon(
                    imageVector = FetchIcons.ChevronDown,
                    contentDescription = null,
                    tint = valueColor,
                    modifier = Modifier.size(CHEVRON_SIZE),
                )
            }
            DropdownOptions(
                open = open,
                options = options,
                selected = selected,
                label = label,
                onSelect = {
                    // Once: on its way out, the list no longer picks.
                    if (open) {
                        open = false
                        if (it != selected) onSelect(it)
                    }
                },
                onDismiss = { open = false },
                optionTag = optionTag,
            )
        }
    }
}

/** The options over everything else, in a window of their own: glass there draws its legible tint. */
@Composable
private fun <T> DropdownOptions(
    open: Boolean,
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
    optionTag: (T) -> String?,
) {
    val popover = rememberFetchPopover(open)
    if (!popover.isPresent) return
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val density = LocalDensity.current
    val windowHeight =
        with(density) {
            LocalWindowInfo.current.containerSize.height
                .toDp()
        }
    val position =
        remember(density) {
            with(density) { DropdownPosition(margin = SHADOW_MARGIN.roundToPx(), gap = OPTIONS_GAP.roundToPx()) }
        }
    Popup(
        popupPositionProvider = position,
        onDismissRequest = onDismiss,
        // The margin for the shadow may hang over the window's edge.
        properties = PopupProperties(focusable = open, clippingEnabled = false),
    ) {
        Column(
            modifier =
                Modifier
                    .padding(SHADOW_MARGIN)
                    .heightIn(max = windowHeight)
                    .fetchPopover(popover) { TransformOrigin(position.originX, if (position.above) 1f else 0f) }
                    .fetchGlassThick(FetchTheme.glass, FetchTheme.shapes.card)
                    .verticalScroll(rememberScrollState())
                    .padding(spacing.pillInset)
                    .width(IntrinsicSize.Max)
                    .selectableGroup(),
        ) {
            options.forEach { option ->
                val isSelected = option == selected
                val tag = optionTag(option)
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .widthIn(min = OPTIONS_MIN_WIDTH)
                            .heightIn(min = spacing.touchTarget)
                            .clip(FetchTheme.shapes.control)
                            .selectable(selected = isSelected, role = Role.RadioButton) { onSelect(option) }
                            .then(if (tag != null) Modifier.testTag(tag) else Modifier)
                            .padding(horizontal = spacing.md),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.md),
                ) {
                    Text(
                        text = label(option),
                        style = FetchTheme.typography.body,
                        color = if (isSelected) colors.accent else colors.content,
                        modifier = Modifier.weight(1f),
                    )
                    if (isSelected) {
                        Icon(
                            imageVector = FetchIcons.Check,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(CHECK_SIZE),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Below the chosen option with their ends in line, or above it where only that has the room; in a
 * window too short for either, over the row on the roomier side, but never outside the window. The options have [margin] around them for their shadow, which takes no part in placing them.
 * [centered], they have their middle in line instead, as far as the window allows.
 */
internal class DropdownPosition(
    private val margin: Int,
    private val gap: Int,
    private val centered: Boolean = false,
) : PopupPositionProvider {
    var above by mutableStateOf(false)
        private set
    var originX by mutableFloatStateOf(1f)
        private set

    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val ltr = layoutDirection == LayoutDirection.Ltr
        val x =
            when {
                centered -> {
                    val width = (popupContentSize.width - margin * 2).coerceAtLeast(1)
                    val left =
                        (anchorBounds.center.x - width / 2).coerceIn(
                            0,
                            (windowSize.width - width).coerceAtLeast(0),
                        )
                    // Out of the middle of what it is for, wherever that is over it.
                    originX = ((anchorBounds.center.x - left).toFloat() / width).coerceIn(0f, 1f)
                    left - margin
                }

                ltr -> {
                    originX = 1f
                    anchorBounds.right - popupContentSize.width + margin
                }

                else -> {
                    originX = 0f
                    anchorBounds.left - margin
                }
            }
        val height = popupContentSize.height - margin * 2
        val fitsBelow = anchorBounds.bottom + gap + height <= windowSize.height
        above = !fitsBelow && anchorBounds.top > windowSize.height - anchorBounds.bottom
        val preferred = if (above) anchorBounds.top - gap - height else anchorBounds.bottom + gap
        val top = preferred.coerceIn(0, (windowSize.height - height).coerceAtLeast(0))
        return IntOffset(x, top - margin)
    }
}

private val CHEVRON_SIZE = 18.dp
private val CHECK_SIZE = 20.dp
private val OPTIONS_MIN_WIDTH = 160.dp
private val OPTIONS_GAP = 8.dp
private val SHADOW_MARGIN = 24.dp
