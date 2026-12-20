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
        assertEquals(Expanded, tier(WindowGeometry(widthDp = 1020f, heightDp = 600f)))
        assertEquals(Compact, tier(WindowGeometry(widthDp = 1030f, heightDp = 600f)))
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
