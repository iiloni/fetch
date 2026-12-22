package org.iloni.fetch.core.engine

import android.graphics.Bitmap

/** A page's icon, decoded and at most [MAX_SIZE_PX] on its longer side. */
data class EngineFavicon(
    /** The page it was loaded for: its site is whose icon this is. */
    val pageUrl: String,
    val icon: Bitmap,
) {
    companion object {
        /** Crisp in the largest slot that shows one (28 dp) on the densest screens. */
        const val MAX_SIZE_PX = 96
    }
}
