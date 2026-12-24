package org.iloni.fetch.core.engine.gecko

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.ceil
import kotlin.math.roundToInt

/** ARGB pixels along the top and the bottom of a page, in rows of [SAMPLE_WIDTH_PX]. */
internal class PageEdgePixels(
    val top: IntArray,
    /** A deeper strip of the top, for the background at its sides. */
    val topArea: IntArray,
    val bottom: IntArray,
)

/**
 * The top [TOP_EDGE_DP] and [TOP_AREA_DP] and the bottom [BOTTOM_EDGE_DP] of the page this view
 * shows, scaled down to [SAMPLE_WIDTH_PX] wide, as ARGB pixels. Read straight from the view
 * GeckoView renders into, which costs a small picture: GeckoView's own `capturePixels` reads back
 * the whole page at full size. Null when that view has no frame yet.
 */
internal suspend fun View.readPageEdges(): PageEdgePixels? {
    if (width <= 0 || height <= 0) return null
    val density = resources.displayMetrics.density
    val topPx = (TOP_EDGE_DP * density).roundToInt().coerceIn(1, height)
    val areaPx = (TOP_AREA_DP * density).roundToInt().coerceIn(1, height)
    val bottomPx = (BOTTOM_EDGE_DP * density).roundToInt().coerceIn(1, height)
    return when (val target = renderTarget()) {
        is TextureView -> target.readEdges(topPx, areaPx, bottomPx)
        is SurfaceView -> target.readEdges(topPx, areaPx, bottomPx)
        else -> null
    }
}

/** All of what this view shows, at its own size, without asking the engine for it. Null when it has no frame yet. */
internal suspend fun View.readFrame(): Bitmap? =
    when (val target = renderTarget()) {
        is TextureView -> {
            target.takeIf { it.isAvailable && it.width > 0 && it.height > 0 }?.bitmap
        }

        is SurfaceView -> {
            target
                .takeIf {
                    it.width > 0 && it.height > 0
                }?.run { copy(Rect(0, 0, width, height), width, height) }
        }

        else -> {
            null
        }
    }

/** The `TextureView` or `SurfaceView` GeckoView adds for the backend in use. */
private fun View.renderTarget(): View? =
    when (this) {
        is TextureView, is SurfaceView -> this
        is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).renderTarget() }
        else -> null
    }

private fun TextureView.readEdges(
    topPx: Int,
    areaPx: Int,
    bottomPx: Int,
): PageEdgePixels? {
    if (!isAvailable || width <= 0) return null
    // A texture can only be read whole, so read it small: an edge is then a few rows.
    val scaledHeight = (height.toLong() * SAMPLE_WIDTH_PX / width).toInt().coerceAtLeast(1)
    val frame = getBitmap(SAMPLE_WIDTH_PX, scaledHeight) ?: return null

    fun rows(px: Int) = ceil(px.toFloat() * scaledHeight / height).toInt().coerceIn(1, scaledHeight)
    val bottomRows = rows(bottomPx)
    return try {
        PageEdgePixels(
            top = frame.rows(0, rows(topPx)),
            topArea = frame.rows(0, rows(areaPx)),
            bottom = frame.rows(scaledHeight - bottomRows, bottomRows),
        )
    } finally {
        frame.recycle()
    }
}

private suspend fun SurfaceView.readEdges(
    topPx: Int,
    areaPx: Int,
    bottomPx: Int,
): PageEdgePixels? {
    val top = readStrip(Rect(0, 0, width, topPx)) ?: return null
    val topArea = readStrip(Rect(0, 0, width, areaPx)) ?: return null
    val bottom = readStrip(Rect(0, height - bottomPx, width, height)) ?: return null
    return PageEdgePixels(top, topArea, bottom)
}

private suspend fun SurfaceView.readStrip(strip: Rect): IntArray? =
    copy(strip, SAMPLE_WIDTH_PX, SURFACE_ROWS)?.rows(0, SURFACE_ROWS)

private suspend fun SurfaceView.copy(
    area: Rect,
    toWidth: Int,
    toHeight: Int,
): Bitmap? {
    if (!holder.surface.isValid) return null
    // Not recycled: a cancelled read leaves the copy still writing into it.
    val pixels = Bitmap.createBitmap(toWidth, toHeight, Bitmap.Config.ARGB_8888)
    val result =
        suspendCancellableCoroutine { done ->
            PixelCopy.request(
                this,
                area,
                pixels,
                { done.resume(it) },
                Handler(Looper.getMainLooper()),
            )
        }
    return pixels.takeIf { result == PixelCopy.SUCCESS }
}

private fun Bitmap.rows(
    first: Int,
    count: Int,
): IntArray {
    val pixels = IntArray(width * count)
    getPixels(pixels, 0, width, 0, first, width, count)
    return pixels
}

/** How much of the top of the page decides the status bar's color: what sits right below it. */
private const val TOP_EDGE_DP = 8

/** How much of the top of the page decides its background there: deep enough to look past a line of text. */
private const val TOP_AREA_DP = 32

/** How much of the bottom of the page decides the bottom edge's: what the space below the bar shows. */
private const val BOTTOM_EDGE_DP = 32

/** Enough columns that text and icons along the edge stay a minority of the pixels. */
internal const val SAMPLE_WIDTH_PX = 96

/** The rows a `SurfaceView`'s edge is copied into: the copy scales the edge to fit. */
private const val SURFACE_ROWS = 4
