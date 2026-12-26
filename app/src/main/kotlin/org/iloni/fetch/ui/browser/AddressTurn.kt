package org.iloni.fetch.ui.browser

import androidx.compose.animation.core.animate
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.iloni.fetch.core.design.FetchMotion

/**
 * The addresses in the pill following a swipe between tabs whose pages do not slide, as in split view. Where the
 * pages do, the addresses go by them ([PageSlide]).
 */
@Stable
internal class AddressTurn(
    private val scope: CoroutineScope,
    /** How far the finger goes for the whole way from one address to the next, in pixels. */
    private val distance: Float,
) {
    /** How far the active tab's address is to the right of its place, 1 being out of the pill. */
    var offset by mutableFloatStateOf(0f)
        private set

    /** Where it was when the finger took it; null while none holds it. */
    private var heldAt: Float? = null
    private var settling: Job? = null

    /** The finger is [by] pixels from where it began. */
    fun follow(by: Float) {
        val held = heldAt ?: offset.also { heldAt = it }
        settling?.cancel()
        offset = (held + by / distance).coerceIn(-1f, 1f)
    }

    /**
     * The finger let go: on to the tab on that [side] (-1 is left, 1 right), which is about to be the active one,
     * or with 0 back. Nothing if it did not have them ([follow]). Either address goes on from where it is.
     */
    fun release(
        side: Int,
        motion: FetchMotion,
    ) {
        if (heldAt == null) return
        heldAt = null
        settling?.cancel()
        offset += side
        if (offset == 0f) return
        settling =
            scope.launch {
                animate(offset, 0f, animationSpec = motion.pane(FetchMotion.FRACTION_THRESHOLD)) { value, _ ->
                    offset = value
                }
            }
    }
}
