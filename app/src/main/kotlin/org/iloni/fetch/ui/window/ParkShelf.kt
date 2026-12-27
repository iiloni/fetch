package org.iloni.fetch.ui.window

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlassFade
import org.iloni.fetch.core.design.fetchGlassThick
import kotlin.math.roundToInt

/**
 * The window's own glass across the whole status bar, whose icons lie on it, while the window of [state] is parked at the
 * top. It comes down as the window goes up there ([EdgeWindowState.shelf]). Once the [ParkHandle], [handleWidth] wide,
 * reaches it, the two are one piece ([isShelfJoined]), which this draws: two glasses would show a seam.
 *
 * [slid] is how far the handle has been swiped along the edge, and [alpha] what that leaves of it all.
 */
@Composable
internal fun ParkShelf(
    state: EdgeWindowState,
    statusBar: Float,
    handleWidth: Int,
    shown: Boolean,
    slid: () -> Float,
    alpha: () -> Float,
    modifier: Modifier = Modifier,
) {
    val sight by animateFloatAsState(if (shown) 1f else 0f, FetchTheme.motion.quick(), label = "parkShelf")
    val share = state.shelf
    if (share == 0f || statusBar == 0f) return
    val density = LocalDensity.current
    val radius = FetchTheme.shapes.radii.card
    val reach = state.park.reach
    val shape =
        with(density) {
            val bleed = SHELF_BLEED.toPx()
            val isJoined = state.isShelfJoined(statusBar, density)
            ShelfShape(
                strip = bleed + statusBar * share,
                handle = if (isJoined) bleed + reach + statusBar + PARK_HANDLE_DEPTH.toPx() else 0f,
                handleWidth = handleWidth.toFloat(),
                shift = slid(),
                round = radius.toPx(),
                // It grows as the handle settles, rather than being there at once.
                hollow = HOLLOW.toPx() * (1f - reach / (statusBar + EdgePark.EDGE_FADE.toPx())).coerceIn(0f, 1f),
            )
        }
    Spacer(
        modifier
            // Its sides and top are off the screen, with their line and light.
            .layout { measurable, constraints ->
                val bleed = SHELF_BLEED.roundToPx()
                val glass =
                    measurable.measure(
                        Constraints.fixed(constraints.maxWidth + bleed * 2, shape.height.roundToInt()),
                    )
                layout(constraints.maxWidth, (glass.height - bleed).coerceAtLeast(0)) { glass.place(-bleed, -bleed) }
            }.fetchGlassFade { sight * alpha() }
            .fetchGlassThick(FetchTheme.glass, shape)
            .testTag(PARK_SHELF_TAG),
    )
}

/** Whether the handle has come up to the shelf over a [statusBar] that high, in pixels. */
internal fun EdgeWindowState.isShelfJoined(
    statusBar: Float,
    density: Density,
): Boolean =
    shelf > 0f && statusBar > 0f &&
        park.reach - with(density) { EdgePark.EDGE_FADE.toPx() } <= statusBar * shelf

/**
 * A strip down to [strip], and a handle in its middle down to [handle], or 0 for none, with [round] corners at its foot and
 * [hollow] ones where the two meet. All of it in pixels, for a surface as high as this is: a lower one, as the glass's
 * shadow asks for, has as much less of it on every side.
 */
private data class ShelfShape(
    val strip: Float,
    val handle: Float,
    val handleWidth: Float,
    val shift: Float,
    val round: Float,
    val hollow: Float,
) : Shape {
    val height: Float get() = maxOf(strip, handle)

    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val less = (height.roundToInt() - size.height).coerceAtLeast(0f)
        val foot = (strip - less).coerceAtLeast(0f)
        if (handle <= strip) return Outline.Rectangle(Rect(0f, 0f, size.width, foot))
        val half = ((handleWidth - less) / 2).coerceAtLeast(round)
        val left = size.width / 2 + shift - half
        val right = size.width / 2 + shift + half
        val end = handle - less
        val inner = minOf(hollow, end - foot - round).coerceAtLeast(0f)
        val path =
            Path().apply {
                lineTo(size.width, 0f)
                lineTo(size.width, foot)
                corner(Offset(right + inner, foot + inner), inner, from = TOP, sweep = -QUARTER)
                corner(Offset(right - round, end - round), round, from = RIGHT, sweep = QUARTER)
                corner(Offset(left + round, end - round), round, from = BOTTOM, sweep = QUARTER)
                corner(Offset(left - inner, foot + inner), inner, from = RIGHT, sweep = -QUARTER)
                lineTo(0f, foot)
                close()
            }
        return Outline.Generic(path)
    }

    /** On to and around a quarter of the circle about [center]. */
    private fun Path.corner(
        center: Offset,
        radius: Float,
        from: Float,
        sweep: Float,
    ) = arcTo(Rect(center, radius), from, sweep, forceMoveTo = false)

    private companion object {
        const val RIGHT = 0f
        const val BOTTOM = 90f
        const val TOP = 270f
        const val QUARTER = 90f
    }
}

/** Enough that the shadow, which is drawn from a smaller shape, is as strong at the sides of the screen as in its middle. */
private val SHELF_BLEED = 24.dp
private val HOLLOW = 12.dp

const val PARK_SHELF_TAG = "park_shelf"
