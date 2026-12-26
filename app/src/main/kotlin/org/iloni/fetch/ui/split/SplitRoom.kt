package org.iloni.fetch.ui.split

import androidx.compose.runtime.Immutable
import org.iloni.fetch.tier.LayoutTier

/** Which way the two panes of the split view follow each other. */
enum class SplitAxis {
    /** Side by side. */
    Across,

    /** One above the other. */
    Down,
}

/** The page area in dp, and what is taken of it: by the system's bars, and at the [foot] by the bar at rest too. */
@Immutable
internal data class SplitWindow(
    val width: Float,
    val height: Float,
    val insetLeft: Float = 0f,
    val insetTop: Float = 0f,
    val insetRight: Float = 0f,
    /** From the window's foot to above the bar at its full size. The page runs on under it. */
    val foot: Float = 0f,
)

/**
 * What a window gives the split view (spec: Split view): the way its panes lie, how small one may
 * be and whether there is room for both. Sizes are in dp, shares of what the panes divide between them.
 */
@Immutable
internal data class SplitRoom(
    val axis: SplitAxis = SplitAxis.Across,
    /** The least share of either pane. */
    val leastShare: Float = MAX_LEAST_SHARE,
    val margin: Float = WIDE_MARGIN,
    val gap: Float = WIDE_GAP,
    /** What the bar covers of the lower pane, which counts for nothing in how two panes [Down][SplitAxis.Down] share. */
    val foot: Float = 0f,
    /** Without it only the focused pane shows, and the pair waits. */
    val fits: Boolean = true,
) {
    /** [ratio] as this window shows it: what the tabs have stays as it is, for the window they go back to. */
    fun clamp(ratio: Float): Float = if (fits) ratio.coerceIn(leastShare, 1f - leastShare) else ratio

    companion object {
        /**
         * Side by side in the Expanded tier and on a phone on its side, one above the other on one held
         * upright. Two panes always fit the Expanded tier; its narrowest windows make them a little smaller.
         */
        fun of(
            tier: LayoutTier,
            window: SplitWindow,
        ): SplitRoom {
            if (tier == LayoutTier.Expanded) {
                val least = if (window.width > 0f) LEAST_WIDTH / window.width else MAX_LEAST_SHARE
                return SplitRoom(leastShare = least.coerceAtMost(MAX_LEAST_SHARE))
            }
            if (window.width > window.height && window.width >= SIDEWAYS_WIDTH) {
                val inner = window.width - window.insetLeft - window.insetRight
                return SplitRoom().sharing(inner, LEAST_WIDTH_SIDEWAYS + WIDE_MARGIN + WIDE_GAP / 2)
            }
            val inner = window.height - maxOf(window.insetTop, NARROW_MARGIN) - window.foot
            return SplitRoom(axis = SplitAxis.Down, margin = NARROW_MARGIN, gap = NARROW_GAP, foot = window.foot)
                .sharing(inner, LEAST_HEIGHT + NARROW_GAP / 2)
        }

        private fun SplitRoom.sharing(
            inner: Float,
            least: Float,
        ): SplitRoom {
            val fits = inner >= least * 2
            return copy(leastShare = if (fits) least / inner else EVEN_SHARE, fits = fits)
        }
    }
}

private const val WIDE_MARGIN = 8f
private const val WIDE_GAP = 16f
private const val NARROW_MARGIN = 4f
private const val NARROW_GAP = 12f

/** A page narrower than this no longer reads as one; on a phone on its side, a little less has to do. */
private const val LEAST_WIDTH = 280f
private const val LEAST_WIDTH_SIDEWAYS = 240f

/** How much of either page is in sight one above the other. */
private const val LEAST_HEIGHT = 180f

/** A window wider than tall and at least this wide is a phone on its side, not a low window on one held upright. */
private const val SIDEWAYS_WIDTH = 560f
private const val MAX_LEAST_SHARE = 0.4f
private const val EVEN_SHARE = 0.5f
