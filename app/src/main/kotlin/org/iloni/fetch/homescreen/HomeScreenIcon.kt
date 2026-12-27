package org.iloni.fetch.homescreen

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withClip
import org.iloni.fetch.core.design.LightFetchColors
import org.iloni.fetch.core.design.R as DesignR

/**
 * The picture of a page's icon on the home screen: an adaptive icon's one layer, whose edges the launcher cuts to its
 * own shape. As on the new tab page, [siteIcon] is on a light plate, or else [title]'s first letter, both within
 * what every shape leaves. The launcher shows it in either theme, so the plate is always the light one.
 */
internal fun homeScreenIcon(
    context: Context,
    siteIcon: Bitmap?,
    title: String,
): Bitmap {
    val dp = context.resources.displayMetrics.density
    val size = (LAYER_DP * dp).toInt()
    val center = size / 2f
    val layer = createBitmap(size, size)
    val canvas = Canvas(layer)
    canvas.drawColor(LightFetchColors.iconPlate.toArgb())
    if (siteIcon != null) {
        // The whole of it, whatever its proportions.
        val scale = ICON_DP * dp / maxOf(siteIcon.width, siteIcon.height)
        val halfWidth = siteIcon.width * scale / 2
        val halfHeight = siteIcon.height * scale / 2
        val place = RectF(center - halfWidth, center - halfHeight, center + halfWidth, center + halfHeight)
        val corner = ICON_CORNER_DP * dp
        val shape = Path().apply { addRoundRect(place, corner, corner, Path.Direction.CW) }
        canvas.withClip(shape) {
            drawBitmap(siteIcon, null, place, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        }
    } else {
        val letter = title.firstOrNull { it.isLetterOrDigit() }?.uppercase().orEmpty()
        val paint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = LightFetchColors.accent.toArgb()
                textAlign = Paint.Align.CENTER
                textSize = LETTER_DP * dp
                typeface = ResourcesCompat.getFont(context, DesignR.font.figtree_semibold)
            }
        canvas.drawText(letter, center, center - (paint.ascent() + paint.descent()) / 2, paint)
    }
    return layer
}

/** An adaptive icon's layer. Every launcher shows the 66 dp circle in its middle. */
private const val LAYER_DP = 108f

/** Its corners are just within that circle. */
private const val ICON_DP = 46f
private const val ICON_CORNER_DP = 8f
private const val LETTER_DP = 38f
