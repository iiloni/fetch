package org.iloni.fetch.ui.settings

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.unit.LayoutDirection
import org.iloni.fetch.core.data.settings.BarAction
import org.iloni.fetch.core.data.settings.BarButtons
import org.iloni.fetch.core.data.settings.BarForm
import org.iloni.fetch.core.design.FetchHaptics

/** Why something asked of the bar in the editor was not done. */
internal enum class BarNotice {
    /** It has no room for another button. */
    Full,

    /** The row the button is held over has none, though the other may. */
    RowFull,

    /** The menu is the one button it cannot do without. */
    MenuStays,

    /** The row under the address is not left empty. */
    RowStays,
}

/**
 * Arranging one bar form's buttons by hand (spec: Buttons on the bar). Holding an action lifts it, on
 * the bar or in the tray, and it goes with the finger while the others make room. The new bar is written
 * once, as it is let go. A drag that ends any other way (Back, a second finger, a fold) changes nothing.
 *
 * The finger is kept in the root's coordinates, as the page scrolls under it.
 */
@Stable
internal class BarEditorState(
    val form: BarForm,
) {
    private var laidOut by mutableStateOf<BarEditorSizes?>(null)
    var sizes: BarEditorSizes?
        get() = laidOut
        set(value) {
            // Where the tiles were means nothing on a board of another size.
            if (value != laidOut) tiles.clear()
            laidOut = value
        }
    var direction = LayoutDirection.Ltr
    var haptics: FetchHaptics? = null
    var onChange: (BarButtons) -> Unit = {}

    /** What is stored. */
    var stored by mutableStateOf(BarButtons())

    /** The bar in place of the stored one: the drag's, and then the one being written. */
    private var arranged by mutableStateOf<BarButtons?>(null)
    private var before: BarButtons? = null

    val buttons: BarButtons get() = arranged ?: stored

    /** The most buttons there is room for. */
    var capacity by mutableStateOf(BarCapacity(form.capacity, form.lowerCapacity))
    val isFull: Boolean get() =
        with(buttons) {
            besideAddress >= capacity.beside &&
                below.orEmpty().size >= capacity.below
        }

    /** Whether [buttons] waits for the repository to have it. */
    val isWriting: Boolean get() = arranged != null && held == null

    /** The action under the finger. */
    var held by mutableStateOf<BarAction?>(null)
        private set

    /** Why the action held now, or tapped last, is not where it was meant to go. */
    var notice by mutableStateOf<BarNotice?>(null)
        private set

    /** The button on the bar whose controls are showing. */
    var selected by mutableStateOf<BarAction?>(null)
        private set

    /** How tall the card with what holding a button does is, once laid out. */
    var cardHeight by mutableFloatStateOf(0f)

    /** Whether there is room for that card. It stays under a finger that lifts a button, so the tray does not move. */
    private var hasCard by mutableStateOf(false)
    val cardRoom: Float get() = if (hasCard) cardHeight else 0f

    /** The finger, in the root's coordinates. */
    var finger by mutableStateOf<Offset?>(null)
        private set
    private var grip = Offset.Zero
    private var liftedY = 0f

    /** How far the finger has gone down the screen since it lifted the action, up being negative. */
    val drift: Float get() = finger?.let { it.y - liftedY } ?: 0f
    private var place by mutableStateOf<LayoutCoordinates?>(null)
    private val tiles = HashMap<BarAction, BarTileMotion>()

    /** Where the held icon's center is, counted from the reading start. */
    val heldAt: Offset? get() = finger?.let { local(it) }?.minus(grip)

    /** Where [action]'s tile is on its way to its place; the first time, at [slot]. */
    fun tile(
        action: BarAction,
        slot: Offset,
    ): BarTileMotion = tiles.getOrPut(action) { BarTileMotion(slot) }

    fun onPlaced(coordinates: LayoutCoordinates) {
        place = coordinates
        if (held != null) follow()
    }

    private fun local(root: Offset): Offset? =
        place?.takeIf { it.isAttached }?.let { toStart(it.localPositionOf(it.findRootCoordinates(), root)) }

    /** [at] counted from the reading start, or back: it is the same either way. */
    private fun toStart(at: Offset): Offset =
        if (direction == LayoutDirection.Rtl) at.copy(x = (sizes?.width ?: 0f) - at.x) else at

    /** The action whose tile is at [at], in the editor. */
    fun actionAt(at: Offset): BarAction? {
        val sizes = sizes ?: return null
        val plan = barEditorPlan(buttons, sizes, cardRoom)
        val point = toStart(at)
        val half = sizes.button / 2
        return BarAction.entries.firstOrNull { action ->
            val center = plan.centerOf(action) ?: return@firstOrNull false
            val inTray = action in plan.inTray
            val halfWidth = if (inTray) plan.trayCellWidth / 2 else half
            val bottom = if (inTray) sizes.trayCellHeight - half else half
            point.x in center.x - halfWidth..center.x + halfWidth && point.y in center.y - half..center.y + bottom
        }
    }

    fun lift(
        action: BarAction,
        at: Offset,
    ) {
        val sizes = sizes ?: return
        val center = barEditorPlan(buttons, sizes, cardRoom).centerOf(action) ?: return
        val root = place?.takeIf { it.isAttached }?.localToRoot(at) ?: return
        before = arranged
        selected = null
        grip = toStart(at) - center
        finger = root
        liftedY = root.y
        notice = null
        held = action
        haptics?.holdArm()
    }

    fun moveTo(at: Offset) {
        finger = place?.takeIf { it.isAttached }?.localToRoot(at) ?: return
        follow()
    }

    private fun follow() {
        val action = held ?: return
        val sizes = sizes ?: return
        val center = heldAt ?: return
        val current = buttons
        val drop =
            dropAt(
                action,
                center,
                current,
                lifted = before ?: stored,
                capacity,
                sizes,
                reach = sizes.button / 2,
                reluctance = sizes.button / 4,
            )
        val refused =
            when (drop) {
                is BarDrop.Placed -> null
                is BarDrop.Full -> if (form.lowerCapacity > 0) BarNotice.RowFull else BarNotice.Full
                is BarDrop.Stays -> if (drop.isLastOfItsRow) BarNotice.RowStays else BarNotice.MenuStays
            }
        if (refused != null && refused != notice) haptics?.reject()
        notice = refused
        if (drop.buttons != current) {
            arranged = drop.buttons
            haptics?.itemMove()
        }
    }

    fun release() {
        val action = held ?: return
        letGo(action)
        // As it was when lifted, which may be a bar still being written rather than the stored one.
        if (buttons == (before ?: stored)) {
            arranged = before
        } else {
            haptics?.confirm()
            onChange(buttons)
        }
    }

    /** The drag ended without letting go: every button goes back to where it was. */
    fun cancel() {
        val action = held ?: return
        letGo(action)
        arranged = before
    }

    private fun letGo(action: BarAction) {
        // From where the finger left it, in the same frame.
        heldAt?.let { tiles[action]?.startFrom(it) }
        held = null
        hasCard = false
        notice = null
        finger = null
    }

    /** Puts [action] on the bar without a drag. False if the bar has no room. */
    fun add(action: BarAction): Boolean {
        if (held != null || action in buttons) return true
        if (isFull) {
            // Its controls would stand where the notice goes.
            select(null)
            notice = BarNotice.Full
            haptics?.reject()
            return false
        }
        // Under the address if the bar has a row there with room, or else beside it.
        change(buttons.adding(action).takeIf { it in capacity } ?: buttons.addingBeside(action))
        return true
    }

    /** Whether [action] can be taken off the bar. */
    fun canRemove(action: BarAction): Boolean = action.isRemovable && buttons.canLeaveRow(action)

    fun remove(action: BarAction) {
        if (held == null && action in buttons && canRemove(action)) change(buttons.without(action))
    }

    /** The bar with [action] one place along it, or null at its end. */
    fun moved(
        action: BarAction,
        step: Int,
    ): BarButtons? = buttons.moved(action, step, capacity)

    /** Moves [action] one place along the bar. False at its end. */
    fun move(
        action: BarAction,
        step: Int,
    ): Boolean {
        val next = moved(action, step)?.takeIf { held == null } ?: return false
        change(next)
        return true
    }

    fun reset() {
        if (held == null) change(form.defaultButtons)
    }

    fun select(action: BarAction?) {
        notice = null
        selected = action?.takeIf { it != selected }
        hasCard = selected != null
    }

    private fun change(to: BarButtons) {
        arranged = to
        if (selected?.let { it !in to } == true) select(null)
        notice = null
        haptics?.itemMove()
        onChange(to)
    }

    /** The repository has [written], or never took it. */
    fun settled(written: BarButtons) {
        if (held == null && arranged == written) arranged = null
    }
}

/** Where an action's tile is on its way to its place. */
@Stable
internal class BarTileMotion(
    at: Offset,
) {
    /** A new one for each time it is let go, so that it starts from there in the same frame. */
    var position by mutableStateOf(Animatable(at, Offset.VectorConverter))
        private set

    fun startFrom(at: Offset) {
        position = Animatable(at, Offset.VectorConverter)
    }
}

/**
 * Lifts the action under a finger that holds still, ahead of the tiles and the page's scroll, and
 * follows it. Until then the touch is not taken, so taps and scrolling stay as they are, and
 * from then on nothing else sees it, not even what is left of it after a drag was called off.
 */
internal fun Modifier.barEditorDrag(state: BarEditorState): Modifier =
    pointerInput(state) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val action = state.actionAt(down.position) ?: return@awaitEachGesture
            var last = down.position
            val gaveUp =
                withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.singleOrNull()?.takeIf { it.id == down.id }
                        if (change == null || change.isConsumed || change.changedToUp()) break
                        if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) break
                        last = change.position
                    }
                    true
                }
            if (gaveUp != null) return@awaitEachGesture
            state.lift(action, last)
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id }
                    // Asked first: a touch that was taken away comes consumed, and is not one let go.
                    val isLetGo = change?.changedToUp() == true
                    event.changes.forEach { it.consume() }
                    when {
                        isLetGo -> {
                            state.release()
                        }

                        change?.pressed != true || event.changes.count { it.pressed } > 1 -> {
                            state.cancel()
                        }

                        else -> {
                            state.moveTo(change.position)
                        }
                    }
                    if (event.changes.none { it.pressed }) break
                }
            } finally {
                // Only if the touch was taken away: let go, there is nothing held any more.
                state.cancel()
            }
        }
    }
