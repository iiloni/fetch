package org.iloni.fetch.ui.settings

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.icons.FetchIcons

/**
 * One group of settings: an optional heading, its rows on a card of [FetchTheme.colors.surface],
 * and an optional [footer] explaining them. [card] false lays the rows on the screen's background,
 * for content that brings its own surface.
 */
@Composable
internal fun SettingsGroup(
    modifier: Modifier = Modifier,
    title: String? = null,
    footer: String? = null,
    card: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val shape = FetchTheme.shapes.card
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
        if (title != null) {
            Text(
                text = title,
                style = FetchTheme.typography.label,
                color = colors.contentMuted,
                modifier = Modifier.padding(horizontal = spacing.lg).semantics { heading() },
            )
        }
        if (card) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(colors.surface)
                        .border(HAIRLINE, colors.border, shape),
                content = content,
            )
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(spacing.sm),
                content = content,
            )
        }
        if (footer != null) {
            Text(
                text = footer,
                style = FetchTheme.typography.bodySmall,
                color = colors.contentMuted,
                modifier = Modifier.padding(horizontal = spacing.lg),
            )
        }
    }
}

/** The hairline between rows of a card, inset to line up with their text. */
@Composable
internal fun SettingsDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(
        modifier = modifier.padding(start = FetchTheme.spacing.lg),
        thickness = HAIRLINE,
        color = FetchTheme.colors.border,
    )
}

/** Rows a user picks one of, announced as a radio group. */
@Composable
internal fun SettingsChoices(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier = modifier.fillMaxWidth().selectableGroup(), content = content)
}

/** One option of [SettingsChoices]: its name, what it does, and a check while chosen. */
@Composable
internal fun SettingsChoiceRow(
    title: String,
    selected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
    detail: String? = null,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = ROW_MIN_HEIGHT)
                .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
                .padding(horizontal = spacing.lg, vertical = spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowText(title = title, detail = detail, modifier = Modifier.weight(1f))
        Box(modifier = Modifier.padding(start = spacing.md).size(CHECK_SIZE), contentAlignment = Alignment.Center) {
            if (selected) {
                Icon(imageVector = FetchIcons.Check, contentDescription = null, tint = colors.accent)
            }
        }
    }
}

/**
 * A setting that is on or off, the whole row toggling it. [enabled] false mutes it while the
 * setting does not apply.
 */
@Composable
internal fun SettingsSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    detail: String? = null,
    enabled: Boolean = true,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = ROW_MIN_HEIGHT)
                .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
                .padding(horizontal = spacing.lg, vertical = spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowText(
            title = title,
            detail = detail,
            titleColor = if (enabled) colors.content else colors.contentMuted,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(spacing.md))
        Switch(
            checked = checked,
            // The row toggles; the switch only shows the state.
            onCheckedChange = null,
            enabled = enabled,
            colors =
                SwitchDefaults.colors(
                    checkedThumbColor = colors.onAccent,
                    checkedTrackColor = colors.accent,
                    checkedBorderColor = colors.accent,
                    uncheckedThumbColor = colors.contentMuted,
                    uncheckedTrackColor = colors.secondary,
                    uncheckedBorderColor = colors.border,
                ),
        )
    }
}

/**
 * A row that does something when tapped. [destructive] colors its title as a warning;
 * [enabled] false mutes it while the action cannot run.
 */
@Composable
internal fun SettingsActionRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    detail: String? = null,
    enabled: Boolean = true,
    destructive: Boolean = false,
) {
    val colors = FetchTheme.colors
    val titleColor =
        when {
            !enabled -> colors.contentMuted
            destructive -> colors.destructive
            else -> colors.accent
        }
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = ROW_MIN_HEIGHT)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .padding(horizontal = FetchTheme.spacing.lg, vertical = FetchTheme.spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowText(title = title, detail = detail, titleColor = titleColor, modifier = Modifier.weight(1f))
    }
}

/** A row that opens a page of its own. */
@Composable
internal fun SettingsPageRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    detail: String? = null,
) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = ROW_MIN_HEIGHT)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = FetchTheme.spacing.lg, vertical = FetchTheme.spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowText(title = title, detail = detail, modifier = Modifier.weight(1f))
        Icon(
            imageVector = FetchIcons.ArrowForward,
            contentDescription = null,
            tint = FetchTheme.colors.contentMuted,
            modifier =
                Modifier
                    .padding(start = FetchTheme.spacing.md)
                    .size(ICON_SIZE)
                    .graphicsLayer { if (rtl) scaleX = -1f },
        )
    }
}

/** A fact, its name above its value, read as one. [onClick] makes it a link. */
@Composable
internal fun SettingsInfoRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = ROW_MIN_HEIGHT)
                .then(
                    if (onClick != null) {
                        Modifier.clickable(role = Role.Button, onClick = onClick)
                    } else {
                        Modifier.semantics(mergeDescendants = true) {}
                    },
                ).padding(horizontal = spacing.lg, vertical = spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(spacing.xxs)) {
            Text(text = label, style = FetchTheme.typography.bodySmall, color = colors.contentMuted)
            Text(
                text = value,
                style = FetchTheme.typography.body,
                color = if (onClick != null) colors.accent else colors.content,
            )
        }
        if (onClick != null) {
            Icon(
                imageVector = FetchIcons.ArrowForward,
                contentDescription = null,
                tint = colors.contentMuted,
                modifier = Modifier.padding(start = spacing.md).size(ICON_SIZE),
            )
        }
    }
}

/**
 * A row naming a setting with a few short options beside each other, the chosen one on an
 * accent thumb that slides to it on the quick spring. [physical] lays the options out left
 * to right whatever the reading direction, for options that name sides of the screen. [enabled]
 * false mutes it while the setting does not apply, still showing what is chosen.
 */
@Composable
internal fun <T> SettingsSegmentedRow(
    title: String,
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    optionTag: (T) -> String? = { null },
    physical: Boolean = false,
    detail: String? = null,
    enabled: Boolean = true,
) {
    val spacing = FetchTheme.spacing
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = spacing.lg, vertical = spacing.md),
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        RowText(
            title = title,
            detail = detail,
            titleColor = if (enabled) FetchTheme.colors.content else FetchTheme.colors.contentMuted,
        )
        if (physical) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                SegmentedControl(options, selected, label, onSelect, optionTag, enabled)
            }
        } else {
            SegmentedControl(options, selected, label, onSelect, optionTag, enabled)
        }
    }
}

/** The options of [SettingsSegmentedRow] by themselves. */
@Composable
internal fun <T> SegmentedControl(
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    optionTag: (T) -> String?,
    enabled: Boolean = true,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val shapes = FetchTheme.shapes
    // The pill's geometry: its inner radius is concentric with the track's.
    BoxWithConstraints(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(spacing.pillHeight)
                .clip(shapes.pill)
                .background(colors.secondary)
                .padding(spacing.pillInset),
    ) {
        val segment = maxWidth / options.size.coerceAtLeast(1)
        val index = options.indexOf(selected).coerceAtLeast(0)
        val thumbOffset = animateDpAsState(segment * index, FetchTheme.motion.quick(), label = "segmentThumb")
        Box(
            modifier =
                Modifier
                    // Read while placing, so the slide moves the thumb without recomposing.
                    .offset { IntOffset(thumbOffset.value.roundToPx(), 0) }
                    .width(segment)
                    .fillMaxHeight()
                    .clip(shapes.pillInner)
                    .background(if (enabled) colors.accent else colors.border),
        )
        Row(modifier = Modifier.fillMaxWidth().fillMaxHeight().selectableGroup()) {
            options.forEach { option ->
                val isSelected = option == selected
                val tag = optionTag(option)
                Box(
                    modifier =
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(shapes.pillInner)
                            .selectable(
                                selected = isSelected,
                                enabled = enabled,
                                role = Role.RadioButton,
                                onClick = { onSelect(option) },
                            ).then(if (tag != null) Modifier.testTag(tag) else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label(option),
                        style = FetchTheme.typography.label,
                        color =
                            when {
                                !enabled -> colors.contentMuted
                                isSelected -> colors.onAccent
                                else -> colors.content
                            },
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** A row's name, over its [detail] if it has one. */
@Composable
internal fun RowText(
    title: String,
    detail: String?,
    modifier: Modifier = Modifier,
    titleColor: Color = FetchTheme.colors.content,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(FetchTheme.spacing.xxs)) {
        Text(text = title, style = FetchTheme.typography.body, color = titleColor)
        if (detail != null) {
            Text(text = detail, style = FetchTheme.typography.bodySmall, color = FetchTheme.colors.contentMuted)
        }
    }
}

private val HAIRLINE = 1.dp
private val ROW_MIN_HEIGHT = 56.dp
private val CHECK_SIZE = 24.dp
private val ICON_SIZE = 20.dp
