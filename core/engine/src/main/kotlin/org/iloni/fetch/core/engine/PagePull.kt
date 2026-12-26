package org.iloni.fetch.core.engine

/**
 * A finger pulling a page down while the page cannot scroll up any further, in pixels. The pull starts
 * where the finger has gone far enough to be one, at [grabX] and [grabY] in the page's surface, and
 * the finger is now [down] below that and [across] to the right of it. It never is above it: a pull
 * taken back up rests at 0.
 *
 * Where pulls up are asked for ([EngineSurface]) a page at its end can be pulled up as well. All of such a
 * pull is above where it started, so [down] is negative, or 0.
 */
data class PagePull(
    val down: Float,
    val across: Float = 0f,
    val grabX: Float = 0f,
    val grabY: Float = 0f,
    /** When the finger was there, on the clock of `SystemClock.uptimeMillis`. The last says when it lifted. */
    val timeMillis: Long = 0L,
    /**
     * When it went down, which tells one gesture from the next: the page may only be known to be pulled a
     * good part of a quick swipe later.
     */
    val downMillis: Long = 0L,
)
