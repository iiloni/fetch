package org.iloni.fetch.ui.peek

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import org.iloni.fetch.core.design.FetchHaptics
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.PagePull
import org.iloni.fetch.ui.window.DragAway
import org.iloni.fetch.ui.window.FloatingWindow

/**
 * What a preview's window and the pill it is parked in know of each other, for the one to turn into the other: the
 * window goes to where the pill is, and out of it, and the two trade places on the way.
 */
@Stable
class PeekDock {
    /** Where the pill rests, in the root's pixels, or [Rect.Zero] while there is none. */
    internal var bounds: Rect by mutableStateOf(Rect.Zero)

    /**
     * How much there is to see of the pill, from 0 to 1, while a window goes into it or has come out of it, to be read
     * while drawing. Null while the pill comes and goes by itself.
     */
    internal var share: (() -> Float)? by mutableStateOf(null)
}

/** A finger that drags the preview's [window] off its place, and what letting go there does ([onAway]). */
@Stable
internal class PeekDrag(
    val window: FloatingWindow,
    private val haptics: () -> FetchHaptics,
    /** Whether a way sideways is another than up or down. A page is only ever pulled up or down, however askew. */
    private val knowsSideways: Boolean = true,
    private val onAway: (DragAway) -> Unit,
) {
    /** What letting go does where the finger is, which it has been told of by touch. */
    private var aimed: DragAway? = null

    fun start(at: Offset) {
        aimed = null
        window.grab(at)
    }

    fun move(
        by: Offset,
        density: Density,
    ) {
        window.dragTo(by)
        val aim = window.aim(density)?.let(::meant)
        if (aim != null && aim != aimed) haptics().pillSnap()
        aimed = aim
    }

    fun end(
        velocity: Offset,
        density: Density,
    ) {
        val way = window.release(velocity, density)?.let(::meant) ?: return
        // A flick is off before it has come as far.
        if (aimed == null) haptics().pillSnap()
        onAway(way)
    }

    fun cancel() = window.springBack()

    private fun meant(way: DragAway): DragAway = if (knowsSideways) way else DragAway.UpOrDown
}

/**
 * The engine's pulls on the page of a preview, handed on to a [drag] of its window. A swipe so soon after the page has
 * scrolled that it belongs to the scroll is left to the page: the last of those that take a long page to its end often
 * finds it there already.
 */
@Stable
internal class PeekPull(
    private val drag: PeekDrag,
) {
    private val tracker = VelocityTracker()
    private var gesture: Long? = null
    private var isPulling = false
    private var scrolledAt = Long.MIN_VALUE / 2

    fun onScrolled(atMillis: Long) {
        if (!isPulling) scrolledAt = atMillis
    }

    /** The finger is at [pull], [page] being where its page is. True while the window follows it. */
    fun onPull(
        pull: PagePull,
        page: Offset,
        density: Density,
    ): Boolean {
        if (gesture != pull.downMillis) {
            gesture = pull.downMillis
            isPulling = pull.timeMillis - scrolledAt >= RESTING_MILLIS
            tracker.resetTracking()
            if (isPulling) drag.start(page + Offset(pull.grabX, pull.grabY))
        }
        if (!isPulling) return false
        val by = Offset(pull.across, pull.down)
        // The surface tells where the finger is and when, not its speed.
        tracker.addPosition(pull.timeMillis, by)
        drag.move(by, density)
        return true
    }

    fun onEnd(
        released: Boolean,
        density: Density,
    ) {
        gesture = null
        if (!isPulling) return
        isPulling = false
        val velocity = tracker.calculateVelocity()
        if (released) drag.end(Offset(velocity.x, velocity.y), density) else drag.cancel()
    }

    internal companion object {
        /** As long as the page has to be still for a flick to open the tab switcher (`PullToTabs`). */
        const val RESTING_MILLIS = 500L
    }
}

@Composable
internal fun rememberPeekPull(
    session: EngineSession,
    window: FloatingWindow,
    onAway: () -> Unit,
): PeekPull {
    val haptics by rememberUpdatedState(FetchTheme.haptics)
    val away by rememberUpdatedState(onAway)
    val pull = remember(window) { PeekPull(PeekDrag(window, { haptics }, knowsSideways = false) { away() }) }
    LaunchedEffect(pull, session) {
        session.scroll
            .map { it.scrollY }
            .distinctUntilChanged()
            .drop(1)
            .collect { pull.onScrolled(SystemClock.uptimeMillis()) }
    }
    return pull
}
