package org.iloni.fetch.ui.browser

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale

/**
 * This picture of a page blurred until nothing on it can be read, to be drawn as large as the page. It is a small
 * one, as there is no detail left to keep, and blurred here rather than as it is drawn: that works without a live
 * blur too, and costs nothing per frame.
 */
internal fun ImageBitmap.blurred(): ImageBitmap {
    val source = asAndroidBitmap()
    // A hardware bitmap does not give out its pixels.
    var small = if (source.config == Bitmap.Config.ARGB_8888) source else source.copy(Bitmap.Config.ARGB_8888, false)
    // By halves, each of which takes in every pixel.
    while (small.width / 2 >= LEAST_WIDTH && small.height >= 2) small = small.scale(small.width / 2, small.height / 2)
    val width = small.width
    val height = small.height
    var pixels = IntArray(width * height)
    small.getPixels(pixels, 0, width, 0, 0, width, height)
    val radius = (width / RADIUS_SHARE).coerceAtLeast(1)
    // Three even blurs in a row are as good as a Gaussian one.
    repeat(PASSES) {
        pixels = blurRows(pixels, width, height, radius)
        pixels = blurRows(pixels, height, width, radius)
    }
    val result = createBitmap(width, height)
    result.setPixels(pixels, 0, width, 0, 0, width, height)
    return result.asImageBitmap()
}

/** Averages every pixel with [radius] others to either side, and turns rows into columns for the next pass. */
private fun blurRows(
    pixels: IntArray,
    width: Int,
    height: Int,
    radius: Int,
): IntArray {
    val turned = IntArray(pixels.size)
    val count = 2 * radius + 1
    for (y in 0 until height) {
        val row = y * width

        // Beyond its edge the picture is mirrored: nothing dark comes in from there, nor does what is at the very edge spread.
        fun at(x: Int): Int {
            val inside =
                if (x < 0) {
                    -x - 1
                } else if (x >= width) {
                    2 * width - 1 - x
                } else {
                    x
                }
            return pixels[row + inside.coerceIn(0, width - 1)]
        }
        var red = 0
        var green = 0
        var blue = 0

        fun add(
            pixel: Int,
            sign: Int,
        ) {
            red += sign * (pixel shr 16 and 0xFF)
            green += sign * (pixel shr 8 and 0xFF)
            blue += sign * (pixel and 0xFF)
        }
        for (x in -radius..radius) add(at(x), 1)
        for (x in 0 until width) {
            turned[x * height + y] = OPAQUE or (red / count shl 16) or (green / count shl 8) or (blue / count)
            add(at(x + radius + 1), 1)
            add(at(x - radius), -1)
        }
    }
    return turned
}

/** The narrowest that a picture is made, which still has no steps in it once it is as large as the page. */
private const val LEAST_WIDTH = 96

/** On a phone this is a blur of about 20 dp. */
private const val RADIUS_SHARE = 24
private const val PASSES = 3
private const val OPAQUE = 0xFF shl 24
