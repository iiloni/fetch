package org.iloni.fetch.core.design

import android.graphics.BlurMaskFilter
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * A drop shadow as CSS's `box-shadow` draws one: the shape grown by [spread] (shrunk when it is
 * negative), moved down by [offsetY] and blurred by [blur].
 */
@Immutable
internal data class SoftShadow(
    val blur: Dp,
    val color: Color,
    val spread: Dp = 0.dp,
    val offsetY: Dp = 0.dp,
)

/**
 * Draws [shadow] behind the content, blurred straight onto the canvas.
 *
 * Compose's `dropShadow` renders its blur into a bitmap only `blur + spread` larger than the
 * shape, but the blur reaches further than that, so a negative spread cuts the shadow off in a
 * straight line, visible above and below a pill over a light page. Drawn with the platform's
 * blur mask, the shadow fades out completely.
 */
internal fun Modifier.softShadow(
    shape: Shape,
    shadow: SoftShadow,
): Modifier =
    drawWithCache {
        val spread = shadow.spread.toPx()
        val grown = Size((size.width + spread * 2).coerceAtLeast(0f), (size.height + spread * 2).coerceAtLeast(0f))
        val path = Path().apply { addOutline(shape.createOutline(grown, layoutDirection, this@drawWithCache)) }
        val outline = path.asAndroidPath()
        val blur = shadow.blur.toPx()
        val paint =
            android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = shadow.color.toArgb()
                if (blur > 0f) maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
            }
        val dx = -spread
        val dy = shadow.offsetY.toPx() - spread
        onDrawBehind {
            if (grown.isEmpty()) return@onDrawBehind
            drawIntoCanvas { canvas ->
                val native = canvas.nativeCanvas
                native.save()
                native.translate(dx, dy)
                native.drawPath(outline, paint)
                native.restore()
            }
        }
    }
