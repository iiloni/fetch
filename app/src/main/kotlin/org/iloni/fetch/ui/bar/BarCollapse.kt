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

    /** The same for a bar that scrolling up always brings back, whatever the user chose for theirs. */
    private var recalled = machine

    var collapsed: Boolean by mutableStateOf(false)
        private set

    /**
     * Whether the page was scrolled back up as far as brings a bar back, even if this one only comes back by a tap: for what else
     * comes with it. Always so while the bar is not [collapsed].
     */
    val isScrolledBack: Boolean get() = !collapsed || isRecalled
    private var isRecalled by mutableStateOf(false)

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
        apply { it.collapsedByHand() }
        kept++
    }

    /** The page that the bar was [kept] for is there. */
    fun settled() {
        kept = 0
    }

    /** A new page or tab: shown, counting from [scrollY]. */
    fun reset(scrollY: Int) = apply { if (kept > 0) it.keptAt(scrollY) else ScrollCollapse(scrollY = scrollY) }

    fun scrolledTo(
        scrollY: Int,
        policy: ScrollCollapsePolicy,
    ) = apply(
        machine.scrolledTo(scrollY, policy),
        recalled.scrolledTo(scrollY, if (policy.expandOnScrollUp) policy else policy.copy(expandOnScrollUp = true)),
    )

    /** The focus moved to another page on screen, in split view: see [ScrollCollapse.movedTo]. */
    fun movedTo(
        scrollY: Int,
        policy: ScrollCollapsePolicy,
    ) = apply { if (kept > 0) it.keptAt(scrollY) else it.movedTo(scrollY, policy) }

    /** The page was put at [scrollY], a new one or not: see [ScrollCollapse.placedAt]. */
    fun placedAt(scrollY: Int) = apply { if (kept > 0) it.keptAt(scrollY) else it.placedAt(scrollY) }

    /** The user put the bar away, without scrolling. */
    fun collapse() = apply { it.collapsedByHand() }

    /** Shown again by a tap or a new page; the scroll position is kept. */
    fun expand() = apply { it.expanded() }

    /** The page asks for the bar, which one only just coming in does not get. */
    fun requested() {
        if (kept == 0) expand()
    }

    private inline fun apply(change: (ScrollCollapse) -> ScrollCollapse) = apply(change(machine), change(recalled))

    private fun apply(
        next: ScrollCollapse,
        nextRecalled: ScrollCollapse,
    ) {
        machine = next
        recalled = nextRecalled
        // Structural equality: an unchanged value invalidates nothing.
        collapsed = next.collapsed
        isRecalled = next.collapsed && !nextRecalled.collapsed
        if (!collapsed) kept = 0
    }
}
