package org.iloni.fetch.ui.browser

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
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
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.iloni.fetch.R
import org.iloni.fetch.core.data.shortcuts.PinnedShortcut
import org.iloni.fetch.core.data.shortcuts.inOrder
import org.iloni.fetch.core.design.FetchHaptics
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchTheme
import kotlin.math.sign

/** Where a shortcut is among the [count] shown. */
internal data class ShortcutPlace(
    val id: Long,
    val index: Int,
    val count: Int,
)

/**
 * Reordering the new tab page's shortcuts by hand (spec: New tab page). Holding one lifts it. Let go
 * where it is, its editor opens; moved, it goes with the finger, and the others make room for it as
 * it passes them. The new order is written once, as it is let go. Until then nothing but this page
 * knows of it, so a drag that ends any other way (Back, a fold, a second finger, the page going away)
 * leaves every shortcut where it was.
 *
 * The finger is followed in the page's visible area rather than in the grid, which scrolls and
 * moves with the keyboard while the finger stays.
 */
@Stable
internal class ShortcutDrag(
    private val scope: CoroutineScope,
) {
    var motion = FetchMotion()
    var haptics: FetchHaptics? = null
    var onEdit: (id: Long) -> Unit = {}
    var onReorder: (ids: List<Long>) -> Unit = {}

    /** How far a held shortcut moves before it is being dragged, and how close to an end the page scrolls. */
    var slop = 0f
    var scrollZone = 0f

    /** The shortcut under the finger. */
    var heldId by mutableStateOf<Long?>(null)
        private set
    private var held: ShortcutLift? = null
    private var isMoving by mutableStateOf(false)

    /** The order shown in place of the repository's: the drag's, and then the one being written. */
    var order by mutableStateOf<List<Long>?>(null)
        private set
    private var orderBefore: List<Long>? = null

    /** What the page shows and what the repository has. */
    private var shown = emptyList<Long>()
    private var pinned = emptyList<Long>()

    /** The finger in the visible area, while there is one on the grid. */
    private var finger by mutableStateOf<Offset?>(null)
    private var liftedAt = Offset.Zero
    private var grip = Offset.Zero

    private var area: LayoutCoordinates? = null
    private var areaSize by mutableStateOf(Size.Zero)
    private var grid by mutableStateOf(Offset.Zero)
    private var tile by mutableStateOf(Size.Zero)

    /** Where each place is in the grid. Every tile has the same size, so an order never changes them. */
    private val slots = mutableListOf<Offset>()

    /** How hard the finger pulls at an end of the page, from -1 at its top to 1 at its bottom. */
    val pull: Float
        get() {
            val at = finger
            if (at == null || !isMoving || scrollZone <= 0f) return 0f
            val up = ((scrollZone - at.y) / scrollZone).coerceIn(0f, 1f)
            val down = ((at.y - (areaSize.height - scrollZone)) / scrollZone).coerceIn(0f, 1f)
            return down - up
        }

    /** [shortcuts] as the page shows them. */
    fun arrange(shortcuts: List<PinnedShortcut>): List<PinnedShortcut> = order?.let(shortcuts::inOrder) ?: shortcuts

    /** The page shows [shown] of the [pinned] shortcuts. */
    fun onShown(
        shown: List<Long>,
        pinned: List<Long>,
    ) {
        this.shown = shown
        this.pinned = pinned
        // Unpinned elsewhere while it was held: there is nothing left to move.
        if (heldId != null && heldId !in shown) onCancel()
    }

    fun onAreaPlaced(coordinates: LayoutCoordinates) {
        area = coordinates
        areaSize = coordinates.size.toSize()
    }

    fun onGridPlaced(coordinates: LayoutCoordinates) {
        val area = area?.takeIf { it.isAttached } ?: return
        val at = area.localPositionOf(coordinates, Offset.Zero)
        if (at == grid) return
        grid = at
        if (isMoving) takePlace()
    }

    fun onTilePlaced(
        lift: ShortcutLift,
        place: ShortcutPlace,
        coordinates: LayoutCoordinates,
    ) {
        val at = coordinates.positionInParent()
        tile = coordinates.size.toSize()
        while (slots.size <= place.index) slots += at
        slots[place.index] = at
        lift.moveTo(at, place, motion, isHeld = heldId == place.id)
    }

    /** A finger is on the grid at [at], or no longer. */
    fun onTouch(at: Offset?) {
        finger = at?.plus(grid)
    }

    /** A shortcut was held: by a finger, which may go on to drag it, or by a key or assistive technology. */
    fun onHold(
        id: Long,
        lift: ShortcutLift,
    ) {
        val at = finger
        if (at == null) {
            onEdit(id)
            return
        }
        if (heldId != null || id !in shown) return
        orderBefore = order
        liftedAt = at
        grip = at - (grid + lift.position)
        held = lift
        heldId = id
        isMoving = false
        haptics?.holdArm()
        lift.raise(motion)
    }

    fun onMove() {
        val at = finger ?: return
        if (heldId == null) return
        if (!isMoving && (at - liftedAt).getDistance() <= slop) return
        isMoving = true
        takePlace()
    }

    fun onRelease() {
        val id = heldId ?: return
        val moved = isMoving
        letGo()
        if (!moved) {
            onEdit(id)
        } else if (shown == pinned) {
            order = null
        } else {
            haptics?.confirm()
            onReorder(shown)
        }
    }

    /** The drag ended without letting go: every shortcut goes back to where it was. */
    fun onCancel() {
        if (heldId == null) return
        letGo()
        order = orderBefore
    }

    /** Moves the shortcut [id] by [places] without a drag. False when there is nowhere to go. */
    fun moveBy(
        id: Long,
        places: Int,
    ): Boolean {
        val from = shown.indexOf(id)
        if (heldId != null || from < 0 || from + places !in shown.indices) return false
        rearrange(from, from + places)
        onReorder(shown)
        return true
    }

    /** The repository has the order [written], or never took it. */
    fun onSettled(written: List<Long>) {
        if (heldId == null && order == written) order = null
    }

    /** How far the shortcut under the finger is from the place [lift] has in the grid. */
    fun shiftOf(lift: ShortcutLift): Offset = heldAt() - grid - lift.slot

    /** The held shortcut's top left corner in the visible area, which it does not leave upward or downward. */
    private fun heldAt(): Offset {
        val at = (finger ?: liftedAt) - grip
        return at.copy(y = at.y.coerceIn(0f, (areaSize.height - tile.height).coerceAtLeast(0f)))
    }

    /** Gives the held shortcut the place it is over, once it is clearly nearer to that than to its own. */
    private fun takePlace() {
        val from = shown.indexOf(heldId)
        if (from < 0) return
        val at = heldAt() - grid

        fun distanceTo(index: Int) = (slots[index] - at).getDistance()
        val places = shown.indices.filter { it < slots.size }
        val to = places.minByOrNull(::distanceTo) ?: return
        if (from !in places || to == from || distanceTo(to) + slop > distanceTo(from)) return
        rearrange(from, to)
    }

    private fun rearrange(
        from: Int,
        to: Int,
    ) {
        shown = shown.toMutableList().apply { add(to, removeAt(from)) }
        order = shown
        haptics?.itemMove()
    }

    private fun letGo() {
        val lift = held
        lift?.settle(shiftOf(lift), motion)
        held = null
        heldId = null
        isMoving = false
    }

    fun newLift() = ShortcutLift(scope)
}

/** One shortcut's tile on its way: raised under the finger, and gliding to its place in the grid. */
@Stable
internal class ShortcutLift(
    private val scope: CoroutineScope,
) {
    /** Its place in the grid, from the last layout. */
    var slot by mutableStateOf(Offset.Zero)
        private set
    private var place: ShortcutPlace? = null

    /** How far from its place it is drawn. A new one for each glide, so that it starts in the same frame. */
    private var glide by mutableStateOf(Animatable(Offset.Zero, Offset.VectorConverter))
    private var gliding: Job? = null

    /** From flat, 0, to raised, 1. */
    val height = Animatable(0f)
    private var raising: Job? = null

    /** Whether it is above the others: held, or still on its way down. */
    var isRaised by mutableStateOf(false)
        private set

    val shift: Offset get() = glide.value
    val position: Offset get() = slot + shift

    /** The grid was laid out with this tile at [at]. Only a new order makes it glide there. */
    fun moveTo(
        at: Offset,
        place: ShortcutPlace,
        motion: FetchMotion,
        isHeld: Boolean,
    ) {
        val from = position
        val before = this.place
        this.place = place
        if (at == slot && before != null) return
        slot = at
        val isReordered = before != null && before.index != place.index && before.count == place.count
        if (isReordered && !isHeld) glideFrom(from - at, motion)
    }

    fun raise(motion: FetchMotion) {
        gliding?.cancel()
        glide = Animatable(Offset.Zero, Offset.VectorConverter)
        isRaised = true
        raising?.cancel()
        raising = scope.launch { if (motion.reducedMotion) height.snapTo(1f) else height.animateTo(1f, motion.quick()) }
    }

    /** Let go [shift] away from its place. */
    fun settle(
        shift: Offset,
        motion: FetchMotion,
    ) {
        glideFrom(shift, motion)
        raising?.cancel()
        raising =
            scope.launch {
                if (motion.reducedMotion) height.snapTo(0f) else height.animateTo(0f, motion.quick())
                gliding?.join()
                isRaised = false
            }
    }

    private fun glideFrom(
        shift: Offset,
        motion: FetchMotion,
    ) {
        val velocity = glide.velocity
        gliding?.cancel()
        glide = Animatable(if (motion.reducedMotion) Offset.Zero else shift, Offset.VectorConverter)
        if (motion.reducedMotion || shift == Offset.Zero) return
        val started = glide
        gliding = scope.launch { started.animateTo(Offset.Zero, motion.bar(), initialVelocity = velocity) }
    }
}

/** The page's [ShortcutDrag] over the repository's [shortcuts], scrolling the page by [scroll]. */
@Composable
internal fun rememberShortcutDrag(
    shortcuts: List<PinnedShortcut>,
    scroll: ScrollState,
    onEdit: (id: Long) -> Unit,
    onReorder: (ids: List<Long>) -> Unit,
): ShortcutDrag {
    val scope = rememberCoroutineScope()
    val drag = remember(scope) { ShortcutDrag(scope) }
    val motion = FetchTheme.motion
    val haptics = FetchTheme.haptics
    val slop = LocalViewConfiguration.current.touchSlop
    val density = LocalDensity.current
    val shown = drag.arrange(shortcuts)
    SideEffect {
        drag.motion = motion
        drag.haptics = haptics
        drag.onEdit = onEdit
        drag.onReorder = onReorder
        drag.slop = slop
        drag.scrollZone = with(density) { SCROLL_ZONE.toPx() }
        drag.onShown(shown.map { it.id }, shortcuts.map { it.id })
    }

    val isHeld = drag.heldId != null
    // Composed only while a shortcut is held, so it comes before the browser's own Back.
    if (isHeld) BackHandler { drag.onCancel() }

    // Folded, rotated or resized: the finger is no longer where the shortcut is.
    val window = LocalWindowInfo.current.containerSize
    LaunchedEffect(drag, window) { drag.onCancel() }

    // The order let go stays until the repository has it too. If the write fails, it never does.
    val order = drag.order
    LaunchedEffect(drag, order, isHeld, shortcuts) {
        if (order == null || isHeld) return@LaunchedEffect
        if (shortcuts.inOrder(order) != shortcuts) delay(WRITE_WAIT_MS)
        drag.onSettled(order)
    }

    // Which way, not only whether: it can turn about without a moment of neither.
    val pulls by remember(drag) { derivedStateOf { sign(drag.pull) } }
    LaunchedEffect(drag, scroll, pulls) {
        if (pulls == 0f) return@LaunchedEffect
        val speed = with(density) { SCROLL_SPEED.toPx() }
        var last = withFrameNanos { it }
        while (if (pulls > 0f) scroll.canScrollForward else scroll.canScrollBackward) {
            val now = withFrameNanos { it }
            scroll.scrollBy(drag.pull * speed * (now - last) / NANOS_PER_SECOND)
            last = now
        }
    }
    return drag
}

@Composable
internal fun rememberShortcutLift(drag: ShortcutDrag): ShortcutLift = remember(drag) { drag.newLift() }

/** The part of the page in sight, which a dragged shortcut stays in and scrolls at its ends. */
internal fun Modifier.shortcutDragArea(drag: ShortcutDrag): Modifier = onPlaced(drag::onAreaPlaced)

/**
 * Follows the finger over the shortcuts' grid, ahead of the tiles and the page's scroll. It takes the
 * touch over only once a shortcut is held, so taps and scrolling stay as they are, and keeps it until
 * every finger is up, so nothing else answers the rest of a touch whose drag was called off.
 */
internal fun Modifier.shortcutDragGrid(drag: ShortcutDrag): Modifier =
    onGloballyPositioned(drag::onGridPlaced)
        .pointerInput(drag) {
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
                        if (drag.heldId != null) {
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
                    // Cancelled along with the page, too.
                    drag.onCancel()
                    drag.onTouch(null)
                }
            }
        }

/** A shortcut's tile where the drag has it, with the same moves as actions for assistive technology. */
@Composable
internal fun Modifier.draggedShortcut(
    drag: ShortcutDrag,
    lift: ShortcutLift,
    place: ShortcutPlace,
): Modifier {
    val earlier = stringResource(R.string.new_tab_shortcut_move_earlier)
    val later = stringResource(R.string.new_tab_shortcut_move_later)
    val position = stringResource(R.string.new_tab_shortcut_place, place.index + 1, place.count)
    return zIndex(if (lift.isRaised) 1f else 0f)
        .onPlaced { coordinates ->
            // The layout must not follow the glide it starts.
            Snapshot.withoutReadObservation { drag.onTilePlaced(lift, place, coordinates) }
        }.graphicsLayer {
            val shift = if (drag.heldId == place.id) drag.shiftOf(lift) else lift.shift
            translationX = shift.x
            translationY = shift.y
        }.semantics {
            if (place.count > 1) {
                // Read out again once the shortcut has moved.
                stateDescription = position
                customActions =
                    listOfNotNull(
                        CustomAccessibilityAction(earlier) { drag.moveBy(place.id, -1) }.takeIf { place.index > 0 },
                        CustomAccessibilityAction(later) { drag.moveBy(place.id, 1) }
                            .takeIf { place.index < place.count - 1 },
                    )
            }
        }
}

/** A shortcut's square, larger and with a shadow under it while it is raised. */
@Composable
internal fun Modifier.liftedShortcut(lift: ShortcutLift): Modifier {
    val card = FetchTheme.shapes.card
    val shadow = FetchTheme.colors.glassShadow.copy(alpha = 1f)
    return graphicsLayer {
        val height = lift.height.value
        scaleX = 1f + (LIFTED_SCALE - 1f) * height
        scaleY = scaleX
        shadowElevation = LIFTED_ELEVATION.toPx() * height
        shape = card
        ambientShadowColor = shadow
        spotShadowColor = shadow
    }
}

private const val LIFTED_SCALE = 1.12f
private val LIFTED_ELEVATION = 12.dp

/** How close to an end of the page a dragged shortcut's finger scrolls it, and how fast at the very end. */
private val SCROLL_ZONE = 72.dp
private val SCROLL_SPEED = 720.dp
private const val NANOS_PER_SECOND = 1_000_000_000f

/** How long an order let go waits for the repository to have it. */
private const val WRITE_WAIT_MS = 2_000L
