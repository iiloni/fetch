package org.iloni.fetch.ui.bar

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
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

    /** A new page or tab: shown, counting from [scrollY]. */
    fun reset(scrollY: Int) = apply(ScrollCollapse(scrollY = scrollY))

    fun scrolledTo(
        scrollY: Int,
        policy: ScrollCollapsePolicy,
    ) = apply(machine.scrolledTo(scrollY, policy))

    /** The focus moved to another page on screen, in split view: see [ScrollCollapse.movedTo]. */
    fun movedTo(
        scrollY: Int,
        policy: ScrollCollapsePolicy,
    ) = apply(machine.movedTo(scrollY, policy))

    /** The page was put at [scrollY], a new one or not: see [ScrollCollapse.placedAt]. */
    fun placedAt(scrollY: Int) = apply(machine.placedAt(scrollY))

    /** The user put the bar away, without scrolling. */
    fun collapse() = apply(machine.collapsedByHand())

    /** Shown again by a tap, a new page or the page's request; the scroll position is kept. */
    fun expand() = apply(machine.expanded())

    private fun apply(next: ScrollCollapse) {
        machine = next
        // Structural equality: an unchanged value invalidates nothing.
        collapsed = next.collapsed
    }
}
