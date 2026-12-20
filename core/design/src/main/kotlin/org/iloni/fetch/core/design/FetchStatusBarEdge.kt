package org.iloni.fetch.core.design

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.EaseInOut
import androidx.compose.animation.core.Easing
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.systemBars
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeProgressive
import dev.chrisbanes.haze.blur.hazeBlur

/**
 * Softens the top edge where the page scrolls under the status bar, as Safari does: the page
 * blurs into thin glass toward the top, so the system's icons stay legible over any page while
 * the page still shows through below them. Over the status bar the effect holds at full
 * strength, then eases out over a feather half as tall as the status bar.
 *
 * It is the pill's material faded out, in every [FetchGlassMode]: a progressive blur under
 * [FetchColors.glassTint], or without a live blur [FetchColors.glassFallbackTint], or with
 * reduced transparency [FetchColors.surfaceElevated], each fading to nothing. It takes no
 * touches and says nothing to accessibility services, so the page under it works as before.
 * It draws nothing while [insets] have no top, such as while the system bars are hidden. The
 * default, the system bars, covers a desktop window's caption bar as well as the status bar.
 *
 * Place it at the top of the screen, over the page and under anything that should stay crisp.
 */
@Composable
fun FetchStatusBarEdge(
    visible: Boolean,
    modifier: Modifier = Modifier,
    insets: WindowInsets = WindowInsets.systemBars,
) {
    val motion = FetchTheme.motion
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(motion.quick()),
        exit = fadeOut(motion.quick()),
    ) {
        val statusBar = with(LocalDensity.current) { insets.getTop(this).toDp() }
        Box(
            Modifier
                .fillMaxWidth()
                .height(statusBar * (1f + EDGE_FEATHER))
                .statusBarEdge(FetchTheme.glass),
        )
    }
}

private fun Modifier.statusBarEdge(glass: FetchGlass): Modifier {
    val styles = glass.styles
    return when (glass.mode) {
        FetchGlassMode.Blur -> {
            glass.state?.let { hazeBlur(input = HazeInput.Sources(it), style = styles.edge) }
                ?: background(styles.edgeTint)
        }

        FetchGlassMode.Tint -> {
            background(styles.edgeTint)
        }

        FetchGlassMode.Solid -> {
            background(styles.edgeSolid)
        }
    }
}

/** The feather below the status bar, as a share of the status bar's height. */
private const val EDGE_FEATHER = 0.5f

/**
 * The share of the edge's height that the status bar takes. The feather is a fixed share of
 * the status bar, so every inset fades alike and the edge's styles are built once per color
 * scheme, which Haze needs (it compares styles by identity).
 */
private const val EDGE_HOLD = 1f / (1f + EDGE_FEATHER)

/** Full strength over the status bar, then a soft start and end to the fade below it. */
private val EdgeFade =
    Easing { t ->
        val fade = (t - EDGE_HOLD) / (1f - EDGE_HOLD)
        if (fade <= 0f) 0f else EaseInOut.transform(fade)
    }

/** Thin glass's blur and tint at full strength over the status bar, fading out below it. */
internal val EdgeProgressive =
    HazeProgressive.verticalGradient(
        easing = EdgeFade,
        startIntensity = 1f,
        endIntensity = 0f,
    )

/** [color] over the status bar, fading out along [EdgeFade] below it. */
internal fun edgeScrim(color: Color): Brush {
    val fade =
        List(EDGE_FADE_STOPS + 1) { step ->
            val t = EDGE_HOLD + (1f - EDGE_HOLD) * step / EDGE_FADE_STOPS
            // Fading the color's own alpha, not toward transparent black, keeps the fade from greying.
            t to color.copy(alpha = color.alpha * (1f - EdgeFade.transform(t)))
        }
    return Brush.verticalGradient(*(listOf(0f to color) + fade).toTypedArray())
}

private const val EDGE_FADE_STOPS = 8
