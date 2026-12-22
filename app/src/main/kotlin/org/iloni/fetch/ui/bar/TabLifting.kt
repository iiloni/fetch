package org.iloni.fetch.ui.bar

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection

/** Takes a tab held in the strip out of it, and carries it with the finger. Positions are the root's. */
interface TabLift {
    /** How much of [tabId]'s chip shows, from 0 while the tab is out of the strip to 1. Read while drawing. */
    fun chipAlpha(tabId: String): Float

    /** Whether a tab is out of the strip under the finger. */
    val isHolding: Boolean

    /** Whether [tab] can go to a side of the screen by the chip's own actions, for assistive technology. */
    val offersSides: Boolean

    /** The tab in [chip] was held at [finger]. False leaves the touch to the strip. */
    fun onLift(
        tab: TabStripItem,
        chip: Rect,
        finger: Offset,
    ): Boolean

    fun onMove(finger: Offset)

    fun onRelease()

    /** The touch ended without letting go: a second finger, or the strip went away. */
    fun onCancel()

    /** Opens [tab] on the left or the right without a drag. */
    fun openBeside(
        tab: TabStripItem,
        onLeft: Boolean,
    ): Boolean
}

/**
 * Press and hold on a chip of the strip lifts its tab out ([TabLift]). It watches ahead of everything
 * else in the strip and takes the touch over only once the hold is up, so taps, the list's scroll
 * and the swipe up stay as they are, and none of them answers a touch that lifted a tab. [inset] is
 * around the list in the strip, [gap] is the end of every entry's room in it, and chips under the New tab button, in the last [endZone], do not count.
 */
@Composable
internal fun Modifier.tabLifting(
    lift: TabLift?,
    list: LazyListState,
    tabs: List<TabStripItem>,
    inset: Dp,
    endZone: Dp,
    gap: Dp,
    enabled: Boolean,
): Modifier {
    val latestTabs by rememberUpdatedState(tabs)
    val place = remember { StripPlace() }
    val direction = LocalLayoutDirection.current
    if (lift == null || !enabled) return this
    return onPlaced { place.coordinates = it }
        .pointerInput(lift, list, inset, endZone, gap, direction) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val chip =
                    chipAt(down.position, list, inset.toPx(), endZone.toPx(), gap.toPx(), size, direction)
                        ?: return@awaitEachGesture
                val slop = viewConfiguration.touchSlop
                // Null once the hold is up; anything else is a tap, a scroll or a swipe.
                val ended =
                    withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull { it.id == down.id }
                            if (change == null || !change.pressed || event.changes.size > 1 ||
                                (change.position - down.position).getDistance() > slop
                            ) {
                                break
                            }
                        }
                    }
                if (ended != null) return@awaitEachGesture
                val tab = latestTabs.firstOrNull { it.id == chip.id && it.closable } ?: return@awaitEachGesture
                val from = place.toRoot(chip.bounds.topLeft) ?: return@awaitEachGesture
                val finger = place.toRoot(down.position) ?: return@awaitEachGesture
                if (!lift.onLift(tab, Rect(from, chip.bounds.size), finger)) return@awaitEachGesture
                var released = false
                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id }
                        val wasConsumed = change?.isConsumed == true
                        val isUp = change?.changedToUp() == true
                        event.changes.forEach { it.consume() }
                        if (change == null || wasConsumed || event.changes.count { it.pressed } > 1) break
                        place.toRoot(change.position)?.let(lift::onMove)
                        if (isUp) {
                            released = true
                            lift.onRelease()
                            break
                        }
                        if (!change.pressed) break
                    }
                } finally {
                    // Cancelled along with the strip, too.
                    if (!released) lift.onCancel()
                }
            }
        }
}

private class HitChip(
    val id: String,
    val bounds: Rect,
)

private fun chipAt(
    at: Offset,
    list: LazyListState,
    inset: Float,
    endZone: Float,
    gap: Float,
    size: IntSize,
    direction: LayoutDirection,
): HitChip? {
    val fromStart = (if (direction == LayoutDirection.Ltr) at.x else size.width - at.x) - inset
    if (fromStart < 0f || fromStart > size.width - inset * 2 - endZone) return null
    val item =
        list.layoutInfo.visibleItemsInfo.firstOrNull { fromStart >= it.offset && fromStart < it.offset + it.size - gap }
            ?: return null
    val width = item.size - gap
    val left = if (direction == LayoutDirection.Ltr) inset + item.offset else size.width - inset - item.offset - width
    return HitChip(item.key as? String ?: return null, Rect(left, inset, left + width, size.height - inset))
}

/** Where the strip is. Not state: only a touch asks. */
private class StripPlace {
    var coordinates: LayoutCoordinates? = null

    fun toRoot(at: Offset): Offset? = coordinates?.takeIf { it.isAttached }?.localToRoot(at)
}
