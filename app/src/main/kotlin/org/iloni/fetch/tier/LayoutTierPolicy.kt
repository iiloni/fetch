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

    /**
     * A window whose short side is at least this (Android's `sw600dp`) is never a phone, so
     * it is not held to the aspect ratio: a 16:9 desktop or freeform window stays Expanded.
     */
    const val MIN_TABLET_SHORT_SIDE_DP = 600f

    /**
     * A vertical fold expands a window narrower than [MIN_EXPANDED_WIDTH_DP] (the inner
     * screen at a large display size), but not one this narrow: the larger side of an uneven
     * split-screen, which the fold also crosses, is a phone-sized column.
     */
    const val MIN_FOLD_EXPANDED_WIDTH_DP = 520f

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
     * Expanded when the window is wide and tall enough and either not elongated (so a
     * landscape phone stays Compact) or tablet-sized on its short side; or when a vertical
     * fold says an unfolded foldable is open flat or like a book, in a window tall enough and
     * not a split-screen column. A short window is always Compact.
     */
    private fun auto(window: WindowGeometry): LayoutTier {
        val tallEnough = window.heightDp >= MIN_EXPANDED_HEIGHT_DP
        val shortSide = min(window.widthDp, window.heightDp)
        val roomy =
            window.widthDp >= MIN_EXPANDED_WIDTH_DP &&
                tallEnough &&
                (window.aspectRatio <= MAX_EXPANDED_ASPECT_RATIO || shortSide >= MIN_TABLET_SHORT_SIDE_DP)
        val bookPosture =
            tallEnough &&
                window.widthDp >= MIN_FOLD_EXPANDED_WIDTH_DP &&
                window.folds.any { it.orientation == FoldOrientation.Vertical }
        return expandedIf(roomy || bookPosture)
    }

    private fun expandedIf(expanded: Boolean) = if (expanded) LayoutTier.Expanded else LayoutTier.Compact
}
