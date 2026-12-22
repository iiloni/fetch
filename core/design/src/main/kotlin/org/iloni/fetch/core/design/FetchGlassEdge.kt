package org.iloni.fetch.core.design

import androidx.compose.animation.core.EaseInOut
import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.blur.hazeBlur

/** The screen edge a [fetchGlassEdge] stands at. */
enum class FetchGlassEdge { Top, Bottom }

/** The sizes of [fetchGlassEdge]. */
object FetchGlassEdgeDefaults {
    /** How far a band reaches past whatever floats over it, for its feather to ease out in. */
    val Feather: Dp = 32.dp
}

/**
 * The glass that content scrolls under at an [edge] of the screen, after Catch's: thin
 * glass, solid along the edge and feathered out toward the content, so content slides under it
 * without a hard line or a bar. Size it to reach past whatever floats over it (a pill), and fade
 * it in only while content is actually under it.
 *
 * With a live blur it blurs the source the screen marked ([fetchGlassSource]); without one it is
 * [FetchColors.glassFallbackTint], feathered alike; with reduced transparency it is the screen's
 * [FetchColors.background], crisp. It has no shadow or border: it is part of the screen, not a
 * surface floating over it.
 */
fun Modifier.fetchGlassEdge(
    glass: FetchGlass,
    edge: FetchGlassEdge,
): Modifier {
    val state = glass.state
    val fill =
        when {
            glass.mode == FetchGlassMode.Solid -> {
                Modifier.background(glass.colors.background)
            }

            glass.mode == FetchGlassMode.Blur && state != null -> {
                Modifier.hazeBlur(
                    input = HazeInput.Sources(state),
                    style = if (edge == FetchGlassEdge.Top) glass.styles.topEdge else glass.styles.bottomEdge,
                )
            }

            else -> {
                val tint = glass.colors.glassFallbackTint
                Modifier.drawBehind { drawRect(edgeBrush(tint, edge)) }
            }
        }
    return this.then(fill).then(GlassBoundaryElement)
}

/**
 * [color] solid over the part of the band nearest the [edge], then eased out to clear, with
 * enough stops that the ease shows no bands.
 */
internal fun edgeBrush(
    color: Color,
    edge: FetchGlassEdge,
): Brush {
    val stops =
        (0..EDGE_STOPS).map { step ->
            val t = step / EDGE_STOPS.toFloat()
            val alpha = 1f - EaseInOut.transform(t)
            (EDGE_SOLID + (1f - EDGE_SOLID) * t) to color.copy(alpha = color.alpha * alpha)
        }
    val fromEdge = listOf(0f to color) + stops
    val ordered =
        if (edge == FetchGlassEdge.Top) {
            fromEdge
        } else {
            fromEdge.map { (offset, stopColor) -> (1f - offset) to stopColor }.reversed()
        }
    return Brush.verticalGradient(*ordered.toTypedArray())
}

/** The share of the band, from the edge, that stays solid before the feather starts. */
private const val EDGE_SOLID = 0.4f

private const val EDGE_STOPS = 8
