package org.iloni.fetch.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import org.iloni.fetch.core.design.FetchTheme

/**
 * What holds a group of things on thick glass together: one thin wash, which the glass shows through (ADR 0002). What is in it, in rows or
 * side by side, stands [GLASS_GROUP_INSET] from its edge and has no ground of its own but the [shape][GlassGroupItemShape] a press shows in.
 */
@Composable
internal fun Modifier.glassGroup(): Modifier = clip(FetchTheme.shapes.card).background(FetchTheme.colors.glassGroup)

/** Concentric with the group's corners. */
internal val GlassGroupItemShape: Shape
    @Composable get() = FetchTheme.shapes.control

/** Between two rows of a group, short of its sides. */
@Composable
internal fun GlassGroupLine(modifier: Modifier = Modifier) {
    HorizontalDivider(
        modifier.padding(horizontal = FetchTheme.spacing.sm, vertical = FetchTheme.spacing.xxs),
        color = FetchTheme.colors.glassBorder,
    )
}

/** Around what is in a group. A list has it above and below as its content's padding, so that rows scroll through it. */
internal val GLASS_GROUP_INSET = 4.dp
