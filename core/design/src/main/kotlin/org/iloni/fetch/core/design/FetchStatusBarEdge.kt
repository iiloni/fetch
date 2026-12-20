package org.iloni.fetch.core.design

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.EaseInOut
import androidx.compose.animation.core.Easing
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeProgressive
import dev.chrisbanes.haze.blur.hazeBlur

/**
 * Keeps [content] (the page) clear of the status bar, so the top of the page is always in full
 * view, and fills the status bar above it with the page's own top edge: the page's top row of
 * pixels, stretched up under the status bar. [FetchStatusBarEdge] frosts that extension, so the
 * status bar takes the colors of whatever is at the top of the page.
 *
 * The extension draws the page a second time, which needs a page Compose can draw, as a live
 * blur does: it is drawn only in [FetchGlassMode.Blur] (a `TextureView` engine). Otherwise the
 * status bar shows what is behind this, which [FetchStatusBarEdge] covers with flat glass.
 *
 * While [enabled] is false, as in fullscreen and picture-in-picture, the content takes the whole
 * area. The top comes from [insets] ignoring their visibility, so the page keeps its size while
 * the system bars animate in and out.
 */
@Composable
fun FetchTopSafeArea(
    enabled: Boolean,
    modifier: Modifier = Modifier,
    insets: WindowInsets = WindowInsets.systemBarsIgnoringVisibility,
    content: @Composable () -> Unit,
) {
    val top = if (enabled) insets.topDp() else 0.dp
    val extend = top > 0.dp && FetchTheme.glass.mode == FetchGlassMode.Blur
    val page = rememberGraphicsLayer()
    Box(modifier) {
        Box(
            Modifier
                .fillMaxSize()
                .padding(top = top)
                .then(if (extend) Modifier.recordInto(page) else Modifier),
        ) {
            content()
        }
        if (extend) {
            Box(Modifier.fillMaxWidth().height(top).drawBehind { drawTopRow(page) })
        }
    }
}

/**
 * Frosts the status bar over [FetchTopSafeArea]'s extension of the page, as Safari does: the
 * pill's material at full strength over the top half of the status bar, easing out over the
 * lower half so the extension meets the page's top edge without a seam. It never covers the page
 * itself.
 *
 * In [FetchGlassMode.Blur] it is a progressive blur under [FetchColors.glassTint]. Without a live
 * blur there is no extension to frost, so the status bar is flat [FetchColors.glassFallbackTint],
 * or [FetchColors.surfaceElevated] with reduced transparency. Either way the system's icons stay
 * legible over any page. It takes no touches and says nothing to accessibility services. It
 * draws nothing while [insets] have no top; the default, the system bars, covers a desktop
 * window's caption bar as well as the status bar.
 *
 * Place it over the page, at the top, and under anything that should stay crisp.
 */
@Composable
fun FetchStatusBarEdge(
    visible: Boolean,
    modifier: Modifier = Modifier,
    insets: WindowInsets = WindowInsets.systemBarsIgnoringVisibility,
) {
    val motion = FetchTheme.motion
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(motion.quick()),
        exit = fadeOut(motion.quick()),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(insets.topDp())
                .statusBarEdge(FetchTheme.glass),
        )
    }
}

@Composable
private fun WindowInsets.topDp(): Dp = with(LocalDensity.current) { getTop(this).toDp() }

private fun Modifier.statusBarEdge(glass: FetchGlass): Modifier {
    val colors = glass.colors
    return when (glass.mode) {
        FetchGlassMode.Blur -> {
            glass.state?.let { hazeBlur(input = HazeInput.Sources(it), style = glass.styles.edge) }
                ?: background(colors.glassFallbackTint)
        }

        FetchGlassMode.Tint -> {
            background(colors.glassFallbackTint)
        }

        FetchGlassMode.Solid -> {
            background(colors.surfaceElevated)
        }
    }
}

/** Draws the content as usual and keeps a recording of it in [layer], to draw again elsewhere. */
private fun Modifier.recordInto(layer: GraphicsLayer): Modifier =
    drawWithContent {
        layer.record { this@drawWithContent.drawContent() }
        drawLayer(layer)
    }

/**
 * Stretches the top pixel row of [page] over this whole area: scaled by the area's height in
 * pixels, that row covers it and the rest of the page falls outside the clip.
 */
private fun DrawScope.drawTopRow(page: GraphicsLayer) {
    clipRect {
        scale(scaleX = 1f, scaleY = size.height, pivot = Offset.Zero) {
            drawLayer(page)
        }
    }
}

/**
 * The share of the status bar, from the top, where the frost holds at full strength. Below it
 * the frost eases out to nothing at the page's top edge. A share, not a height, so every inset
 * fades alike and the edge's style is built once per color scheme, which Haze needs (it
 * compares styles by identity).
 */
private const val EDGE_HOLD = 0.5f

/** Full strength over the top of the status bar, then a soft start and end to the fade below. */
private val EdgeFade =
    Easing { t ->
        val fade = (t - EDGE_HOLD) / (1f - EDGE_HOLD)
        if (fade <= 0f) 0f else EaseInOut.transform(fade)
    }

/** Thin glass's blur and tint, frosting the status bar and fading out toward the page. */
internal val EdgeProgressive =
    HazeProgressive.verticalGradient(
        easing = EdgeFade,
        startIntensity = 1f,
        endIntensity = 0f,
    )
