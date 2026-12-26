package org.iloni.fetch.ui.devconsole

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.LocalFetchGlassBlurEnabled
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.ui.GlassGroupLine
import org.iloni.fetch.ui.glassGroup
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.library.riseIn
import org.iloni.fetch.ui.library.rowMotion
import org.iloni.fetch.ui.library.sinkOut

// What the console's tabs are made of (ADR 0002, "The dev console's rows are one group").

/**
 * One of several to choose from, with how many it would show if there are any. Its room to be tapped is taller than what is drawn.
 * While selected it [comesIntoView], also by scrolling whatever its row is in: not for a row further down a form, which would open there.
 */
@Composable
internal fun DevConsoleChip(
    label: String,
    isSelected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
    count: Int = 0,
    comesIntoView: Boolean = true,
) {
    val colors = FetchTheme.colors
    val interactions = remember { MutableInteractionSource() }
    val intoView = remember { BringIntoViewRequester() }
    LaunchedEffect(isSelected) { if (isSelected && comesIntoView) intoView.bringIntoView() }
    val fill by animateColorAsState(
        targetValue = if (isSelected) colors.accentSubtle else colors.accentSubtle.copy(alpha = 0f),
        animationSpec = FetchTheme.motion.quick(),
        label = "chip fill",
    )
    Box(
        modifier
            .bringIntoViewRequester(intoView)
            .heightIn(min = FetchTheme.spacing.touchTarget)
            .selectable(isSelected, interactions, indication = null, role = Role.Tab, onClick = onSelect),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (count > 0) stringResource(R.string.devconsole_filter_count, label, count) else label,
            style = FetchTheme.typography.caption,
            color = colors.content,
            maxLines = 1,
            modifier =
                Modifier
                    .clip(FetchTheme.shapes.control)
                    .background(fill)
                    .indication(interactions, LocalIndication.current)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }
}

/** A [row] of a tab's list, which is a [glassGroup], with the line above it unless it is the first. It comes, goes and makes room as the library's do. */
@Composable
internal fun LazyItemScope.DevConsoleListRow(
    isFirst: Boolean,
    row: @Composable () -> Unit,
) {
    Column(rowMotion()) {
        if (!isFirst) GlassGroupLine()
        row()
    }
}

/** Goes back to the newest row, while the list [is behind][isBehind] it. */
@Composable
internal fun DevConsoleNewestButton(
    isBehind: Boolean,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val motion = FetchTheme.motion
    AnimatedVisibility(isBehind, modifier, enter = motion.riseIn(), exit = motion.sinkOut()) {
        val interactions = remember { MutableInteractionSource() }
        Box(
            Modifier
                .size(FetchTheme.spacing.touchTarget)
                .clickable(interactions, indication = null, role = Role.Button, onClick = onClick)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            // As the library's dock: what it would blur is the page behind the window, not the rows under it.
            CompositionLocalProvider(LocalFetchGlassBlurEnabled provides false) {
                Box(
                    Modifier
                        .fetchGlassThick(FetchTheme.glass, CircleShape)
                        .clip(CircleShape)
                        .indication(interactions, LocalIndication.current)
                        .padding(FetchTheme.spacing.sm),
                ) {
                    Icon(
                        FetchIcons.ChevronDown,
                        contentDescription = null,
                        tint = FetchTheme.colors.content,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

/**
 * How far in from the window's side a fill starts, of what is selected or pressed: in line with the rows of a [glassGroup], and
 * clear of the window's round corners.
 */
internal val DEV_CONSOLE_FILL_INSET = 12.dp
