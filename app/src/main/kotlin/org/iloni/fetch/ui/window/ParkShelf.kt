package org.iloni.fetch.ui.window

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
 * top. It fades in as the window goes up there ([EdgeWindowState.shelf]). Once the [ParkHandle] reaches it, the two are
 * one piece ([isShelfJoined]), which this draws: two glasses would show a seam. The handle of the window [beside] this one,
 * parked there too, is of the same piece ([EdgeWindowState.isOnShelfOf]).
 */
@Composable
internal fun ParkShelf(
    state: EdgeWindowState,
    statusBar: Float,
    shown: Boolean,
    modifier: Modifier = Modifier,
    beside: EdgeWindowState? = null,
) {
    val sight by animateFloatAsState(if (shown) 1f else 0f, FetchTheme.motion.quick(), label = "parkShelf")
    val isThere by remember(state) { derivedStateOf { state.shelf > 0f } }
    if (!isThere || statusBar == 0f) return
    val density = LocalDensity.current
    val radius = FetchTheme.shapes.radii.card
    val shape =
        with(density) {
            val bleed = SHELF_BLEED.toPx()
            ShelfShape(
                strip = bleed + statusBar,
                handles =
                    listOfNotNull(state, beside).filter { it.isShelfJoined(statusBar, density) }.map {
                        val reach = it.park.reach
                        ShelfHandle(
                            foot = bleed + reach + statusBar + PARK_HANDLE_DEPTH.toPx(),
                            width = it.handleWidth.toFloat(),
                            middle = it.handleShift + it.swipe.by,
                            // It grows as the handle settles, rather than being there at once.
                            hollow =
                                HOLLOW.toPx() *
                                    (1f - reach / (statusBar + EdgePark.EDGE_FADE.toPx())).coerceIn(0f, 1f),
                        )
                    },
                round = radius.toPx(),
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
            }.fetchGlassFade { sight * state.shelf * state.swipe.alpha(density) }
            .fetchGlassThick(FetchTheme.glass, shape)
            .testTag(PARK_SHELF_TAG),
    )
}

/** Whether the handle has come up to the shelf over a [statusBar] that high, in pixels. */
internal fun EdgeWindowState.isShelfJoined(
    statusBar: Float,
    density: Density,
): Boolean =
    shelf == 1f && statusBar > 0f && park.reach - with(density) { EdgePark.EDGE_FADE.toPx() } <= statusBar

/** A handle hanging down to [foot], [middle] away from that of the screen, with [hollow] corners where it meets the strip. */
private data class ShelfHandle(
    val foot: Float,
    val width: Float,
    val middle: Float,
    val hollow: Float,
)

/**
 * A strip down to [strip] with the [handles] that hang from it, whose corners are [round] at the foot. All of it in pixels,
 * for a surface as high as this is: a lower one, as the glass's shadow asks for, has as much less of it on every side.
 */
private data class ShelfShape(
    val strip: Float,
    val handles: List<ShelfHandle>,
    val round: Float,
) : Shape {
    val height: Float get() = maxOf(strip, handles.maxOfOrNull { it.foot } ?: 0f)

    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val less = (height.roundToInt() - size.height).coerceAtLeast(0f)
        val foot = (strip - less).coerceAtLeast(0f)
        val hanging = handles.filter { it.foot > strip }.sortedByDescending { it.middle }
        if (hanging.isEmpty()) return Outline.Rectangle(Rect(0f, 0f, size.width, foot))
        val path =
            Path().apply {
                lineTo(size.width, 0f)
                lineTo(size.width, foot)
                for (handle in hanging) {
                    val half = ((handle.width - less) / 2).coerceAtLeast(round)
                    val left = size.width / 2 + handle.middle - half
                    val right = size.width / 2 + handle.middle + half
                    val end = handle.foot - less
                    val inner = minOf(handle.hollow, end - foot - round).coerceAtLeast(0f)
                    corner(Offset(right + inner, foot + inner), inner, from = TOP, sweep = -QUARTER)
                    corner(Offset(right - round, end - round), round, from = RIGHT, sweep = QUARTER)
                    corner(Offset(left + round, end - round), round, from = BOTTOM, sweep = QUARTER)
                    corner(Offset(left - inner, foot + inner), inner, from = RIGHT, sweep = -QUARTER)
                }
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
