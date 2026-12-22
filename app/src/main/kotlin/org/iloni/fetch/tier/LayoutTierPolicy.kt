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

    /**
     * Expanded when the window is wide and tall enough and either not elongated (so a
     * landscape phone stays Compact) or tablet-sized on its short side; or when a vertical
     * fold says an unfolded foldable is open flat or like a book, in a window tall enough and
     * not a split-screen column. A short window is always Compact.
     */
    fun tier(window: WindowGeometry): LayoutTier {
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
        return if (roomy || bookPosture) LayoutTier.Expanded else LayoutTier.Compact
    }

    /**
     * Whether the device has both tiers by folding, as a book-style foldable does. Open, its fold and the
     * size of its whole [screen] tell it from a flip phone, which only unfolds into a phone. Closed, neither
     * is known, and a hinge ([hasHinge]) has to do.
     */
    fun foldsBetweenTiers(
        screen: WindowGeometry,
        hasHinge: Boolean,
    ): Boolean = if (screen.folds.isEmpty()) hasHinge else tier(screen) == LayoutTier.Expanded
}
