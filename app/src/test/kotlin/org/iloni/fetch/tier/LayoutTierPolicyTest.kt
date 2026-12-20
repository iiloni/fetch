package org.iloni.fetch.tier

import org.iloni.fetch.tier.LayoutTier.Compact
import org.iloni.fetch.tier.LayoutTier.Expanded
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The tier for each target device's windows (ADR 0003). Sizes are the windows Android
 * reports at the default display size: Galaxy Z Fold 7 cover 1080 × 2520 px and inner
 * 1968 × 2184 px at 2.625×, Galaxy Tab S8+ 2800 × 1752 px at 2.1875×.
 */
class LayoutTierPolicyTest {
    private fun tier(
        window: WindowGeometry,
        override: TierOverride = TierOverride.Auto,
    ) = LayoutTierPolicy.tier(window, override)

    @Test
    fun theFoldCoverScreenIsCompactInBothOrientations() {
        assertEquals(Compact, tier(FOLD7_COVER))
        assertEquals(Compact, tier(FOLD7_COVER.rotated()))
    }

    @Test
    fun theFoldUnfoldedIsExpandedInEveryPosture() {
        assertEquals(Expanded, tier(FOLD7_INNER))
        assertEquals(Expanded, tier(FOLD7_INNER.rotated()))
        assertEquals(Expanded, tier(FOLD7_INNER.copy(folds = listOf(BOOK))))
        // Rotated half-open, the fold runs horizontally: a laptop on a table.
        assertEquals(Expanded, tier(FOLD7_INNER.rotated().copy(folds = listOf(TABLETOP))))
    }

    @Test
    fun aVerticalFoldExpandsEvenAWindowTheSizeRuleWouldNot() {
        // A narrower inner screen held like a book, e.g. at a larger display size.
        val narrowBook = WindowGeometry(widthDp = 560f, heightDp = 640f, folds = listOf(BOOK))
        assertEquals(Compact, tier(narrowBook.copy(folds = emptyList())))
        assertEquals(Expanded, tier(narrowBook.copy(widthDp = LayoutTierPolicy.MIN_FOLD_EXPANDED_WIDTH_DP)))
        assertEquals(Compact, tier(narrowBook.copy(widthDp = LayoutTierPolicy.MIN_FOLD_EXPANDED_WIDTH_DP - 1f)))
        assertEquals(Expanded, tier(narrowBook))
        assertEquals(Expanded, tier(narrowBook.copy(folds = listOf(BOOK.copy(state = FoldState.Flat)))))
        assertEquals(Compact, tier(narrowBook.copy(folds = listOf(TABLETOP))))
    }

    @Test
    fun theTabletIsExpandedInBothOrientations() {
        assertEquals(Expanded, tier(TAB_S8_PLUS_LANDSCAPE))
        assertEquals(Expanded, tier(TAB_S8_PLUS_LANDSCAPE.rotated()))
    }

    @Test
    fun landscapePhonesStayOnThePill() {
        assertEquals(Compact, tier(PHONE_PORTRAIT))
        assertEquals(Compact, tier(PHONE_PORTRAIT.rotated()))
    }

    @Test
    fun splitScreenFollowsTheWindowNotTheDevice() {
        assertEquals(Expanded, tier(WindowGeometry(widthDp = 640f, heightDp = 800f)))
        assertEquals(Compact, tier(WindowGeometry(widthDp = 420f, heightDp = 800f)))
        assertEquals(Compact, tier(WindowGeometry(widthDp = 1280f, heightDp = 400f)))
    }

    @Test
    fun theThresholdsAreInclusive() {
        assertEquals(Expanded, tier(WindowGeometry(widthDp = 600f, heightDp = 480f)))
        assertEquals(Compact, tier(WindowGeometry(widthDp = 599f, heightDp = 480f)))
        assertEquals(Compact, tier(WindowGeometry(widthDp = 600f, heightDp = 479f)))
        assertEquals(Expanded, tier(WindowGeometry(widthDp = 1000f, heightDp = 590f)))
        assertEquals(Compact, tier(WindowGeometry(widthDp = 1010f, heightDp = 590f)))
        // From a 600 dp short side the aspect ratio no longer matters.
        assertEquals(Expanded, tier(WindowGeometry(widthDp = 1030f, heightDp = 600f)))
        assertEquals(Compact, tier(WindowGeometry(widthDp = 1030f, heightDp = 599f)))
    }

    @Test
    fun wideTabletAndDesktopWindowsAreExpandedHoweverElongated() {
        // A 16:9 external display, and a freeform window on the tablet.
        assertEquals(Expanded, tier(WindowGeometry(widthDp = 1920f, heightDp = 1080f)))
        assertEquals(Expanded, tier(WindowGeometry(widthDp = 1280f, heightDp = 640f)))
        // A large phone held sideways at a small display size is still a phone.
        assertEquals(Compact, tier(WindowGeometry(widthDp = 1100f, heightDp = 514f)))
    }

    @Test
    fun theTabletsSplitScreenFollowsEachWindow() {
        val landscape = TAB_S8_PLUS_LANDSCAPE
        // Side by side in landscape: halves are Expanded, a third is a phone-sized column.
        assertEquals(
            Expanded,
            tier(WindowGeometry(widthDp = landscape.widthDp / 2 - 4f, heightDp = landscape.heightDp)),
        )
        assertEquals(Compact, tier(WindowGeometry(widthDp = landscape.widthDp / 3, heightDp = landscape.heightDp)))
        assertEquals(Expanded, tier(WindowGeometry(widthDp = landscape.widthDp * 2 / 3, heightDp = landscape.heightDp)))
        // Stacked in portrait: halves are Expanded, a third is a short window.
        val portrait = landscape.rotated()
        assertEquals(Expanded, tier(WindowGeometry(widthDp = portrait.widthDp, heightDp = portrait.heightDp / 2 - 4f)))
        assertEquals(Compact, tier(WindowGeometry(widthDp = portrait.widthDp, heightDp = portrait.heightDp / 3)))
    }

    @Test
    fun theUnfoldedFoldsSplitScreenIsCompactEvenWhereTheFoldCrossesIt() {
        // Even halves meet at the hinge; neither is crossed by it, nor wide enough.
        assertEquals(Compact, tier(WindowGeometry(widthDp = 373f, heightDp = 832f)))
        // The larger side of an uneven split is crossed by the fold, but is still a column.
        assertEquals(Compact, tier(WindowGeometry(widthDp = 496f, heightDp = 832f, folds = listOf(BOOK))))
        assertEquals(
            Compact,
            tier(WindowGeometry(widthDp = 496f, heightDp = 832f, folds = listOf(BOOK.copy(state = FoldState.Flat)))),
        )
    }

    @Test
    fun aShortWindowIsCompactEvenWithAFold() {
        // The inner screen held upright, split top and bottom: the fold runs through both.
        assertEquals(Compact, tier(WindowGeometry(widthDp = 750f, heightDp = 410f, folds = listOf(BOOK))))
        assertEquals(Compact, tier(WindowGeometry(widthDp = 750f, heightDp = 479f, folds = listOf(BOOK))))
        assertEquals(Expanded, tier(WindowGeometry(widthDp = 560f, heightDp = 480f, folds = listOf(BOOK))))
    }

    @Test
    fun theWideOrLandscapeRuleExpandsLandscapePhones() {
        val rule = TierOverride.WideOrLandscape
        assertEquals(Expanded, tier(PHONE_PORTRAIT.rotated(), rule))
        assertEquals(Expanded, tier(FOLD7_COVER.rotated(), rule))
        assertEquals(Compact, tier(FOLD7_COVER, rule))
        assertEquals(Expanded, tier(FOLD7_INNER, rule))
        assertEquals(Expanded, tier(TAB_S8_PLUS_LANDSCAPE.rotated(), rule))
        assertEquals(Compact, tier(WindowGeometry(widthDp = 699f, heightDp = 900f), rule))
    }

    @Test
    fun forcedTiersIgnoreTheWindow() {
        assertEquals(Expanded, tier(FOLD7_COVER, TierOverride.ForceExpanded))
        assertEquals(Compact, tier(TAB_S8_PLUS_LANDSCAPE, TierOverride.ForceCompact))
    }

    @Test
    fun aspectRatioIsLongSideOverShortSide() {
        assertEquals(1.6f, TAB_S8_PLUS_LANDSCAPE.aspectRatio, 0.01f)
        assertEquals(TAB_S8_PLUS_LANDSCAPE.aspectRatio, TAB_S8_PLUS_LANDSCAPE.rotated().aspectRatio, 0f)
        assertEquals(Float.POSITIVE_INFINITY, WindowGeometry(0f, 100f).aspectRatio, 0f)
    }

    private fun WindowGeometry.rotated() = copy(widthDp = heightDp, heightDp = widthDp)

    private companion object {
        val FOLD7_COVER = WindowGeometry(widthDp = 411f, heightDp = 960f)
        val FOLD7_INNER =
            WindowGeometry(
                widthDp = 750f,
                heightDp = 832f,
                folds = listOf(Fold(FoldOrientation.Vertical, FoldState.Flat)),
            )
        val TAB_S8_PLUS_LANDSCAPE = WindowGeometry(widthDp = 1280f, heightDp = 801f)
        val PHONE_PORTRAIT = WindowGeometry(widthDp = 411f, heightDp = 914f)
        val BOOK = Fold(FoldOrientation.Vertical, FoldState.HalfOpened, isSeparating = true)
        val TABLETOP = Fold(FoldOrientation.Horizontal, FoldState.HalfOpened, isSeparating = true)
    }
}
