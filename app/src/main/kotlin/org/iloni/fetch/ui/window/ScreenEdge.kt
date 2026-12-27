package org.iloni.fetch.ui.window

import androidx.compose.ui.geometry.Offset
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.tier.LayoutTier
import org.iloni.fetch.tier.LayoutTierPolicy
import org.iloni.fetch.tier.WindowGeometry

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

/**
 * Whether windows stand at the top of this one, a phone's, rather than at a side: where the page is taller than it is
 * wide. At the top of a phone on its side they would leave too little of either.
 */
internal val WindowGeometry.isUpright: Boolean
    get() = LayoutTierPolicy.tier(this) != LayoutTier.Expanded && !(widthDp > heightDp && widthDp >= SIDE_FROM_WIDTH)

/** From here on a window lying on its side has them at the side, as the menu there has the room to lie flat. */
private const val SIDE_FROM_WIDTH = 560f

internal val UrlPillSide.edge: ScreenEdge
    get() = if (this == UrlPillSide.Left) ScreenEdge.Left else ScreenEdge.Right

/** Which way is out over this side: 1 to the right, -1 to the left. */
internal val UrlPillSide.outward: Float get() = edge.outward
