package org.iloni.fetch.ui.bar

import androidx.compose.ui.unit.dp
import org.iloni.fetch.core.data.settings.BarForm
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.CollapseStrategy
import org.iloni.fetch.core.data.settings.CompactBarStyle
import org.iloni.fetch.core.data.settings.ExpandedBarStyle
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.design.FetchRadii
import org.iloni.fetch.core.design.FetchSpacing
import org.iloni.fetch.tier.LayoutTier
import org.iloni.fetch.tier.WindowGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BarModelTest {
    private val policy = ScrollCollapsePolicy(collapseAfter = 48, expandAfter = 24, topZone = 16, jump = 2_000)

    private fun ScrollCollapse.scroll(vararg positions: Int) =
        positions.fold(this) { state, y -> state.scrolledTo(y, policy) }

    @Test
    fun scrollingDownPastTheThresholdCollapses() {
        val start = ScrollCollapse(scrollY = 100)
        assertFalse(start.scroll(120, 140, 147).collapsed)
        assertTrue(start.scroll(120, 140, 148).collapsed)
    }

    @Test
    fun aSmallerScrollUpBringsTheBarBack() {
        val collapsed = ScrollCollapse().scroll(100, 500)
        assertTrue(collapsed.collapsed)
        assertTrue(collapsed.scroll(490).collapsed)
        assertFalse(collapsed.scroll(490, 476).collapsed)
    }

    @Test
    fun turningAroundStartsTheCountOver() {
        // 40 down, 10 up, 40 down: never 48 in one go.
        val state = ScrollCollapse(scrollY = 100)
        assertFalse(state.scroll(140, 130, 170).collapsed)
        assertTrue(state.scroll(140, 130, 170, 180).collapsed)
    }

    @Test
    fun scrollingFurtherInTheCurrentStateCountsNothing() {
        val collapsed = ScrollCollapse().scroll(100, 1_000)
        assertEquals(0, collapsed.travel)
        assertEquals(0, collapsed.scroll(1_500).travel)
    }

    @Test
    fun theTopOfThePageAlwaysShowsTheBar() {
        val collapsed = ScrollCollapse().scroll(100, 400)
        assertFalse(collapsed.scroll(10).collapsed)
        assertFalse(collapsed.scroll(0).collapsed)
    }

    @Test
    fun aJumpIsNotAScroll() {
        // A restored position or an anchor link moves thousands of pixels in one report.
        assertFalse(ScrollCollapse(scrollY = 100).scroll(4_000).collapsed)
        val collapsed = ScrollCollapse().scroll(100, 5_000)
        assertTrue(collapsed.collapsed)
        assertTrue(collapsed.scroll(2_000).collapsed)
    }

    @Test
    fun expandOnlyOnTapIgnoresScrollingUp() {
        val manual = policy.copy(expandOnScrollUp = false)
        val collapsed = ScrollCollapse().scrolledTo(100, manual).scrolledTo(500, manual)
        assertTrue(collapsed.collapsed)

        // However far, and however many times, the page scrolls back up.
        val scrolledUp = listOf(400, 300, 350, 100).fold(collapsed) { state, y -> state.scrolledTo(y, manual) }
        assertTrue(scrolledUp.collapsed)
        assertEquals(0, scrolledUp.travel)
        assertEquals(100, scrolledUp.scrollY)

        // A tap still does, and the top of the page still shows it.
        assertFalse(scrolledUp.expanded().collapsed)
        assertFalse(scrolledUp.scrolledTo(10, manual).collapsed)
    }

    @Test
    fun expandOnlyOnTapStillCollapsesOnScrollingDown() {
        val manual = policy.copy(expandOnScrollUp = false)
        val expanded = ScrollCollapse().scrolledTo(100, manual).scrolledTo(500, manual).expanded()
        assertFalse(expanded.scrolledTo(540, manual).collapsed)
        assertTrue(expanded.scrolledTo(548, manual).collapsed)
    }

    @Test
    fun thePolicyFollowsTheSettings() {
        assertTrue(ScrollCollapsePolicy.of(CollapseStrategy.Center, expandOnlyOnTap = false).expandOnScrollUp)
        assertFalse(ScrollCollapsePolicy.of(CollapseStrategy.Center, expandOnlyOnTap = true).expandOnScrollUp)
        assertFalse(ScrollCollapsePolicy.of(CollapseStrategy.Side, expandOnlyOnTap = true).expandOnScrollUp)
        // Hidden, the bar has nothing to tap: an upward scroll always brings it back.
        assertTrue(ScrollCollapsePolicy.of(CollapseStrategy.Hide, expandOnlyOnTap = true).expandOnScrollUp)
    }

    @Test
    fun movingToAnotherPageOnScreenLeavesTheBarAsItIs() {
        val collapsed = ScrollCollapse(collapsed = true, scrollY = 900, travel = 10)
        assertEquals(ScrollCollapse(collapsed = true, scrollY = 300), collapsed.movedTo(300))
        val atTop = collapsed.movedTo(0)
        assertTrue("nobody scrolled to this top", atTop.scroll(0, 5, 12, 300).collapsed)
        assertFalse(atTop.scroll(300, 0).collapsed)
        assertFalse(ScrollCollapse(scrollY = 900).movedTo(300).collapsed)
    }

    @Test
    fun aBarKeptForAnotherPageStaysSmallUntilThatHasSettled() {
        val policy = ScrollCollapsePolicy()
        val bar = BarCollapse()
        bar.keep()
        assertEquals("a full bar has nothing to keep", 0, bar.kept)
        bar.scrolledTo(400, policy)
        bar.keep()
        bar.reset(0)
        bar.placedAt(0)
        bar.requested()
        bar.movedTo(0, policy)
        assertTrue(bar.collapsed)
        bar.settled()
        // Put where it was left, a moment after its load.
        bar.placedAt(900)
        assertTrue(bar.collapsed)
        bar.placedAt(0)
        assertFalse("the next page is a new one", bar.collapsed)
    }

    @Test
    fun aKeptBarStillComesBackByScrollingUpOrATap() {
        val policy = ScrollCollapsePolicy()
        for (recall in listOf<(BarCollapse) -> Unit>({ it.scrolledTo(300, policy) }, { it.expand() })) {
            val bar = BarCollapse()
            bar.scrolledTo(400, policy)
            bar.keep()
            recall(bar)
            assertFalse(bar.collapsed)
            assertEquals(0, bar.kept)
        }
    }

    @Test
    fun aHiddenBarComesBackOverTheTopOfAPageThatMayHaveNowhereToScroll() {
        val hide = ScrollCollapsePolicy.of(CollapseStrategy.Hide, expandOnlyOnTap = false)
        val hidden = ScrollCollapse(collapsed = true, scrollY = 900)
        assertFalse(hidden.movedTo(0, hide).collapsed)
        assertTrue(hidden.movedTo(300, hide).collapsed)
    }

    @Test
    fun expandingKeepsThePosition() {
        val expanded = ScrollCollapse().scroll(100, 400).expanded()
        assertFalse(expanded.collapsed)
        assertEquals(400, expanded.scrollY)
        // From there the page has to scroll down a full threshold again.
        assertFalse(expanded.scroll(440).collapsed)
    }

    @Test
    fun pagesShowTheirHostWithoutWww() {
        assertEquals(AddressLabel.Host("example.com"), label("https://www.example.com/a/b?c=d#e"))
        assertEquals(AddressLabel.Host("news.example.co.uk"), label("http://news.example.co.uk"))
        assertEquals(AddressLabel.Host("192.168.1.10"), label("http://192.168.1.10:8080/admin"))
        // Punycode stays punycode: a look-alike domain shows what it is.
        assertEquals(AddressLabel.Host("xn--80ak6aa92e.com"), label("https://xn--80ak6aa92e.com/"))
    }

    @Test
    fun searchResultsShowTheQuery() {
        assertEquals(AddressLabel.Search("kotlin flows"), label("https://duckduckgo.com/?q=kotlin+flows"))
        assertEquals(AddressLabel.Search("c++ & rust"), label("https://duckduckgo.com/?q=c%2B%2B+%26+rust&ia=web"))
        assertEquals(AddressLabel.Host("duckduckgo.com"), label("https://duckduckgo.com/?q="))
        assertEquals(AddressLabel.Host("duckduckgo.com"), label("https://duckduckgo.com/settings"))
    }

    @Test
    fun otherAddressesShowAsTheyAre() {
        assertEquals(AddressLabel.Empty, label(""))
        assertEquals(AddressLabel.Empty, label("about:blank"))
        assertEquals(AddressLabel.Raw("about:config"), label("about:config"))
    }

    @Test
    fun theLabelIsOnlyEverTheRealHost() {
        // Credentials before the host would let one site pose as another.
        assertEquals(AddressLabel.Host("evil.example"), label("https://accounts.example.com.verify@evil.example/x|y"))
        assertEquals(AddressLabel.Host("example.com"), label("https://user:pass@www.example.com:8443/"))
        assertEquals(AddressLabel.Host("example.com"), label("HTTPS://WWW.Example.COM/{a}^"))
        assertEquals(AddressLabel.Host("my_site.example"), label("https://my_site.example/"))
        assertEquals(AddressLabel.Host("[::1]"), label("http://[::1]:8080/"))
        assertEquals(AddressLabel.Host("example.com"), label("https://example.com?q=a/b"))
        assertEquals(AddressLabel.Raw("file:///sdcard/a.html"), label("file:///sdcard/a.html"))
    }

    @Test
    fun theCompactPillCentersAndCollapsesPerStrategy() {
        val compact = LayoutTier.Compact
        assertEquals(
            PillPlacement(0f, mini = false, hidden = false),
            place(compact, BarMode.Browsing, CollapseStrategy.Side),
        )
        assertEquals(
            PillPlacement(0f, mini = false, hidden = false),
            place(compact, BarMode.Editing, CollapseStrategy.Side),
        )
        assertEquals(
            PillPlacement(0f, mini = true, hidden = false),
            place(compact, BarMode.Collapsed, CollapseStrategy.Center),
        )
        assertEquals(
            PillPlacement(1f, mini = true, hidden = false),
            place(compact, BarMode.Collapsed, CollapseStrategy.Side),
        )
        assertEquals(
            PillPlacement(-1f, mini = true, hidden = false),
            place(compact, BarMode.Collapsed, CollapseStrategy.Side, UrlPillSide.Left),
        )
        assertEquals(
            PillPlacement(0f, mini = false, hidden = true),
            place(compact, BarMode.Collapsed, CollapseStrategy.Hide),
        )
    }

    @Test
    fun theExpandedPillSitsOnItsSide() {
        val expanded = LayoutTier.Expanded
        assertEquals(1f, place(expanded, BarMode.Browsing, CollapseStrategy.Center).bias)
        assertEquals(-1f, place(expanded, BarMode.Browsing, CollapseStrategy.Center, UrlPillSide.Left).bias)
        assertEquals(-1f, place(expanded, BarMode.FindInPage, CollapseStrategy.Center, UrlPillSide.Left).bias)
        // Editing takes the middle of the row, whichever side the URL pill keeps.
        assertEquals(0f, place(expanded, BarMode.Editing, CollapseStrategy.Center, UrlPillSide.Left).bias)
        assertEquals(0f, place(expanded, BarMode.Editing, CollapseStrategy.Center).bias)
        assertEquals(0f, place(expanded, BarMode.Collapsed, CollapseStrategy.Center, UrlPillSide.Left).bias)
        assertEquals(
            PillPlacement(-1f, mini = false, hidden = true),
            place(expanded, BarMode.Collapsed, CollapseStrategy.Hide, UrlPillSide.Left),
        )
    }

    private fun label(url: String) = addressLabel(url, "https://duckduckgo.com/?q=%s")

    private fun place(
        tier: LayoutTier,
        mode: BarMode,
        strategy: CollapseStrategy,
        side: UrlPillSide = UrlPillSide.Right,
    ) = pillPlacement(tier, mode, strategy, side)

    // The site a long host keeps whole

    @Test
    fun theSiteIsTheEndThatNamesWhoOwnsTheHost() {
        assertEquals("wikipedia.org", siteOf("en.wikipedia.org"))
        assertEquals("evil.test", siteOf("paypal.com.account-verify.evil.test"))
        assertEquals("bbc.co.uk", siteOf("news.bbc.co.uk"))
        assertEquals("github.io", siteOf("someone.github.io"))
        assertEquals("example.com", siteOf("example.com"))
        assertEquals("localhost", siteOf("localhost"))
    }

    @Test
    fun theSiteErrsLongNeverShort() {
        // Without a suffix list, a short label before a country code may be a suffix: keep it.
        assertEquals("example.com.au", siteOf("shop.example.com.au"))
        assertEquals("foo.bar.io", siteOf("foo.bar.io"))
        // An address is all site.
        assertEquals("192.168.1.20", siteOf("192.168.1.20"))
        assertEquals("[::1]", siteOf("[::1]"))
        assertEquals("example.com.", siteOf("www2.example.com."))
    }

    @Test
    fun theEdgeShowsOnlyBehindTheFullBarOverAPageInView() {
        for (mode in BarMode.entries) {
            assertEquals(mode == BarMode.Browsing, barEdgeVisible(mode, hasPage = true, pageInView = true))
            assertFalse(barEdgeVisible(mode, hasPage = false, pageInView = true))
            assertFalse(barEdgeVisible(mode, hasPage = true, pageInView = false))
        }
    }

    @Test
    fun buttonsLeaveTheAddressRoomToBeRead() {
        // A phone's pill, at the usual widths less the gutters.
        assertEquals(3, BarForm.Pill.buttonsThatFit(328.dp))
        assertEquals(4, BarForm.Pill.buttonsThatFit(379.dp))
        assertEquals(5, BarForm.Pill.buttonsThatFit(398.dp))
        assertEquals(BarForm.Pill.capacity, BarForm.Pill.buttonsThatFit(560.dp))
        assertEquals(0, BarForm.Pill.buttonsThatFit(120.dp))
        // The URL pill widens for them, so there is room for most at an unfolded phone's width.
        val spacing = FetchSpacing()
        assertEquals(5, spacing.roomForButtons(BarForm.OneRow, 841.dp))
        assertEquals(BarForm.OneRow.capacity, spacing.roomForButtons(BarForm.OneRow, 1280.dp))
        assertEquals(4, spacing.roomForButtons(BarForm.Pill, 411.dp))
        assertEquals(BarForm.TwoRows.capacity, spacing.roomForButtons(BarForm.TwoRows, 841.dp))
        assertEquals(10, BarForm.TwoRows.buttonsThatFit(720.dp))
    }

    @Test
    fun aPhonesTwoRowsHaveRoomForMore() {
        val spacing = FetchSpacing()
        val card = BarForm.PhoneCard
        assertEquals(listOf(2, 3, 3), listOf(320.dp, 360.dp, 411.dp).map { spacing.roomForButtons(card, it) })
        assertEquals(listOf(5, 6, 7), listOf(320.dp, 360.dp, 411.dp).map { spacing.roomForLowerButtons(card, it) })
        assertEquals(card.lowerCapacity, spacing.roomForLowerButtons(card, 700.dp))
        assertEquals("all of the first ones fit the narrowest phone", 5, card.defaultButtons.below?.size)
        for (form in BarForm.entries - card) assertEquals(0, spacing.roomForLowerButtons(form, 1280.dp))
        assertEquals(112.dp, spacing.barHeight(card))
    }

    @Test
    fun aCardIsRounderAndConcentricWithTheAddresssField() {
        val spacing = FetchSpacing()
        val radii = FetchRadii()
        val card = spacing.barHeight(BarForm.PhoneCard)
        assertEquals("one shape does for both", card, spacing.barHeight(BarForm.TwoRows))
        val shape = BarCardShape(radii.pill, radii.dockedSheet, spacing.pillHeight, card)
        for (form in listOf(BarForm.PhoneCard, BarForm.TwoRows)) {
            assertEquals(radii.pill, FetchRadii.concentric(shape.radiusAt(card), spacing.barInset(form)))
        }
        // With the morph there and back, and past either end of a spring.
        val heights = listOf(36.dp, spacing.pillHeight, (spacing.pillHeight + card) / 2, card, 120.dp)
        assertEquals(listOf(22.dp, 22.dp, 26.dp, 30.dp, 30.dp), heights.map(shape::radiusAt))
    }

    @Test
    fun eachTierHasTheLayoutChosenForIt() {
        val phone = BrowserSettings(compactBarStyle = CompactBarStyle.TwoRows)
        val unfolded = BrowserSettings(expandedBarStyle = ExpandedBarStyle.TwoRows)
        assertEquals(BarForm.PhoneCard, phone.barForm(LayoutTier.Compact))
        assertEquals(BarForm.OneRow, phone.barForm(LayoutTier.Expanded))
        assertEquals(BarForm.Pill, unfolded.barForm(LayoutTier.Compact))
        assertEquals(BarForm.TwoRows, unfolded.barForm(LayoutTier.Expanded))

        // On its side, or in a short half of the screen, a phone has the pill.
        assertTrue(WindowGeometry(widthDp = 411f, heightDp = 914f).isRoomForTwoRows)
        assertFalse(WindowGeometry(widthDp = 914f, heightDp = 411f).isRoomForTwoRows)
        assertEquals(BarForm.Pill, phone.barForm(LayoutTier.Compact, isRoomForTwoRows = false))
        assertEquals(BarForm.TwoRows, unfolded.barForm(LayoutTier.Expanded, isRoomForTwoRows = false))
    }

    @Test
    fun theUrlPillWidensForItsButtonsUpToHalfTheRow() {
        assertEquals(240.dp, expandedUrlPillWidth(720.dp))
        assertEquals(288.dp, expandedUrlPillWidth(720.dp, buttons = 48.dp))
        assertEquals(360.dp, expandedUrlPillWidth(720.dp, buttons = 240.dp))
        // Never narrower than without them, in a row where half is less.
        assertEquals(240.dp, expandedUrlPillWidth(460.dp, buttons = 96.dp))
    }
}
