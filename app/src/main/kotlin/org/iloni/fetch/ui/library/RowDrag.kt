package org.iloni.fetch.ui.library

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.lazy.grid.LazyGridItemInfo
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toOffset
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchHaptics
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchTheme
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

/** Rows side by side in a list that trade places among themselves: their [keys], the first at [start] in the list. */
internal data class RowGroup(
    val start: Int,
    val keys: List<String>,
)

/**
 * Putting a list's rows in order by hand. Holding one lifts it, and moved on from there it goes with the
 * finger while the others of its group make room. Let go without having moved, it was only held. The new order is
 * written once, as the row is let go, and a drag that ends any other way (Back, a fold, a second finger)
 * leaves every row where it was, as with the new tab page's shortcuts.
 *
 * Rows may be of any height, and a group may have several columns.
 */
@Stable
internal class RowDrag(
    private val grid: LazyGridState,
    private val scope: CoroutineScope,
) {
    var motion = FetchMotion()
    var haptics: FetchHaptics? = null

    /** The held row is on its way: it is being moved, not chosen. */
    var onDragStart: () -> Unit = {}

    /** The finger let go of a row that it did not move. */
    var onDrop: () -> Unit = {}
    var onReorder: (keys: List<String>) -> Unit = {}

    /** Whether rows can be moved at all. */
    var isEnabled = false

    /** How far a held row moves before it is being dragged, and how close to an end the list scrolls. */
    var slop = 0f
    var scrollZone = 0f

    /** What the list leaves clear at its foot, and beside its rows. */
    var foot = 0f
    var inset = 0f

    /** The row under the finger. */
    var heldKey by mutableStateOf<String?>(null)
        private set
    private var isMoving by mutableStateOf(false)

    /** The row above the others: the held one, or the last one on its way down. */
    private var raisedKey by mutableStateOf<String?>(null)

    /** From flat, 0, to raised, 1. */
    private val height = Animatable(0f)

    /** What is left of a let go row's way from [releasedAt] to its place, from 1 to 0. */
    private var remaining by mutableStateOf(Animatable(0f))
    private var releasedAt = Offset.Zero
    private var settling: Job? = null

    /** The order shown in place of the stored one: the drag's, and then the one being written. */
    var order by mutableStateOf<List<String>?>(null)
        private set
    private var orderBefore: List<String>? = null
    private var shown = emptyList<RowGroup>()
    private var stored = emptyList<RowGroup>()

    /** The finger in the list, while there is one. */
    private var finger by mutableStateOf<Offset?>(null)
    private var liftedAt = Offset.Zero
    private var liftedFrom = Offset.Zero

    /** Where in the row the finger has it: a share of its width, which a row at the end of a group may change. */
    private var gripAcross = 0f

    private val listHeight: Float get() =
        grid.layoutInfo.viewportSize.height
            .toFloat()

    /**
     * How hard the finger pulls at an end of the list, from -1 at its top to 1 at its foot. Nothing once the end of
     * the row's own group is in sight: it can go no further, and its place would leave the list without it.
     */
    val pull: Float
        get() {
            val at = finger
            if (at == null || !isMoving || scrollZone <= 0f) return 0f
            val group = heldKey?.let(::groupOf) ?: return 0f
            val up = ((scrollZone - at.y) / scrollZone).coerceIn(0f, 1f)
            val down = ((at.y - (listHeight - foot - scrollZone)) / scrollZone).coerceIn(0f, 1f)
            val pull = down - up
            val end = placeAt(if (pull < 0f) group.start else group.start + group.keys.lastIndex) ?: return pull
            val isInSight = if (pull < 0f) end.offset.y >= 0 else end.offset.y + end.size.height <= listHeight - foot
            return if (isInSight) 0f else pull
        }

    /** [rows] as the list shows them. Ones the order does not know keep their places. */
    fun <T : Any> arrange(
        rows: List<T>,
        keyOf: (T) -> String,
    ): List<T> {
        val order = order ?: return rows
        val byKey = rows.associateBy(keyOf)
        val named = order.filter(byKey::containsKey)
        val isNamed = named.toHashSet()
        val next = named.iterator()
        return rows.map { if (keyOf(it) in isNamed) byKey.getValue(next.next()) else it }
    }

    /** The list shows the groups [shown], which are [stored] like that. */
    fun onShown(
        shown: List<RowGroup>,
        stored: List<RowGroup>,
    ) {
        this.shown = shown
        this.stored = stored
        // Gone some other way while it was held: there is nothing left to move.
        val held = heldKey
        if (held != null && groupOf(held) == null) onCancel()
    }

    private fun groupOf(key: String): RowGroup? = shown.firstOrNull { key in it.keys }

    private fun placeAt(index: Int): LazyGridItemInfo? =
        grid.layoutInfo.visibleItemsInfo.firstOrNull {
            it.index ==
                index
        }

    private fun rowOf(key: String): LazyGridItemInfo? = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }

    /** A finger is on the list at [at], or no longer. */
    fun onTouch(at: Offset?) {
        finger = at
    }

    /**
     * A row was held, by a finger that may go on to drag it, or by a key or assistive technology. Says whether this
     * has it from here on, until [onDragStart] or [onDrop].
     */
    fun onHold(key: String): Boolean {
        val at = finger ?: return false
        val row = rowOf(key) ?: return false
        if (!isEnabled || heldKey != null || groupOf(key) == null) return false
        orderBefore = order
        liftedAt = at
        liftedFrom = row.offset.toOffset()
        gripAcross = ((at.x - inset - liftedFrom.x) / row.size.width).coerceIn(0f, 1f)
        settling?.cancel()
        heldKey = key
        raisedKey = key
        isMoving = false
        settling =
            scope.launch { if (motion.reducedMotion) height.snapTo(1f) else height.animateTo(1f, motion.quick()) }
        return true
    }

    fun onMove() {
        val at = finger ?: return
        if (heldKey == null) return
        if (!isMoving) {
            if ((at - liftedAt).getDistance() <= slop) return
            isMoving = true
            onDragStart()
        }
        takePlace()
    }

    fun onRelease() {
        val key = heldKey ?: return
        val moved = isMoving
        letGo()
        if (!moved) {
            onDrop()
            return
        }
        val keys = groupOf(key)?.keys
        if (keys == null || stored.any { it.keys == keys }) {
            order = null
        } else {
            haptics?.confirm()
            onReorder(keys)
        }
    }

    /** The drag ended without letting go: every row goes back to where it was. */
    fun onCancel() {
        if (heldKey == null) return
        val moved = isMoving
        letGo()
        order = orderBefore
        if (!moved) onDrop()
    }

    private fun letGo() {
        val row = heldKey?.let(::rowOf)
        if (row != null) releasedAt = heldAt(row)
        heldKey = null
        isMoving = false
        settling?.cancel()
        remaining = Animatable(if (row == null || motion.reducedMotion) 0f else 1f)
        val way = remaining
        settling =
            scope.launch {
                if (motion.reducedMotion) {
                    height.snapTo(0f)
                } else {
                    launch { height.animateTo(0f, motion.quick()) }
                    way.animateTo(0f, motion.pane())
                }
            }
        settling?.invokeOnCompletion { error -> if (error == null) raisedKey = null }
    }

    /** Moves the row [key] by [places] without a drag. False when there is nowhere to go. */
    fun moveBy(
        key: String,
        places: Int,
    ): Boolean {
        val group = groupOf(key) ?: return false
        val from = group.keys.indexOf(key)
        val to = from + places
        if (!isEnabled || heldKey != null || to !in group.keys.indices) return false
        val row = rowOf(key)
        rearrange(group, from, to)
        keepInSight(group.start + to, row, isLater = places > 0)
        groupOf(key)?.let { onReorder(it.keys) }
        return true
    }

    /** Scrolls for the [row] that goes to [index] with no finger to scroll for it, or its focus would go with it. */
    private fun keepInSight(
        index: Int,
        row: LazyGridItemInfo?,
        isLater: Boolean,
    ) {
        val place = placeAt(index)
        if (isLater) {
            // Out of sight it is on the next line, which is about as high.
            val end =
                place?.let { it.offset.y + it.size.height }
                    ?: row?.let { it.offset.y + 2 * it.size.height + grid.layoutInfo.mainAxisItemSpacing }
                    ?: return
            val hidden = (end - (listHeight - foot)).roundToInt()
            if (hidden <= 0) return
            grid.requestScrollToItem(grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset + hidden)
        } else if (place == null || place.offset.y < 0) {
            grid.requestScrollToItem(index)
        }
    }

    /** The order [written] is stored, or never will be. */
    fun onSettled(written: List<String>) {
        if (heldKey == null && order == written) order = null
    }

    fun isRaised(key: String): Boolean = raisedKey == key

    /** From flat, 0, to raised, 1. Read it while drawing. */
    fun heightOf(key: String): Float = if (raisedKey == key) height.value else 0f

    /** How far from its place in the list the row [key] is drawn. Read it while drawing. */
    fun shiftOf(key: String): Offset {
        if (raisedKey != key) return Offset.Zero
        val row = rowOf(key) ?: return Offset.Zero
        return if (heldKey == key) {
            heldAt(row) - row.offset.toOffset()
        } else {
            (releasedAt - row.offset.toOffset()) * remaining.value
        }
    }

    /** The held [row]'s corner in the list, whose ends it does not leave further than it was lifted from. */
    private fun heldAt(row: LazyGridItemInfo): Offset {
        val at = finger ?: liftedAt
        val lowest = (listHeight - foot - row.size.height).coerceAtLeast(0f)
        return Offset(
            x = at.x - inset - gripAcross * row.size.width,
            y = (liftedFrom.y + at.y - liftedAt.y).coerceIn(minOf(0f, liftedFrom.y), maxOf(lowest, liftedFrom.y)),
        )
    }

    /**
     * Gives the held row the place it is over. It goes on to a line once its edge is past the middle of that, whatever
     * the height of either: where the lines are after that, the same finger does not send it back.
     */
    fun takePlace() {
        val key = heldKey ?: return
        val finger = finger ?: return
        val group = groupOf(key) ?: return
        val row = rowOf(key) ?: return
        val top = heldAt(row).y
        val bottom = top + row.size.height
        val places = group.start until group.start + group.keys.size
        val lines =
            grid.layoutInfo.visibleItemsInfo
                .filter { it.index in places }
                .groupBy { it.row }

        fun middle(line: Int) =
            lines.getValue(line).let { items ->
                items[0].offset.y +
                    items.maxOf { it.size.height } / 2f
            }
        val line =
            lines.keys.filter { it > row.row && bottom > middle(it) }.maxOrNull()
                ?: lines.keys.filter { it < row.row && top < middle(it) }.minOrNull()
                ?: row.row
        // By the finger, which is in the same column whatever the order is.
        val across = finger.x - inset
        val place = lines.getValue(line).minBy { abs(it.offset.x + it.size.width / 2f - across) }
        // By its place, as the order may be ahead of the layout.
        val from = group.keys.indexOf(key)
        val to = place.index - group.start
        if (from == to) return
        rearrange(group, from, to)
        haptics?.itemMove()
    }

    private fun rearrange(
        group: RowGroup,
        from: Int,
        to: Int,
    ) {
        val keys = group.keys.toMutableList().apply { add(to, removeAt(from)) }
        shown = shown.map { if (it === group) it.copy(keys = keys) else it }
        order = keys
        // Or the list would follow its first row to wherever that goes.
        grid.requestScrollToItem(grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset)
    }
}

/**
 * A [RowDrag] for the rows of [grid], which are in the order [stored] and keep [foot] clear at the list's end and
 * [inset] beside them. While not [enabled], rows are only held.
 */
@Composable
internal fun rememberRowDrag(
    grid: LazyGridState,
    enabled: Boolean,
    foot: Dp,
    inset: Dp,
    onDragStart: () -> Unit,
    onDrop: () -> Unit,
): RowDrag {
    val scope = rememberCoroutineScope()
    val drag = remember(grid, scope) { RowDrag(grid, scope) }
    val motion = FetchTheme.motion
    val haptics = FetchTheme.haptics
    val slop = LocalViewConfiguration.current.touchSlop
    val density = LocalDensity.current
    SideEffect {
        drag.motion = motion
        drag.haptics = haptics
        drag.onDragStart = onDragStart
        drag.onDrop = onDrop
        drag.isEnabled = enabled
        drag.slop = slop
        with(density) {
            drag.scrollZone = SCROLL_ZONE.toPx()
            drag.foot = foot.toPx()
            drag.inset = inset.toPx()
        }
    }
    // Composed only while a row is held, so it comes before the sheet's own Back.
    if (drag.heldKey != null) BackHandler { drag.onCancel() }

    // Folded, rotated or resized: the finger is no longer where the row is.
    val window = LocalWindowInfo.current.containerSize
    LaunchedEffect(drag, window) { drag.onCancel() }

    // Which way, not only whether: it can turn about without a moment of neither.
    val pulls by remember(drag) { derivedStateOf { sign(drag.pull) } }
    LaunchedEffect(drag, pulls) {
        if (pulls == 0f) return@LaunchedEffect
        val speed = with(density) { SCROLL_SPEED.toPx() }
        var last = withFrameNanos { it }
        while (if (pulls > 0f) grid.canScrollForward else grid.canScrollBackward) {
            val now = withFrameNanos { it }
            grid.dispatchRawDelta(drag.pull * speed * (now - last) / NANOS_PER_SECOND)
            drag.takePlace()
            last = now
        }
    }
    return drag
}

/** Tells [drag] which groups the list shows, and how they are stored. Another order is shown until it is stored too. */
@Composable
internal fun RowDragOrder(
    drag: RowDrag,
    shown: List<RowGroup>,
    stored: List<RowGroup>,
    onReorder: (keys: List<String>) -> Unit,
) {
    SideEffect {
        drag.onReorder = onReorder
        drag.onShown(shown, stored)
    }
    val order = drag.order
    val isHeld = drag.heldKey != null
    LaunchedEffect(drag, order, isHeld, shown, stored) {
        if (order == null || isHeld) return@LaunchedEffect
        // If the write fails, it never is.
        if (shown != stored) delay(WRITE_WAIT_MS)
        drag.onSettled(order)
    }
}

/**
 * Follows the finger over the list, ahead of its rows and its scrolling. It takes the touch over only once a
 * row is held, so taps and scrolling stay as they are, and keeps it until every finger is up, so nothing else
 * answers the rest of a touch whose drag was called off.
 */
internal fun Modifier.dragsRows(drag: RowDrag): Modifier =
    pointerInput(drag) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            drag.onTouch(down.position)
            var taken = false
            try {
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id }
                    // One that is already consumed is Android taking the touch away.
                    val isUp = change?.changedToUp() == true
                    if (change != null) drag.onTouch(change.position)
                    if (drag.heldKey != null) {
                        taken = true
                        drag.onMove()
                        when {
                            isUp -> drag.onRelease()
                            change?.pressed != true || event.changes.count { it.pressed } > 1 -> drag.onCancel()
                        }
                    }
                    if (taken) event.changes.forEach { it.consume() }
                } while (event.changes.any { it.pressed })
            } finally {
                // Cancelled along with the list, too.
                drag.onCancel()
                drag.onTouch(null)
            }
        }
    }

/**
 * The row [key] where [drag] has it, raised while it is held. While [movable], assistive technology has the same moves as
 * actions, and is told that it is at [index] of [count].
 */
@Composable
internal fun Modifier.draggedRow(
    drag: RowDrag,
    key: String,
    index: Int,
    count: Int,
    movable: Boolean,
): Modifier {
    val isRaised = drag.isRaised(key)
    val shape = FetchTheme.shapes.card
    val shadow = FetchTheme.colors.glassShadow.copy(alpha = 1f)
    val drawn =
        if (isRaised) {
            zIndex(1f).graphicsLayer {
                val shift = drag.shiftOf(key)
                val height = drag.heightOf(key)
                translationX = shift.x
                translationY = shift.y
                scaleX = 1f + (LIFTED_SCALE - 1f) * height
                scaleY = scaleX
                shadowElevation = LIFTED_ELEVATION.toPx() * height
                this.shape = shape
                ambientShadowColor = shadow
                spotShadowColor = shadow
            }
        } else {
            this
        }
    if (!movable || count < 2) return drawn
    val earlier = stringResource(R.string.new_tab_shortcut_move_earlier)
    val later = stringResource(R.string.new_tab_shortcut_move_later)
    val position = stringResource(R.string.new_tab_shortcut_place, index + 1, count)
    return drawn.semantics {
        // Read out again once the row has moved.
        stateDescription = position
        customActions =
            listOfNotNull(
                CustomAccessibilityAction(earlier) { drag.moveBy(key, -1) }.takeIf { index > 0 },
                CustomAccessibilityAction(later) { drag.moveBy(key, 1) }.takeIf { index < count - 1 },
            )
    }
}

private const val LIFTED_SCALE = 1.02f
private val LIFTED_ELEVATION = 12.dp

/** How close to an end of the list a dragged row's finger scrolls it, and how fast at the very end. */
private val SCROLL_ZONE = 72.dp
private val SCROLL_SPEED = 720.dp
private const val NANOS_PER_SECOND = 1_000_000_000f

/** How long an order let go waits to be stored. */
private const val WRITE_WAIT_MS = 2_000L
