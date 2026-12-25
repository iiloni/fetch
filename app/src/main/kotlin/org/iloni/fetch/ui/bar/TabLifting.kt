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

/** The chip a tab was lifted from, as the strip has it now: it may scroll, resize or close meanwhile. */
interface LiftedChip {
    /** The tab as the strip last showed it. */
    val tab: TabStripItem

    /** Where the chip is in the root, or was when last there. Read in layout, it follows the strip. */
    fun bounds(): Rect

    /** Whether all of the chip is in sight, neither scrolled past an end of the strip nor gone from it. */
    val isWhole: Boolean
}

/** Takes a tab held in the strip out of it, and carries it with the finger. Positions are the root's. */
interface TabLift {
    /** How much of [tabId]'s chip shows, from 0 while the tab is out of the strip to 1. Read while drawing. */
    fun chipAlpha(tabId: String): Float

    /** Whether a tab is out of the strip under the finger. */
    val isHolding: Boolean

    /** Whether [tab] can go to a side of the screen by the chip's own actions, for assistive technology. */
    val offersSides: Boolean

    /** [chip] was held at [finger]. False leaves the touch to the strip. */
    fun onLift(
        chip: LiftedChip,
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
 * and the swipe up stay as they are, and none of them answers a touch that lifted a tab. [side] and [top] are
 * around the list in the strip, [gap] is the end of every entry's room in it, and chips under the New tab button, in the last [endZone], do not count.
 */
@Composable
internal fun Modifier.tabLifting(
    lift: TabLift?,
    list: LazyListState,
    tabs: List<TabStripItem>,
    side: Dp,
    top: Dp,
    endZone: Dp,
    gap: Dp,
    enabled: Boolean,
): Modifier {
    val latestTabs by rememberUpdatedState(tabs)
    val place = remember { StripPlace() }
    val direction = LocalLayoutDirection.current
    if (lift == null || !enabled) return this
    return onPlaced { place.coordinates = it }
        .pointerInput(lift, list, side, top, endZone, gap, direction) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val chips = StripChips(list, side.toPx(), top.toPx(), endZone.toPx(), gap.toPx(), direction)
                val held = chips.at(down.position, size) ?: return@awaitEachGesture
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
                val tab = latestTabs.firstOrNull { it.id == held && it.closable } ?: return@awaitEachGesture
                val finger = place.toRoot(down.position) ?: return@awaitEachGesture
                val chip = StripLiftedChip(tab, { latestTabs }, chips, place)
                if (!lift.onLift(chip, finger)) return@awaitEachGesture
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

/** Where the chips of the strip are in it. */
private class StripChips(
    private val list: LazyListState,
    private val side: Float,
    private val top: Float,
    private val endZone: Float,
    private val gap: Float,
    private val direction: LayoutDirection,
) {
    /** The key of the entry at [position]. */
    fun at(
        position: Offset,
        size: IntSize,
    ): String? {
        val fromStart = (if (direction == LayoutDirection.Ltr) position.x else size.width - position.x) - side
        if (fromStart < 0f || fromStart > room(size)) return null
        val item =
            list.layoutInfo.visibleItemsInfo.firstOrNull {
                fromStart >= it.offset && fromStart < it.offset + it.size - gap
            }
        return item?.key as? String
    }

    fun bounds(
        id: String,
        size: IntSize,
    ): Rect? {
        val item = item(id) ?: return null
        val width = (item.size - gap).coerceAtLeast(0f)
        val left =
            if (direction == LayoutDirection.Ltr) side + item.offset else size.width - side - item.offset - width
        return Rect(left, top, left + width, size.height - top)
    }

    /** Up to a [gap] short of whole, as rounding leaves some, is whole: the strip's feather only starts there. */
    fun isWhole(
        id: String,
        size: IntSize,
    ): Boolean {
        val item = item(id) ?: return false
        return item.offset >= -gap && item.offset + item.size - gap <= room(size) + gap
    }

    private fun item(id: String) = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == id }

    /** How much of the strip is clear of the New tab button. */
    private fun room(size: IntSize) = size.width - side * 2 - endZone
}

private class StripLiftedChip(
    private var lastTab: TabStripItem,
    private val tabs: () -> List<TabStripItem>,
    private val chips: StripChips,
    private val strip: StripPlace,
) : LiftedChip {
    private val id = lastTab.id
    private var lastBounds = Rect.Zero

    init {
        bounds()
    }

    override val tab: TabStripItem
        get() = tabs().firstOrNull { it.id == id }?.also { lastTab = it } ?: lastTab

    override fun bounds(): Rect {
        val inStrip = strip.size?.let { chips.bounds(id, it) } ?: return lastBounds
        val topLeft = strip.toRoot(inStrip.topLeft) ?: return lastBounds
        return Rect(topLeft, inStrip.size).also { lastBounds = it }
    }

    override val isWhole: Boolean get() = strip.size?.let { chips.isWhole(id, it) } == true
}

/** Where the strip is. Not state: only a touch asks. */
private class StripPlace {
    var coordinates: LayoutCoordinates? = null

    /** Null once the strip has gone. */
    val size: IntSize? get() = coordinates?.takeIf { it.isAttached }?.size

    fun toRoot(at: Offset): Offset? = coordinates?.takeIf { it.isAttached }?.localToRoot(at)
}
