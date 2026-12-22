package org.iloni.fetch.core.engine

/**
 * The colors behind the [top] and the [bottom] of a page as it is shown, as ARGB colors, and the
 * page's [background] at its top: what shows at its sides there, whatever stands between them.
 */
data class PageEdgeColors(
    val top: Int,
    val background: Int,
    val bottom: Int,
)

/**
 * The background color behind whatever [pixels] (ARGB) show: the average of the most common
 * shade, after grouping colors into bins of nearby shades so antialiased edges and subtle
 * noise count with the color they belong to. Text, icons and lines cover too few pixels to win.
 *
 * When no shade covers [DOMINANT_SHARE] of the opaque pixels, as across a photo or a busy
 * pattern, there is no single background, and the average of them all is used: a blend of
 * what is there rather than one arbitrary detail of it. Pixels that are not opaque, which a
 * page that has not painted yet leaves, are ignored; null when none is opaque.
 */
internal fun pageBackgroundColor(pixels: IntArray): Int? {
    val counts = IntArray(BINS)
    val sums = LongArray(BINS * 3)
    var opaque = 0
    var red = 0L
    var green = 0L
    var blue = 0L
    for (pixel in pixels) {
        if (pixel ushr 24 != OPAQUE) continue
        val r = pixel shr 16 and 0xFF
        val g = pixel shr 8 and 0xFF
        val b = pixel and 0xFF
        val bin = (r shr SHADE_SHIFT shl (2 * SHADE_BITS)) or (g shr SHADE_SHIFT shl SHADE_BITS) or (b shr SHADE_SHIFT)
        counts[bin]++
        sums[bin * 3] += r.toLong()
        sums[bin * 3 + 1] += g.toLong()
        sums[bin * 3 + 2] += b.toLong()
        red += r
        green += g
        blue += b
        opaque++
    }
    if (opaque == 0) return null
    val fullest = counts.indices.maxBy { counts[it] }
    val count = counts[fullest]
    return if (count >= opaque * DOMINANT_SHARE) {
        argb(sums[fullest * 3] / count, sums[fullest * 3 + 1] / count, sums[fullest * 3 + 2] / count)
    } else {
        argb(red / opaque, green / opaque, blue / opaque)
    }
}

/**
 * The background at the sides of [pixels], rows of [width] (ARGB). Buttons, cards and pictures
 * keep clear of a page's sides, however much of its middle they fill, while its background and
 * the headers and banners that take its place reach them. Null when nothing there is opaque.
 */
internal fun pageSideColor(
    pixels: IntArray,
    width: Int,
): Int? {
    val side = (width * SIDE_SHARE).toInt().coerceAtLeast(1)
    return pageBackgroundColor(
        pixels.filterIndexed { i, _ -> i % width < side || i % width >= width - side }.toIntArray(),
    )
}

private fun argb(
    red: Long,
    green: Long,
    blue: Long,
): Int = (OPAQUE shl 24) or (red.toInt() shl 16) or (green.toInt() shl 8) or blue.toInt()

private const val OPAQUE = 0xFF

// Sixteen shades a channel: close enough to merge antialiasing and noise, far enough apart to
// keep a background from the text drawn on it.
private const val SHADE_BITS = 4
private const val SHADE_SHIFT = 8 - SHADE_BITS
private const val BINS = 1 shl (3 * SHADE_BITS)

/** The share of the pixels one shade needs to count as the background. */
private const val DOMINANT_SHARE = 0.3f

/** The share of the page's width that counts as each of its sides. */
private const val SIDE_SHARE = 0.1f
