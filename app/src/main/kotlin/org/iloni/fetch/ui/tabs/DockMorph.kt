package org.iloni.fetch.ui.tabs

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.ui.BackPreview
import kotlin.math.roundToInt

/**
 * The switcher's dock turning into the bar of what can be done with the selected tabs, and back: one
 * piece of glass, the toggle's, widens over New tab and Done, which make way, while the toggle's face
 * blurs away and the bar's comes into focus on it. A Back gesture, which would end the selection, takes it
 * part of the way back.
 */
@Stable
internal class DockMorph {
    val progress = Animatable(0f, FetchMotion.FRACTION_THRESHOLD).apply { updateBounds(lowerBound = 0f) }

    var selecting by mutableStateOf(false)
    var back: BackPreview? by mutableStateOf(null)

    /** The toggle's width, which the glass widens from. */
    var togglePx by mutableIntStateOf(0)

    /** 0 as the dock, 1 as the bar, or a little past it as it lands. Read it while drawing or laying out. */
    val fraction: Float get() = progress.value * (1f - BACK_SHARE * (back?.progress ?: 0f))

    /** The bar is there, if only on its way in or out. */
    val hasBar by derivedStateOf { selecting || progress.value > 0f }

    val toggleAlpha: Float get() = leavingFace(fraction)
    val barAlpha: Float get() = comingFace(fraction)

    /** How wide the glass is now in a dock [width] wide. */
    fun glassPx(width: Float): Float = togglePx + (width - togglePx) * fraction
}

@Composable
internal fun rememberDockMorph(
    selecting: Boolean,
    back: BackPreview?,
): DockMorph {
    val motion = FetchTheme.motion
    val morph = remember { DockMorph() }
    morph.selecting = selecting
    // With reduced motion it stays put until Back goes through.
    morph.back = back.takeUnless { motion.reducedMotion }
    LaunchedEffect(morph, selecting) {
        morph.progress.animateTo(if (selecting) 1f else 0f, motion.bar(FetchMotion.FRACTION_THRESHOLD))
    }
    return morph
}

/** The dock's glass where no shell brings it ([DockShell]), as wide as [morph] has it. */
@Composable
internal fun DockGlass(
    morph: DockMorph,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .layout { measurable, constraints ->
                val width = morph.glassPx(constraints.maxWidth.toFloat()).roundToInt().coerceAtLeast(0)
                val placeable = measurable.measure(Constraints.fixed(width, constraints.maxHeight))
                layout(constraints.maxWidth, constraints.maxHeight) { placeable.placeRelative(0, 0) }
            }.fetchGlassThick(FetchTheme.glass, FetchTheme.shapes.pill)
            .testTag(TAB_DOCK_GLASS_TAG),
    )
}

/** The toggle's face, which goes as the dock becomes the bar. */
internal fun Modifier.toggleFace(morph: DockMorph): Modifier = dockFace { morph.toggleAlpha }

/** What a piece of the dock's glass shows, blurring away as another takes its place there. */
internal fun Modifier.dockFace(shown: () -> Float): Modifier =
    graphicsLayer {
        val face = shown()
        alpha = face
        renderEffect = morphBlur((1f - face) * MORPH_BLUR.toPx())
    }

/** How much shows of the face that goes, [fraction] of the way to the next, and of the one that comes. */
internal fun leavingFace(fraction: Float): Float = 1f - ramp(fraction, TOGGLE_FADE)

internal fun comingFace(fraction: Float): Float = ramp(fraction - BAR_FROM, 1f - BAR_FROM)

/** The bar's face, never past the glass it is on (with corners of [radius]). */
internal fun Modifier.barFace(
    morph: DockMorph,
    radius: Dp,
): Modifier =
    graphicsLayer {
        val face = morph.barAlpha
        alpha = face
        renderEffect = morphBlur((1f - face) * MORPH_BLUR.toPx())
        clip = morph.fraction < 1f
        shape = FromTheStart(morph.glassPx(size.width), radius.toPx())
    }

/** A rounded rect [width] wide from the start edge. */
private class FromTheStart(
    private val width: Float,
    private val radius: Float,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val left = if (layoutDirection == LayoutDirection.Ltr) 0f else size.width - width
        return Outline.Rounded(RoundRect(left, 0f, left + width, size.height, CornerRadius(radius)))
    }
}

/** How much of the way back to the dock a Back gesture takes the bar before it goes through. */
private const val BACK_SHARE = 0.4f

/** The toggle's face is gone by here, and the bar's starts to come in there. */
private const val TOGGLE_FADE = 0.4f
private const val BAR_FROM = 0.3f

const val TAB_DOCK_GLASS_TAG = "tab_dock_glass"
