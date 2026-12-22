package org.iloni.fetch.core.engine.gecko

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Whether the surface a session is shown in has its page in it yet. A session keeps its page as
 * it moves between views, but each view starts with an empty surface, which stays clear until the
 * compositor's first frame arrives, long after the session last said it had painted.
 *
 * Neither the engine's word nor a frame is enough. It reports the first paint before that frame
 * is on the surface, and it sends frames without the page: white ones before a new page paints
 * (one of which may arrive just after the report), and a black one as it takes up a new surface.
 * So the surface counts once the page has painted and what is in it is not one flat color. A page
 * that is one flat color counts [settleMs] later.
 */
internal class SurfacePaintGate(
    private val scope: CoroutineScope,
    private val settleMs: Long = SETTLE_MS,
) {
    private val mutablePainted = MutableStateFlow(false)
    val painted: StateFlow<Boolean> = mutablePainted.asStateFlow()

    private var settling: Job? = null

    /** The session has a new, empty surface, none at all, or no page left to draw in it. */
    fun reset() {
        settling?.cancel()
        settling = null
        mutablePainted.value = false
    }

    /**
     * The surface has a new frame, or the page, if it [hasPage] painted, just did. [isFlat] looks
     * at the surface, which costs a small read back, so it is asked only until the page is there.
     */
    fun onChange(
        hasPage: Boolean,
        isFlat: () -> Boolean,
    ) {
        if (mutablePainted.value || !hasPage) return
        if (!isFlat()) {
            settling?.cancel()
            mutablePainted.value = true
        } else if (settling == null) {
            settling =
                scope.launch {
                    delay(settleMs)
                    mutablePainted.value = true
                }
        }
    }

    private companion object {
        const val SETTLE_MS = 500L
    }
}

/** Whether [pixels] are all the same color. */
internal fun isFlat(pixels: IntArray): Boolean = pixels.all { it == pixels[0] }
