package org.iloni.fetch.ui.window

import androidx.compose.ui.geometry.Offset
import org.iloni.fetch.core.data.settings.UrlPillSide

/** An edge of the screen a window stands at and is parked over. The sides are the screen's own, never mirrored. */
internal enum class ScreenEdge {
    Top,
    Left,
    Right,
    ;

    /** Whether the way out over it is a sideways one. */
    val isSide: Boolean get() = this != Top

    /** Which way is out over it, along its axis: 1 to the right, -1 to the left and up. */
    val outward: Float get() = if (this == Right) 1f else -1f

    /** The way of [distance] along its axis. */
    fun toward(distance: Float): Offset = if (isSide) Offset(distance, 0f) else Offset(0f, distance)
}

internal val UrlPillSide.edge: ScreenEdge
    get() = if (this == UrlPillSide.Left) ScreenEdge.Left else ScreenEdge.Right

/** Which way is out over this side: 1 to the right, -1 to the left. */
internal val UrlPillSide.outward: Float get() = edge.outward
