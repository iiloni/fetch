package org.iloni.fetch.ui.bar

import androidx.compose.runtime.Immutable

/**
 * What a gesture on the bar does now. Assistive technology offers the same by its [label], so the two
 * cannot drift apart; null where it has it in another way already.
 */
@Immutable
class GestureAction(
    val label: String?,
    val onPerform: () -> Unit,
)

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
    /** Sideways on the Compact pill, collapsed or not. */
    val side: SideSwipes? = null,
    /** Up on the pill, collapsed or not, or on the Expanded tier's tab strip. */
    val up: GestureAction? = null,
    /** The same swipe with the finger kept there. */
    val upHold: GestureAction? = null,
    val holdTabCount: GestureAction? = null,
    /** Holding the address on the full bar. */
    val holdAddress: GestureAction? = null,
    /** Tapping it twice. While there is one, a single tap waits to see whether another follows. */
    val doubleTapAddress: GestureAction? = null,
    /** Holding the menu button. */
    val holdMenu: GestureAction? = null,
    /** Holding the mini-pill, which stays one unless this edits the address. */
    val holdMiniPill: GestureAction? = null,
)
