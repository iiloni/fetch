package org.iloni.fetch.ui.tabs

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * How the other tabs' cards come in around a page that a finger takes into the switcher: from [scale], about the
 * middle of the page's place, and [rise] below where they rest. They go by how far in the switcher is, never by where
 * the finger is, and are at rest by [doneAt] of the way, so what the finger aims at stands still.
 */
internal data class OtherCards(
    val scale: Float,
    val rise: Dp,
    val doneAt: Float,
) {
    /** Where they are at [fraction] of the way in, the page filling [page] at 0. */
    fun zoom(
        page: Rect,
        fraction: Float,
        density: Density,
    ): Zoom {
        val left = 1f - ramp(fraction, doneAt)
        val scale = 1f + (scale - 1f) * left
        val below = with(density) { rise.toPx() } * left
        return Zoom(scale, page.center.x * (1f - scale), page.center.y * (1f - scale) + below)
    }

    companion object {
        /** They shrink a little, as the page does, so that it still reads as stepping back from the tab. */
        val UnderAPage = OtherCards(scale = 1.08f, rise = 24.dp, doneAt = 0.75f)
    }
}
