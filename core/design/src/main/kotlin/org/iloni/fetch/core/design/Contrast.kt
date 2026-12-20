package org.iloni.fetch.core.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance

/**
 * WCAG 2 contrast ratio between two colors, from 1 to 21. A translucent [foreground] is
 * composited over [background] first, as it would be painted.
 */
fun contrastRatio(
    foreground: Color,
    background: Color,
): Float {
    val painted = if (foreground.alpha < 1f) foreground.compositeOver(background) else foreground
    val a = painted.luminance() + 0.05f
    val b = background.luminance() + 0.05f
    return maxOf(a, b) / minOf(a, b)
}
