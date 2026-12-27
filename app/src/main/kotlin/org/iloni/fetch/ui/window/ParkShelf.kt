package org.iloni.fetch.ui.window

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlassFade
import org.iloni.fetch.core.design.fetchGlassShadow
import org.iloni.fetch.core.design.fetchGlassThick
import kotlin.math.roundToInt

/**
 * The foot of a window that parks at the top, as it becomes the glass across the whole status bar, whose icons lie on it.
 * It is the window's own at first, and goes up with it. On the last of the way ([EdgeWindowState.morph]) it reaches out to
 * the sides of the screen and stays behind over the bar, while the window goes on over the edge. The [ParkHandle] hangs
 * from it and is of one piece with it, as two glasses would show a seam. So is the handle of the window [beside] this one,
 * parked there too ([EdgeWindowState.isOnShelfOf]).
 */
@Composable
internal fun ParkShelf(
    state: EdgeWindowState,
    shown: Boolean,
    modifier: Modifier = Modifier,
    beside: EdgeWindowState? = null,
) {
    val sight by animateFloatAsState(if (shown) 1f else 0f, FetchTheme.motion.quick(), label = "parkShelf")
    val isThere by remember(state) { derivedStateOf { state.morph > 0f } }
    if (!isThere) return
    val density = LocalDensity.current
    val screen = LocalWindowInfo.current.containerSize.width
    val radii = FetchTheme.shapes.radii
    val statusBar = state.statusBar
    val morph = state.morph
    val shape =
        with(density) {
            val bleed = SHELF_BLEED.toPx()
            // Without a jolt where it parts from the window, or where it comes to rest.
            val away = morph * morph * (3f - 2f * morph)
            val reach = state.park.reach
            ShelfShape(
                top = (bleed + reach - state.foot).coerceAtLeast(0f),
                foot = bleed + reach + statusBar * away,
                left = (bleed + state.rest.left) * (1f - away),
                right = (bleed + screen - state.rest.right) * (1f - away),
                corner = radii.dockedSheet.toPx() * (1f - away),
                handles =
                    listOfNotNull(state, beside).map {
                        ShelfHandle(
                            foot = bleed + it.park.reach + statusBar + PARK_HANDLE_DEPTH.toPx(),
                            width = it.handleWidth.toFloat(),
                            middle = it.handleShift + it.swipe.by,
                            // It grows as the handle settles, rather than being there at once.
                            hollow = HOLLOW.toPx() * it.morph,
                        )
                    },
                round = radii.card.toPx(),
            )
        }
    Box(
        modifier
            // At rest its sides and top are off the screen, with their line and light.
            .layout { measurable, constraints ->
                val bleed = SHELF_BLEED.roundToPx()
                val glass =
                    measurable.measure(
                        Constraints.fixed(constraints.maxWidth + bleed * 2, shape.height.roundToInt()),
                    )
                layout(constraints.maxWidth, (glass.height - bleed).coerceAtLeast(0)) { glass.place(-bleed, -bleed) }
                // While it is the window's foot, it is there with the window.
            }.fetchGlassFade { 1f - morph * (1f - sight * state.swipe.alpha(density)) }
            .testTag(PARK_SHELF_TAG),
    ) {
        // The window has a shadow of its own, which goes with it.
        val shade = Modifier.matchParentSize().fetchGlassFade { (morph * SHADE_SOONER).coerceAtMost(1f) }
        Spacer(shade.fetchGlassShadow(FetchTheme.glass, shape))
        Spacer(Modifier.matchParentSize().fetchGlassThick(FetchTheme.glass, shape, castsShadow = false))
    }
}

/** For a window at the top that is glass all over: its foot is the [ParkShelf]'s as soon as that is there. */
internal fun Modifier.leavesFootToShelf(state: EdgeWindowState): Modifier =
    drawWithContent {
        if (state.morph == 0f) {
            drawContent()
        } else {
            // Its shadow reaches out of it.
            val around = size.maxDimension
            clipRect(-around, -around, size.width + around, size.height - state.foot) {
                this@drawWithContent.drawContent()
            }
        }
    }

/** A handle hanging down to [foot], [middle] away from that of the screen, with [hollow] corners where it meets the strip. */
private data class ShelfHandle(
    val foot: Float,
    val width: Float,
    val middle: Float,
    val hollow: Float,
)

/**
 * A strip from [top] to [foot], as far from either side as [left] and [right], whose lower corners are a [corner]. From it
 * hang the [handles], [round] at their own foot. All of it in pixels, for a surface as high as this is: a lower one, as the
 * glass's shadow asks for, has as much less of it on every side.
 */
private data class ShelfShape(
    val top: Float,
    val foot: Float,
    val left: Float,
    val right: Float,
    val corner: Float,
    val handles: List<ShelfHandle>,
    val round: Float,
) : Shape {
    val height: Float get() = maxOf(foot, handles.maxOfOrNull { it.foot } ?: 0f)

    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val less = (height.roundToInt() - size.height).coerceAtLeast(0f)
        val foot = (this.foot - less).coerceAtLeast(top)
        val end = (size.width - right).coerceAtLeast(left)
        val bend = minOf(corner, foot - top, (end - left) / 2)
        val hanging = handles.filter { it.foot > this.foot }.sortedByDescending { it.middle }
        val path =
            Path().apply {
                moveTo(left, top)
                lineTo(end, top)
                corner(Offset(end - bend, foot - bend), bend, from = RIGHT, sweep = QUARTER)
                for (handle in hanging) {
                    val half = ((handle.width - less) / 2).coerceAtLeast(round)
                    val from = size.width / 2 + handle.middle - half
                    val to = size.width / 2 + handle.middle + half
                    val low = handle.foot - less
                    val inner = minOf(handle.hollow, low - foot - round).coerceAtLeast(0f)
                    corner(Offset(to + inner, foot + inner), inner, from = TOP, sweep = -QUARTER)
                    corner(Offset(to - round, low - round), round, from = RIGHT, sweep = QUARTER)
                    corner(Offset(from + round, low - round), round, from = BOTTOM, sweep = QUARTER)
                    corner(Offset(from - inner, foot + inner), inner, from = RIGHT, sweep = -QUARTER)
                }
                corner(Offset(left + bend, foot - bend), bend, from = BOTTOM, sweep = QUARTER)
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

/** How much sooner than its shape its shadow is there. */
private const val SHADE_SOONER = 4f

const val PARK_SHELF_TAG = "park_shelf"
