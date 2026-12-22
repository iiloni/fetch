package org.iloni.fetch.ui.split

import androidx.compose.animation.core.AnimationVector3D
import androidx.compose.animation.core.TwoWayConverter
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import org.iloni.fetch.browser.SplitPair
import org.iloni.fetch.browser.SplitSide
import kotlin.math.abs

/**
 * Where a page stands across the page area: between [left] and [right], as shares of its width, and
 * how much of a [card] it is, from 0 for a page that fills the screen to 1 for a pane.
 */
@Immutable
internal data class PanePose(
    val left: Float,
    val right: Float,
    val card: Float,
) {
    companion object {
        val Full = PanePose(0f, 1f, 0f)

        /** The pane on [side], where the left one has [ratio] of the width. */
        fun pane(
            side: SplitSide,
            ratio: Float,
        ): PanePose = if (side == SplitSide.Left) PanePose(0f, ratio, 1f) else PanePose(ratio, 1f, 1f)

        /** A pane that has not come in from its edge of the screen yet, or has gone back to it. */
        fun closed(side: SplitSide): PanePose = pane(side, if (side == SplitSide.Left) 0f else 1f)

        val Converter =
            TwoWayConverter<PanePose, AnimationVector3D>(
                convertToVector = { AnimationVector3D(it.left, it.right, it.card) },
                convertFromVector = { PanePose(it.v1, it.v2, it.v3) },
            )
    }
}

internal fun lerp(
    from: PanePose,
    to: PanePose,
    fraction: Float,
): PanePose =
    PanePose(
        left = mix(from.left, to.left, fraction),
        right = mix(from.right, to.right, fraction),
        card = mix(from.card, to.card, fraction),
    )

internal fun lerp(
    from: Rect,
    to: Rect,
    fraction: Float,
): Rect =
    Rect(
        left = mix(from.left, to.left, fraction),
        top = mix(from.top, to.top, fraction),
        right = mix(from.right, to.right, fraction),
        bottom = mix(from.bottom, to.bottom, fraction),
    )

private fun mix(
    from: Float,
    to: Float,
    fraction: Float,
): Float = from + (to - from) * fraction

/** The page area in pixels: its size, what the system's bars take of it, and the space around panes. */
@Immutable
internal data class PaneArea(
    val width: Float,
    val height: Float,
    val insetLeft: Float = 0f,
    val insetTop: Float = 0f,
    val insetRight: Float = 0f,
    /** Between a pane and the edge of the screen. */
    val margin: Float = 0f,
    /** Between the two panes. */
    val gap: Float = 0f,
    val corner: Float = 0f,
) {
    private val inner get() = (width - insetLeft - insetRight).coerceAtLeast(0f)

    /** Where a page in [pose] is. In [PanePose.Full], all of the area clear of the system's bars. */
    fun bounds(pose: PanePose): Rect {
        val left = xOf(pose.left) + edge(pose.left) * pose.card
        val right = xOf(pose.right) - edge(1f - pose.right) * pose.card
        val top = insetTop + (margin - insetTop).coerceAtLeast(0f) * pose.card
        val bottom = height - margin * pose.card
        // Narrower than the space around it, a pane is a line in the middle of that space.
        if (right <= left) return Rect((left + right) / 2, top, (left + right) / 2, bottom)
        return Rect(left, top, right, bottom)
    }

    fun xOf(share: Float): Float = insetLeft + inner * share

    fun shareOf(x: Float): Float = if (inner > 0f) ((x - insetLeft) / inner).coerceIn(0f, 1f) else 0f

    /** The space at an edge [share] of the width from the screen's: its margin, then half the gap. */
    private fun edge(share: Float): Float = mix(margin, gap / 2, (share / EDGE_SHARE).coerceIn(0f, 1f))

    private companion object {
        const val EDGE_SHARE = 0.1f
    }
}

/**
 * How a page laid out in one place is drawn in another: scaled as a whole to cover it, never
 * stretched, moved there and cut to its round corners.
 */
@Immutable
internal data class PaneFrame(
    val scale: Float,
    /** The point it scales about, in the page's own pixels. */
    val pivot: Offset,
    val shift: Offset,
    /** What shows of the page, in its own pixels. */
    val clip: RoundRect,
    /** How far its width is from the one it was laid out for, from 0, as it is, to 1. */
    val strain: Float,
)

/** The frame of a page laid out for [rest] (null: the whole area) and drawn in [pose]. */
internal fun PaneArea.frame(
    rest: PanePose?,
    pose: PanePose,
): PaneFrame {
    val from = bounds(rest ?: PanePose.Full)
    val to = bounds(pose)
    val origin = if (rest == null) Offset.Zero else from.topLeft
    val scale =
        maxOf(
            if (from.width > 0f) to.width / from.width else 1f,
            if (from.height > 0f) to.height / from.height else 1f,
        ).coerceAtLeast(MIN_SCALE)
    val pivot = from.center - origin
    val cut =
        Rect(
            left = pivot.x - to.width / 2 / scale,
            top = pivot.y - to.height / 2 / scale,
            right = pivot.x + to.width / 2 / scale,
            bottom = pivot.y + to.height / 2 / scale,
        )
    val whole = if (rest == null) Rect(0f, 0f, width, height) else Rect(Offset.Zero, from.size)
    // A page that fills the screen also reaches under the system's bars, until it is a card.
    val shown = if (rest == null) lerp(whole, cut, pose.card.coerceIn(0f, 1f)) else cut
    return PaneFrame(
        scale = scale,
        pivot = pivot,
        shift = to.center - from.center,
        clip = RoundRect(shown, CornerRadius(corner * pose.card.coerceIn(0f, 1f) / scale)),
        strain = if (from.width > 0f) (abs(to.width - from.width) / from.width / FULL_STRAIN).coerceIn(0f, 1f) else 0f,
    )
}

private const val MIN_SCALE = 0.05f

/** A page this share wider or narrower than its layout is as strained as it gets. */
private const val FULL_STRAIN = 0.4f

/** What a drag of the divider comes to when it is let go. */
internal sealed interface DividerEnd {
    data class Keep(
        val ratio: Float,
    ) : DividerEnd

    /** The pane on [side] was pushed out over its edge. */
    data class Dismiss(
        val side: SplitSide,
    ) : DividerEnd
}

/** The least share of the width a pane may have: [minPane] pixels, but never more than two fit. */
internal fun minPaneShare(
    width: Float,
    minPane: Float,
): Float = if (width > 0f) (minPane / width).coerceAtMost(MAX_MIN_SHARE) else MAX_MIN_SHARE

/**
 * Where a divider let go with [ratio] of the width on its left goes. Neither pane stays narrower
 * than [minShare]; one dragged to less than half of that closes; and near the middle, it is the middle.
 */
internal fun settleDivider(
    ratio: Float,
    minShare: Float,
): DividerEnd =
    when {
        ratio < minShare * DISMISS_SHARE -> DividerEnd.Dismiss(SplitSide.Left)
        1f - ratio < minShare * DISMISS_SHARE -> DividerEnd.Dismiss(SplitSide.Right)
        abs(ratio - SplitPair.EVEN) < EVEN_REACH -> DividerEnd.Keep(SplitPair.EVEN)
        else -> DividerEnd.Keep(ratio.coerceIn(minShare, 1f - minShare))
    }

private const val MAX_MIN_SHARE = 0.4f
private const val DISMISS_SHARE = 0.5f
private const val EVEN_REACH = 0.03f

/** A tab dragged toward a side of the screen: 0 in the middle, 1 well inside the side's zone. */
@Immutable
internal data class SplitApproach(
    val side: SplitSide,
    val amount: Float,
)

/**
 * What a tab held at [finger], in the page [area], is coming to. The strip runs along the bottom, so
 * a chip may start out under either side's zone: only once it is lifted [reach] pixels above
 * [liftedFrom], where it was picked up, does the side count in full.
 */
internal fun splitApproach(
    finger: Offset,
    area: PaneArea,
    liftedFrom: Float,
    reach: Float,
): SplitApproach? {
    if (area.width <= 0f) return null
    val fromMiddle = area.shareOf(finger.x) - 0.5f
    val sideways = ((abs(fromMiddle) - ZONE_FROM) / (ZONE_TO - ZONE_FROM)).coerceIn(0f, 1f)
    val raised = if (reach > 0f) ((liftedFrom - finger.y) / reach).coerceIn(0f, 1f) else 1f
    val amount = sideways * raised
    if (amount <= 0f) return null
    return SplitApproach(if (fromMiddle < 0f) SplitSide.Left else SplitSide.Right, amount)
}

/** Whether letting go at [amount] opens the split; [armed] already, it takes a little more to undo. */
internal fun splitArms(
    amount: Float,
    armed: Boolean,
): Boolean = amount >= if (armed) DISARM_AT else ARM_AT

/** How far from the middle a side's zone begins, and where it is reached in full. */
private const val ZONE_FROM = 0.06f
private const val ZONE_TO = 0.3f
private const val ARM_AT = 0.6f
private const val DISARM_AT = 0.45f
