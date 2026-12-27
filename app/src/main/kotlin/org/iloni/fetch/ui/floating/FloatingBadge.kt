package org.iloni.fetch.ui.floating

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.icons.FetchIcons

/** Marks a tab's icon, while [shown], as that of a tab in a floating window: a small one at its lower end. */
@Composable
internal fun Modifier.floatingBadge(shown: Boolean): Modifier {
    if (!shown) return this
    val colors = FetchTheme.colors
    val window = rememberVectorPainter(FetchIcons.FloatingWindow)
    return drawWithContent {
        drawContent()
        val ground = BADGE.toPx()
        val beyond = BEYOND.toPx()
        val left = if (layoutDirection == LayoutDirection.Ltr) size.width - ground + beyond else -beyond
        val middle = Offset(left + ground / 2, size.height + beyond - ground / 2)
        drawCircle(colors.glassFallbackTint, ground / 2, middle)
        val glyph = GLYPH.toPx()
        translate(middle.x - glyph / 2, middle.y - glyph / 2) {
            with(window) { draw(size.copy(glyph, glyph), colorFilter = ColorFilter.tint(colors.content)) }
        }
    }
}

private val BADGE = 14.dp
private val GLYPH = 11.dp

/** How far it stands out from the icon's corner. */
private val BEYOND = 4.dp
