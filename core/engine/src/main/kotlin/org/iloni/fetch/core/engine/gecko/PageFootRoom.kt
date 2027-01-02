package org.iloni.fetch.core.engine.gecko

/**
 * What covers the foot of a page, in pixels, and what the engine is told of it ([told]).
 *
 * Fetch's bar is the engine's dynamic toolbar. So is a keyboard over a page that fits the screen, with the view as tall as without it: a new
 * height of the view would get to the page later than the rest, which would be too tall or too short in between (ADR 0001).
 */
internal class PageFootRoom(
    toolbarMost: Int,
) {
    /** The most that the toolbar can take, which the page is laid out for. */
    var toolbarMost = toolbarMost
        set(value) {
            field = value.coerceAtLeast(0)
            toolbar = toolbar
            behindKeyboard = behindKeyboard.coerceAtMost(field)
        }

    /** What the toolbar takes now. */
    var toolbar = toolbarMost
        set(value) {
            field = value.coerceIn(0, toolbarMost)
        }

    /** What the keyboard takes of the view, with the toolbar on it or behind it. */
    var keyboard = 0

    /** The view ends above the keyboard instead. */
    var endsAboveKeyboard = false

    /** Whether the toolbar is behind the keyboard, if there is one. */
    var isToolbarBehind = false
        set(value) {
            if (field != value) behindKeyboard = if (value) toolbar else 0
            field = value
        }

    /** What the toolbar took as the keyboard came over it. That is no news to the page, which keeps its height. */
    private var behindKeyboard = 0

    fun told(): Told {
        if (endsAboveKeyboard && isToolbarBehind) return Told(keyboard = 0, toolbarMost = toolbarMost, toolbar = 0)
        // Only as much as the keyboard adds to the toolbar.
        val taller = (keyboard - behindKeyboard).coerceAtLeast(0)
        val covered = if (isToolbarBehind) maxOf(keyboard, toolbar) else keyboard + toolbar
        return Told(keyboard = taller, toolbarMost = toolbarMost + taller, toolbar = covered)
    }

    data class Told(
        /** What the engine adds to the page's height again, unless the page asks to be resized (`interactive-widget`). */
        val keyboard: Int,
        val toolbarMost: Int,
        val toolbar: Int,
    )
}
