package org.iloni.fetch.ui.split

import androidx.compose.animation.core.AnimationVector3D
import androidx.compose.animation.core.TwoWayConverter
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import org.iloni.fetch.browser.ScreenSide
import org.iloni.fetch.browser.SplitPair
import org.iloni.fetch.browser.SplitSlot
import kotlin.math.abs

/** A place of its own in the page area, in pixels, with corners of its own: that of a window, and no pane's. */
@Immutable
internal data class PageStand(
    val bounds: Rect,
    val corner: Float,
)

/**
 * Where a page stands along the page area's axis: between [start] and [end], as shares of its width or
 * height, and how much of a [card] it is, from 0 for a page that fills the screen to 1 for a pane. One on its way to be
 * a window has a [stand] instead.
 */
@Immutable
internal data class PanePose(
    val start: Float,
    val end: Float,
    val card: Float,
    val stand: PageStand? = null,
) {
    companion object {
        val Full = PanePose(0f, 1f, 0f)

        /** The pane in [slot], where the first one has [ratio] of the area. */
        fun pane(
            slot: SplitSlot,
            ratio: Float,
        ): PanePose = if (slot == SplitSlot.First) PanePose(0f, ratio, 1f) else PanePose(ratio, 1f, 1f)

        /** A pane that has not come in from its edge of the screen yet, or has gone back to it. */
        fun closed(slot: SplitSlot): PanePose = pane(slot, if (slot == SplitSlot.First) 0f else 1f)

        val Converter =
            TwoWayConverter<PanePose, AnimationVector3D>(
                convertToVector = { AnimationVector3D(it.start, it.end, it.card) },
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
        start = mix(from.start, to.start, fraction),
        end = mix(from.end, to.end, fraction),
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
    val axis: SplitAxis = SplitAxis.Across,
    /**
     * What the bar covers at the foot of panes one above the other. A share counts what is in sight, so even
     * is even in sight; the foot comes on top of the last of them, for the lower pane to end where the area does.
     */
    val foot: Float = 0f,
) {
    /** Where panes begin: the status bar is margin enough, and without one there is the margin. */
    private val paneTop get() = maxOf(insetTop, margin)
    private val origin get() = if (axis == SplitAxis.Across) insetLeft else paneTop
    private val inner: Float
        get() {
            val space = if (axis == SplitAxis.Across) width - insetLeft - insetRight else height - paneTop - foot
            return space.coerceAtLeast(0f)
        }
    private val beyond get() = if (axis == SplitAxis.Across) 0f else foot

    /** Where a page in [pose] is. In [PanePose.Full], all of the area clear of the system's bars. */
    fun bounds(pose: PanePose): Rect {
        if (pose.stand != null) return pose.stand.bounds
        val card = pose.card
        val top = mix(insetTop, paneTop, card)
        val bottom = height - margin * card
        if (axis == SplitAxis.Across) {
            val left = along(pose.start) + edge(pose.start, margin) * card
            val right = along(pose.end) - edge(1f - pose.end, margin) * card
            // Narrower than the space around it, a pane is a line in the middle of that space.
            if (right <= left) return Rect((left + right) / 2, top, (left + right) / 2, bottom)
            return Rect(left, top, right, bottom)
        }
        val left = insetLeft + margin * card
        val right = (width - insetRight - margin * card).coerceAtLeast(left)
        // A page that is no card yet begins right below the status bar, or at the edge of the screen.
        val upper = along(pose.start) + edge(pose.start, 0f) * card - (paneTop - insetTop) * (1f - card)
        val lower = along(pose.end) - edge(1f - pose.end, margin) * card
        if (lower <= upper) return Rect(left, (upper + lower) / 2, right, (upper + lower) / 2)
        return Rect(left, upper, right, lower)
    }

    /** Where [share] of the area ends, in pixels along its axis. */
    fun along(share: Float): Float =
        origin + inner * share + beyond * ((share - FOOT_FROM) / (1f - FOOT_FROM)).coerceAtLeast(0f)

    /** The share that ends at [position], in pixels along the axis: [along] the other way around. */
    fun shareOf(position: Float): Float {
        if (inner <= 0f) return 0f
        val at = position - origin
        val straight = inner * FOOT_FROM
        val past = (at - straight) / (inner + beyond / (1f - FOOT_FROM))
        val share = if (at <= straight) at / inner else FOOT_FROM + past
        return share.coerceIn(0f, 1f)
    }

    /** The space at an edge [share] of the area from the screen's: [atScreen] there, then half the gap. */
    private fun edge(
        share: Float,
        atScreen: Float,
    ): Float = mix(atScreen, gap / 2, (share / EDGE_SHARE).coerceIn(0f, 1f))

    private companion object {
        const val EDGE_SHARE = 0.1f

        /** From here on a share takes in the foot, past where a divider rests ([SplitRoom.leastShare]). */
        const val FOOT_FROM = 0.85f
    }
}

/**
 * How a page laid out in one place is drawn in another: scaled as a whole to cover it, never
 * stretched, moved there and cut to its round corners. Panes one above the other are as wide as each
 * other and are not scaled to a new height: there the page hangs from its top, and is cut off, or ends
 * before its pane does.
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
    val hangs = axis == SplitAxis.Down
    val wider = if (from.width > 0f) to.width / from.width else 1f
    val taller = if (from.height > 0f) to.height / from.height else 1f
    val scale = (if (hangs) wider else maxOf(wider, taller)).coerceAtLeast(MIN_SCALE)
    val pivot = (if (hangs) from.topCenter else from.center) - origin
    val top = if (hangs) pivot.y else pivot.y - to.height / 2 / scale
    val cut =
        Rect(
            left = pivot.x - to.width / 2 / scale,
            top = top,
            right = pivot.x + to.width / 2 / scale,
            bottom = top + to.height / scale,
        )
    val whole = if (rest == null) Rect(0f, 0f, width, height) else Rect(Offset.Zero, from.size)
    // A page that fills the screen also reaches under the system's bars, until it is a card.
    val shown = if (rest == null) lerp(whole, cut, pose.card.coerceIn(0f, 1f)) else cut
    return PaneFrame(
        scale = scale,
        pivot = pivot,
        shift = if (hangs) to.topCenter - from.topCenter else to.center - from.center,
        clip = RoundRect(shown, CornerRadius(cornerOf(pose) / scale)),
        strain = if (hangs) 0f else (abs(wider - 1f) / FULL_STRAIN).coerceIn(0f, 1f),
    )
}

/** The corners of a page in [pose], on the screen. */
internal fun PaneArea.cornerOf(pose: PanePose): Float = (pose.stand?.corner ?: corner) * pose.card.coerceIn(0f, 1f)

private const val MIN_SCALE = 0.05f

/** A page this share wider or narrower than its layout is as strained as it gets. */
private const val FULL_STRAIN = 0.4f

/** What a drag of the divider comes to when it is let go. */
internal sealed interface DividerEnd {
    data class Keep(
        val ratio: Float,
    ) : DividerEnd

    /** The pane in [slot] was pushed out over its edge. */
    data class Dismiss(
        val slot: SplitSlot,
    ) : DividerEnd
}

/**
 * Where a divider let go with [ratio] of the area before it goes. Neither pane stays smaller
 * than [minShare]; one dragged to less than half of that closes; and near the middle, it is the middle.
 */
internal fun settleDivider(
    ratio: Float,
    minShare: Float,
): DividerEnd =
    when {
        ratio < minShare * DISMISS_SHARE -> DividerEnd.Dismiss(SplitSlot.First)
        1f - ratio < minShare * DISMISS_SHARE -> DividerEnd.Dismiss(SplitSlot.Second)
        abs(ratio - SplitPair.EVEN) < EVEN_REACH -> DividerEnd.Keep(SplitPair.EVEN)
        else -> DividerEnd.Keep(ratio.coerceIn(minShare, 1f - minShare))
    }

private const val DISMISS_SHARE = 0.5f
private const val EVEN_REACH = 0.03f

/** A tab dragged toward a side of the screen: 0 in the middle, 1 well inside the side's zone. */
@Immutable
internal data class SplitApproach(
    val side: SplitSlot,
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
    return SplitApproach(if (fromMiddle < 0f) SplitSlot.First else SplitSlot.Second, amount)
}

/** Whether letting go at [amount] opens the split; [armed] already, it takes a little more to undo. */
internal fun splitArms(
    amount: Float,
    armed: Boolean,
): Boolean = amount >= if (armed) DISARM_AT else ARM_AT

/**
 * The side of the page [area] whose middle a tab held at [finger] is over, for it to float there rather than to go into
 * split view: within [depth] pixels of the edge, or of what the system has of it. The one that has it already, [armed],
 * lets go [slack] pixels further out.
 */
internal fun floatApproach(
    finger: Offset,
    area: PaneArea,
    armed: ScreenSide?,
    depth: Float,
    slack: Float,
): ScreenSide? {
    val fromMiddle = abs(finger.y - area.height / 2)
    return ScreenSide.entries.firstOrNull { side ->
        val more = if (side == armed) slack else 0f
        val fromEdge =
            if (side == ScreenSide.Left) finger.x - area.insetLeft else area.width - area.insetRight - finger.x
        fromEdge <= depth + more && fromMiddle <= area.height * FLOAT_BAND / 2 + more
    }
}

/** How much of the height, about the middle, is for a tab to float at the edge there. */
private const val FLOAT_BAND = 0.44f

/** How far from the middle a side's zone begins, and where it is reached in full. */
private const val ZONE_FROM = 0.06f
private const val ZONE_TO = 0.3f
private const val ARM_AT = 0.6f
private const val DISARM_AT = 0.45f
