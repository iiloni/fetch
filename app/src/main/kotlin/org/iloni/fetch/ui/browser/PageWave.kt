package org.iloni.fetch.ui.browser

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.math.floor

/**
 * Where the wave of blur stands on a page area [width] pixels wide, in pixels from its left, with
 * the strip of pages at [position]; null with a page in place. It moves with the finger, from past
 * the right edge to past the left one as the next page to the right comes in, and keeps clear of
 * the edges by its [reach], so it is never there with a page in place.
 */
internal fun waveCrest(
    position: Float,
    width: Float,
    reach: Float,
): Float? {
    val come = position - floor(position)
    return if (come == 0f || width <= 0f) null else width + reach - come * (width + 2 * reach)
}

/** How far the wave blurs to each side of its crest, thinning out. */
private fun Density.waveReach(width: Float) = (width * REACH_SHARE).coerceAtMost(MAX_REACH.toPx())

/**
 * The page area, status bar included, under the wave ([TabSwipeStyle.Blur][org.iloni.fetch.core.data.settings.TabSwipeStyle.Blur]):
 * a band of blur, strongest at its crest and gone at its [reach][waveReach], that crosses the pages
 * with the finger while the rest of them stays sharp and still. It covers the line where one page
 * turns into the other ([wavedPage]). Blurred in two passes, over the band alone.
 *
 * Shaders need Android 13. Before it, the pages only melt into one another along that line.
 */
@Composable
internal fun Modifier.pageWave(
    stack: PageStack,
    enabled: Boolean,
): Modifier {
    if (!enabled || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return this
    val blur = remember { WaveBlur() }
    return graphicsLayer {
        val reach = waveReach(size.width)
        renderEffect =
            waveCrest(stack.slide.position, size.width, reach)
                ?.let { blur.at(it, reach, WAVE_BLUR.toPx(), size).asComposeRenderEffect() }
    }
}

/**
 * A page in [slot], or what goes with it, on its own side of the wave: the one drawn over the other
 * ends at the crest, softly. [isOver] says whether this is the one; read while drawing.
 */
internal fun Modifier.wavedPage(
    stack: PageStack,
    slot: Int,
    isOver: () -> Boolean = { stack.over == slot },
): Modifier =
    graphicsLayer {
        compositingStrategy =
            if (stack.over != null && isOver()) CompositingStrategy.Offscreen else CompositingStrategy.Auto
    }.drawWithContent {
        drawContent()
        if (stack.over == null || !isOver()) return@drawWithContent
        val reach = waveReach(size.width)
        val position = stack.slide.position
        val crest = waveCrest(position, size.width, reach) ?: return@drawWithContent
        // The page to the left of the wave shows up to it, the one to the right from it on.
        val isLeft = slot == floor(position).toInt()
        val half = reach * SEAM_SHARE
        drawRect(
            Brush.horizontalGradient(
                if (isLeft) listOf(Color.Black, Color.Transparent) else listOf(Color.Transparent, Color.Black),
                startX = crest - half,
                endX = crest + half,
            ),
            blendMode = BlendMode.DstIn,
        )
    }

/** Blurs what it is given by a radius that rises toward the crest and falls again. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class WaveBlur {
    private val across = RuntimeShader(WAVE_SHADER)
    private val down = RuntimeShader(WAVE_SHADER)

    fun at(
        crest: Float,
        reach: Float,
        radius: Float,
        size: Size,
    ): RenderEffect {
        for (pass in listOf(across, down)) {
            pass.setFloatUniform("crest", crest)
            pass.setFloatUniform("reach", reach)
            pass.setFloatUniform("size", size.width, size.height)
        }
        across.setFloatUniform("spread", radius, 0f)
        down.setFloatUniform("spread", 0f, radius)
        return RenderEffect.createChainEffect(
            RenderEffect.createRuntimeShaderEffect(down, "page"),
            RenderEffect.createRuntimeShaderEffect(across, "page"),
        )
    }
}

private const val WAVE_SHADER = """
uniform shader page;
uniform float crest;
uniform float reach;
uniform float2 size;
uniform float2 spread;

half4 main(float2 at) {
    float near = 1.0 - abs(at.x - crest) / reach;
    if (near <= 0.0) return page.eval(at);
    float2 blur = spread * near * near * (3.0 - 2.0 * near);
    if (blur.x + blur.y < 0.5) return page.eval(at);
    // Each pixel samples from a slightly different start, or fine text would leave a grid.
    float start = fract(52.9829189 * fract(dot(floor(at), float2(0.06711056, 0.00583715)))) - 0.5;
    half4 sum = half4(0.0);
    float total = 0.0;
    for (int i = -12; i <= 12; i++) {
        float o = (float(i) + start) / 12.0;
        float weight = exp(-4.0 * o * o);
        sum += page.eval(clamp(at + blur * o, float2(0.5), size - 0.5)) * weight;
        total += weight;
    }
    return sum / total;
}
"""

/** The blur at the crest. */
private val WAVE_BLUR = 28.dp

/** The wave's reach to each side, as a share of the page area's width and at most. */
private const val REACH_SHARE = 0.32f
private val MAX_REACH = 160.dp

/** How much of the reach the pages take to turn into one another, where the blur is strong. */
private const val SEAM_SHARE = 0.45f
