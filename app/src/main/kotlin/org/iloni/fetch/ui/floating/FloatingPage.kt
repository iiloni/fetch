package org.iloni.fetch.ui.floating

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlassShadow
import org.iloni.fetch.ui.window.ScreenEdge
import kotlin.math.roundToInt

/**
 * Lays a page out in [window], above its row, and draws it there wherever the window is. While a finger resizes the
 * window the page keeps its size, so that nothing in it wraps anew until the finger lets go: it is cut off, or the [ground]
 * under it shows where it ends.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Modifier.floatingPage(
    window: FloatingTabWindow,
    ground: () -> Color,
): Modifier {
    val round = FetchTheme.shapes.radii.dockedSheet
    if (window.isMaximized) return this
    return layout { measurable, constraints ->
        val edge = window.edge
        window.plan.settle(IntSize(constraints.maxWidth, constraints.maxHeight))
        val size = window.plan.settledSize()
        val page =
            measurable.measure(
                Constraints.fixed(
                    size.width.roundToInt(),
                    (size.height - window.rowHeight).roundToInt().coerceAtLeast(0),
                ),
            )
        layout(constraints.maxWidth, constraints.maxHeight) {
            // In its place at rest, where the engine takes its view to be, and only drawn on the way there.
            val rest = edge.rest
            page.placeWithLayer((rest.left - window.cutLeft(page.width)).roundToInt(), rest.top.roundToInt()) {
                val away = window.away
                // Aside it is still laid out, and has to be out of the way of touches as well as of sight.
                translationX = if (window.showsPage) away.x else constraints.maxWidth * 2f
                translationY = away.y
                alpha = window.pageAlpha
                shape = CutShape(window.cutOf(page.width), round.toPx(), foot = round.toPx() * window.footLeft)
                clip = true
            }
        }
    }.drawWithContent {
        val cut = window.cutOf(size.width.roundToInt())
        drawRect(ground(), topLeft = cut.topLeft, size = cut.size)
        drawContent()
    }
        // It is clear of the system's bars, as a page of Fetch's own in it is to know.
        .consumeWindowInsets(
            WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout).union(WindowInsets.safeDrawing),
        )
}

/** The shadow of [window] as a whole, of which the page and the row each have a part. */
@Composable
internal fun FloatingShadow(
    window: FloatingTabWindow,
    modifier: Modifier = Modifier,
) {
    if (window.isMaximized) return
    Box(
        modifier.layout { measurable, constraints ->
            val rest = window.plan.settle(IntSize(constraints.maxWidth, constraints.maxHeight))
            val placeable =
                measurable.measure(Constraints.fixed(rest.width.roundToInt(), rest.height.roundToInt()))
            layout(constraints.maxWidth, constraints.maxHeight) {
                placeable.placeWithLayer(rest.left.roundToInt(), rest.top.roundToInt()) {
                    val away = window.away
                    translationX = away.x
                    translationY = away.y
                    // What becomes the status bar's glass has its own by then.
                    alpha = window.alpha * (1f - window.edge.morph)
                }
            }
        },
    ) {
        Box(Modifier.fillMaxSize().fetchGlassShadow(FetchTheme.glass, FetchTheme.shapes.dockedSheet))
    }
}

/** How far from its place the window is drawn, on its way in or out, or over to the other side. */
private val FloatingTabWindow.away: Offset get() = edge.park.offset + edge.slide + edge.crossing

private val FloatingTabWindow.alpha: Float
    get() = ((if (edge.opensInPlace) 1f else edge.sight) * edge.park.alpha).coerceIn(0f, 1f)

/** That of its page alone, which draws where it waits as well, for whatever brings it in to know when it has. */
private val FloatingTabWindow.pageAlpha: Float get() = if (isCarried) 1f else alpha

/** Where the window begins in a page [width] wide. At the right the page stays at the screen's edge as the window grows away from it. */
private fun FloatingTabWindow.cutLeft(width: Int): Float =
    if (edge.edge == ScreenEdge.Right) width - edge.rest.width else 0f

/**
 * How much of the window's foot is the page's, from 1, all of it, to 0 with the row there: one that was here before gives
 * way to it, unless it came to stand over the row.
 */
private val FloatingTabWindow.footLeft: Float
    get() =
        when {
            rowHeight == 0f -> 1f
            edge.opensInPlace && !comesOverRow -> 1f - edge.sight.coerceIn(0f, 1f)
            else -> 0f
        }

/** What the window shows of a page [width] wide, in its pixels. */
private fun FloatingTabWindow.cutOf(width: Int): Rect {
    val row = rowHeight * (1f - footLeft)
    return Rect(Offset(cutLeft(width), 0f), Size(edge.rest.width, (edge.rest.height - row).coerceAtLeast(0f)))
}

private data class CutShape(
    val cut: Rect,
    val round: Float,
    /** Without the row its foot is round as well. */
    val foot: Float,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val top = CornerRadius(round)
        val bottom = CornerRadius(foot)
        return Outline.Rounded(RoundRect(cut, top, top, bottom, bottom))
    }
}
