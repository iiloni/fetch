package org.iloni.fetch.ui.bar

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.lerp
import org.iloni.fetch.core.data.settings.BarForm
import org.iloni.fetch.core.design.FetchTheme

/**
 * The bar's glass on its way between one row and two: as round as the [pill] at [pillHeight], and as
 * the [card], concentric with the address's field in it, at [cardHeight]. Going by the height alone it keeps pace
 * with whatever morphs it, the bar or the tab switcher, without a state to read on every frame.
 */
@Immutable
internal data class BarCardShape(
    private val pill: Dp,
    private val card: Dp,
    private val pillHeight: Dp,
    private val cardHeight: Dp,
) : Shape {
    fun radiusAt(height: Dp): Dp =
        lerp(pill, card, ((height - pillHeight) / (cardHeight - pillHeight)).coerceIn(0f, 1f))

    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val radius = with(density) { radiusAt(size.height.toDp()).toPx() }.coerceAtMost(size.minDimension / 2)
        return Outline.Rounded(RoundRect(size.toRect(), CornerRadius(radius)))
    }
}

@Composable
internal fun barCardShape(): BarCardShape {
    val spacing = FetchTheme.spacing
    val radii = FetchTheme.shapes.radii
    // Either card: they are equally tall.
    return BarCardShape(radii.pill, radii.dockedSheet, spacing.pillHeight, spacing.barHeight(BarForm.TwoRows))
}
