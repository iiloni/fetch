package org.iloni.fetch.ui.bar

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * [ScrollCollapse] for a screen: the machine follows every scroll report, but only whether the
 * bar is [collapsed] is snapshot state. The page reports a new position every frame of a
 * scroll (120 a second on a 120 Hz screen); keeping those out of snapshot state means the
 * screen recomposes when the bar flips, not on each of them.
 */
@Stable
class BarCollapse(
    scrollY: Int = 0,
) {
    private var machine = ScrollCollapse(scrollY = scrollY)

    var collapsed: Boolean by mutableStateOf(false)
        private set

    /**
     * Counts the times the collapsed bar was told to stay ([keep]); 0 while it is not staying for a page on its
     * way. Whoever brings the page ends that with [settled].
     */
    var kept: Int by mutableIntStateOf(0)
        private set

    /**
     * A swipe on the collapsed bar is about to bring another page: the bar stays as it is until that is
     * [settled], though new pages and what they ask for otherwise bring it back. Scrolling and taps still do.
     */
    fun keep() {
        if (!collapsed) return
        // From then on it is one the user put away: the page may still be put where it was left.
        apply(machine.collapsedByHand())
        kept++
    }

    /** The page that the bar was [kept] for is there. */
    fun settled() {
        kept = 0
    }

    /** A new page or tab: shown, counting from [scrollY]. */
    fun reset(scrollY: Int) = apply(if (kept > 0) machine.keptAt(scrollY) else ScrollCollapse(scrollY = scrollY))

    fun scrolledTo(
        scrollY: Int,
        policy: ScrollCollapsePolicy,
    ) = apply(machine.scrolledTo(scrollY, policy))

    /** The focus moved to another page on screen, in split view: see [ScrollCollapse.movedTo]. */
    fun movedTo(
        scrollY: Int,
        policy: ScrollCollapsePolicy,
    ) = apply(if (kept > 0) machine.keptAt(scrollY) else machine.movedTo(scrollY, policy))

    /** The page was put at [scrollY], a new one or not: see [ScrollCollapse.placedAt]. */
    fun placedAt(scrollY: Int) = apply(if (kept > 0) machine.keptAt(scrollY) else machine.placedAt(scrollY))

    /** The user put the bar away, without scrolling. */
    fun collapse() = apply(machine.collapsedByHand())

    /** Shown again by a tap or a new page; the scroll position is kept. */
    fun expand() = apply(machine.expanded())

    /** The page asks for the bar, which one only just coming in does not get. */
    fun requested() {
        if (kept == 0) expand()
    }

    private fun apply(next: ScrollCollapse) {
        machine = next
        // Structural equality: an unchanged value invalidates nothing.
        collapsed = next.collapsed
        if (!collapsed) kept = 0
    }
}
