package org.iloni.fetch.ui.bar

import androidx.compose.runtime.Immutable
import androidx.compose.ui.layout.LayoutCoordinates
import org.iloni.fetch.core.data.settings.BarAction

/**
 * What a gesture on the bar does now. Assistive technology offers the same by its [label], so the two
 * cannot drift apart; null where it has it in another way already.
 */
@Immutable
class GestureAction(
    val label: String?,
    /** What to say once it is done, for one that nothing on the screen shows. */
    val done: String?,
    /** Follows the button on the bar that has this, for what opens over that. */
    val onPlace: ((LayoutCoordinates) -> Unit)?,
    val onPerform: () -> Unit,
) {
    constructor(label: String?, done: String?, onPerform: () -> Unit) : this(label, done, onPlace = null, onPerform)

    constructor(label: String?, onPerform: () -> Unit) : this(label, done = null, onPerform)
}

/**
 * Where a sideways swipe on the pill leads. Toward a side without an action there is nowhere to go, and
 * the drag only stretches. [follower] moves with the finger meanwhile.
 */
@Immutable
class SideSwipes(
    val previous: GestureAction?,
    val next: GestureAction?,
    val follower: PillSwipeFollower? = null,
)

/**
 * What the user's gestures on the bar do (spec: Gestures), as the screen has them for the tab showing.
 * Null, a gesture is off or has nothing to act on, and the bar is as it would be without it.
 */
@Immutable
class BarGestureActions(
    /** Sideways on the Compact pill, collapsed or not, or on the Expanded tier's collapsed one. */
    val side: SideSwipes? = null,
    /** Up on the pill, collapsed or not, or on the Expanded tier's tab strip. */
    val up: GestureAction? = null,
    /** Goes with that swipe instead, whenever it can. */
    val upFollower: SwipeUpFollower? = null,
    /** The same swipe with the finger kept there. */
    val upHold: GestureAction? = null,
    /** Down on the pill or the tab strip; null as well once the bar is collapsed. */
    val down: GestureAction? = null,
    val holdTabCount: GestureAction? = null,
    /** Holding the address on the full bar. */
    val holdAddress: GestureAction? = null,
    /** Tapping it twice. While there is one, a single tap waits to see whether another follows. */
    val doubleTapAddress: GestureAction? = null,
    /** Holding the menu button. */
    val holdMenu: GestureAction? = null,
    /** Holding the mini-pill, which stays one unless this edits the address. */
    val holdMiniPill: GestureAction? = null,
    /**
     * Holding one of the user's own buttons, on any form of the bar. One that is not among them says its
     * name when held, and one without an action, having nothing to act on, is left to its tap.
     */
    val holdButtons: Map<BarAction, GestureAction?> = emptyMap(),
)
