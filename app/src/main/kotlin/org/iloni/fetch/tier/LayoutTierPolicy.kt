package org.iloni.fetch.tier

import kotlin.math.max
import kotlin.math.min

/** Fetch's two layouts (ADR 0003). */
enum class LayoutTier {
    /** The floating bottom pill: phones, the Fold 7's cover screen, short or narrow windows. */
    Compact,

    /** One bottom row with a detached URL pill and a tab strip: unfolded foldables, tablets. */
    Expanded,
}

/** Which way a fold runs across the window, as Jetpack WindowManager's `FoldingFeature` reports it. */
enum class FoldOrientation { Vertical, Horizontal }

/** How far the device is open at the fold. */
enum class FoldState {
    /** Fully open: the screen is one flat surface. */
    Flat,

    /** Partly open, like a book (vertical fold) or a laptop on a table (horizontal fold). */
    HalfOpened,
}

data class Fold(
    val orientation: FoldOrientation,
    val state: FoldState,
    /** Whether the fold splits the window into two areas (a hinge, or a half-opened screen). */
    val isSeparating: Boolean = false,
)

/** The window the app is drawn in, in dp, and any folds crossing it. */
data class WindowGeometry(
    val widthDp: Float,
    val heightDp: Float,
    val folds: List<Fold> = emptyList(),
) {
    /** Long side over short side, at least 1. */
    val aspectRatio: Float
        get() {
            val short = min(widthDp, heightDp)
            return if (short <= 0f) Float.POSITIVE_INFINITY else max(widthDp, heightDp) / short
        }

    val isLandscape: Boolean get() = widthDp > heightDp
}

/** A debug override of the tier rule, to compare layouts live on a device. */
enum class TierOverride {
    /** The rule in ADR 0003. */
    Auto,

    /** Expanded from 700 dp wide, or in any landscape window: the rule ADR 0003 decided against. */
    WideOrLandscape,
    ForceCompact,
    ForceExpanded,
}

/**
 * Picks the tier for a window (ADR 0003). Pure, with the thresholds as constants, so a new
 * device is a test and maybe a constant change.
 */
object LayoutTierPolicy {
    const val MIN_EXPANDED_WIDTH_DP = 600f
    const val MIN_EXPANDED_HEIGHT_DP = 480f
    const val MAX_EXPANDED_ASPECT_RATIO = 1.7f

    /** The width at which [TierOverride.WideOrLandscape] expands a portrait window. */
    const val WIDE_WIDTH_DP = 700f

    fun tier(
        window: WindowGeometry,
        override: TierOverride = TierOverride.Auto,
    ): LayoutTier =
        when (override) {
            TierOverride.Auto -> auto(window)
            TierOverride.WideOrLandscape -> expandedIf(window.widthDp >= WIDE_WIDTH_DP || window.isLandscape)
            TierOverride.ForceCompact -> LayoutTier.Compact
            TierOverride.ForceExpanded -> LayoutTier.Expanded
        }

    /**
     * Expanded when the window is wide, tall enough and not elongated, so a landscape phone
     * stays Compact; or when a vertical fold says an unfolded foldable is open flat or like a book.
     */
    private fun auto(window: WindowGeometry): LayoutTier {
        val roomy =
            window.widthDp >= MIN_EXPANDED_WIDTH_DP &&
                window.heightDp >= MIN_EXPANDED_HEIGHT_DP &&
                window.aspectRatio <= MAX_EXPANDED_ASPECT_RATIO
        val bookPosture = window.folds.any { it.orientation == FoldOrientation.Vertical }
        return expandedIf(roomy || bookPosture)
    }

    private fun expandedIf(expanded: Boolean) = if (expanded) LayoutTier.Expanded else LayoutTier.Compact
}
