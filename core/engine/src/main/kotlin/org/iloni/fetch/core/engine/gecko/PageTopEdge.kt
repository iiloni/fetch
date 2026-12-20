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

/**
 * The top [TOP_EDGE_DP] of the page this view shows, scaled down to [SAMPLE_WIDTH_PX] wide, as
 * ARGB pixels. Read straight from the view GeckoView renders into, which costs a few rows of
 * pixels: GeckoView's own `capturePixels` reads back the whole page at full size. Null when
 * that view has no frame yet.
 */
internal suspend fun View.readPageTopEdge(): IntArray? {
    if (width <= 0 || height <= 0) return null
    val edgePx = (TOP_EDGE_DP * resources.displayMetrics.density).roundToInt().coerceIn(1, height)
    return when (val target = renderTarget()) {
        is TextureView -> target.readTopEdge(edgePx)
        is SurfaceView -> target.readTopEdge(edgePx)
        else -> null
    }
}

/** The `TextureView` or `SurfaceView` GeckoView adds for the backend in use. */
private fun View.renderTarget(): View? =
    when (this) {
        is TextureView, is SurfaceView -> this
        is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).renderTarget() }
        else -> null
    }

private fun TextureView.readTopEdge(edgePx: Int): IntArray? {
    if (!isAvailable || width <= 0) return null
    // A texture can only be read whole, so read it small: the edge is then a row or two.
    val scaledHeight = (height.toLong() * SAMPLE_WIDTH_PX / width).toInt().coerceAtLeast(1)
    val frame = getBitmap(SAMPLE_WIDTH_PX, scaledHeight) ?: return null
    val rows = ceil(edgePx.toFloat() * scaledHeight / height).toInt().coerceIn(1, scaledHeight)
    return try {
        frame.rows(rows)
    } finally {
        frame.recycle()
    }
}

private suspend fun SurfaceView.readTopEdge(edgePx: Int): IntArray? {
    if (!holder.surface.isValid) return null
    // Not recycled: a cancelled read leaves the copy still writing into it.
    val edge = Bitmap.createBitmap(SAMPLE_WIDTH_PX, SURFACE_ROWS, Bitmap.Config.ARGB_8888)
    val result =
        suspendCancellableCoroutine { done ->
            PixelCopy.request(
                this,
                Rect(0, 0, width, edgePx),
                edge,
                { done.resume(it) },
                Handler(Looper.getMainLooper()),
            )
        }
    return if (result == PixelCopy.SUCCESS) edge.rows(SURFACE_ROWS) else null
}

private fun Bitmap.rows(count: Int): IntArray {
    val pixels = IntArray(width * count)
    getPixels(pixels, 0, width, 0, 0, width, count)
    return pixels
}

/** How much of the top of the page decides the status bar's color: what sits right below it. */
private const val TOP_EDGE_DP = 8

/** Enough columns that text and icons along the edge stay a minority of the pixels. */
private const val SAMPLE_WIDTH_PX = 96

/** The rows a `SurfaceView`'s edge is copied into: the copy scales the edge to fit. */
private const val SURFACE_ROWS = 4
