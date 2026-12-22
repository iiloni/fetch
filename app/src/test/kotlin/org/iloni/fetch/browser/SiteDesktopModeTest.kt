package org.iloni.fetch.browser

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.data.settings.SearchEngines
import org.iloni.fetch.core.data.tabs.SavedTab
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSavedTabRepository
import org.iloni.fetch.testing.MemorySiteOverrideRepository
import org.iloni.fetch.testing.temporaryDirectory
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.LayoutTier
import org.iloni.fetch.ui.library.FakeHistoryRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

private val SEARCH = SearchEngines.DuckDuckGo.searchTemplate
private const val DESKTOP_SITE = "https://desk.example"
private const val MOBILE_SITE = "https://phone.example"

/** Desktop or mobile pages: the tier's choice, per-site overrides and private tabs (FET-13). */
@RunWith(AndroidJUnit4::class)
class SiteDesktopModeTest {
    private val engine = FakeBrowserEngine()
    private val savedTabs = FakeSavedTabRepository()
    private val sites = MemorySiteOverrideRepository(mapOf(DESKTOP_SITE to true, MOBILE_SITE to false))
    private val errors = mutableListOf<String>()

    private lateinit var controller: BrowserController

    private fun TestScope.start(
        tier: LayoutTier = LayoutTier.Compact,
        vararg saved: SavedTab,
    ): BrowserController {
        savedTabs.state.value = saved.toList()
        controller =
            testBrowserController(
                engine = engine,
                scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
                savedTabs = savedTabs,
                history = FakeHistoryRepository(),
                siteOverrides = sites,
                thumbnails = TabThumbnailStore(temporaryDirectory(), io = StandardTestDispatcher(testScheduler)),
                onError = { message, _ -> errors += message },
            )
        controller.onTierChanged(tier)
        runCurrent()
        return controller
    }

    private fun TestScope.settle() {
        advanceTimeBy(10_000)
        runCurrent()
    }

    /** Opens a shown tab on [url] and returns its session, its page finished. */
    private fun open(
        url: String,
        isPrivate: Boolean = false,
    ): FakeEngineSession {
        controller.openTab(url, isPrivate = isPrivate)
        return engine.session.also { it.finishLoading() }
    }

    private val site get() = controller.desktopSite.value

    @Test
    fun compactRequestsMobilePagesAndExpandedDesktopOnes() =
        runTest {
            start(LayoutTier.Compact)
            assertFalse(open("https://plain.example/").state.value.desktopMode)
            assertEquals(
                DesktopSiteState("https://plain.example", effectiveDesktopMode = false, isOverridden = false),
                site,
            )

            controller.onTierChanged(LayoutTier.Expanded)
            assertTrue(open("https://other.example/").state.value.desktopMode)
            assertEquals(
                DesktopSiteState("https://other.example", effectiveDesktopMode = true, isOverridden = false),
                site,
            )
        }

    @Test
    fun aSiteOverrideWinsOverTheTier() =
        runTest {
            start(LayoutTier.Compact)
            assertTrue(open("$DESKTOP_SITE/page").state.value.desktopMode)
            assertEquals(DesktopSiteState(DESKTOP_SITE, effectiveDesktopMode = true, isOverridden = true), site)

            controller.onTierChanged(LayoutTier.Expanded)
            assertFalse(open("$MOBILE_SITE/page").state.value.desktopMode)
            assertEquals(DesktopSiteState(MOBILE_SITE, effectiveDesktopMode = false, isOverridden = true), site)
            assertTrue("reading overrides writes nothing", sites.writes.isEmpty())
        }

    @Test
    fun aFoldChangesOnlyTheNextNavigationAndLeavesOverriddenSitesAlone() =
        runTest {
            start(LayoutTier.Compact)
            val plain = open("https://plain.example/")
            val pinned = open("$MOBILE_SITE/")
            val desktopPinned = open("$DESKTOP_SITE/")

            controller.onTierChanged(LayoutTier.Expanded)
            assertFalse("the page on screen keeps its layout", plain.state.value.desktopMode)
            assertTrue("its next navigation is a desktop one", plain.requestedDesktopMode)
            assertFalse(pinned.requestedDesktopMode)
            assertTrue(desktopPinned.requestedDesktopMode)
            for (session in listOf(plain, pinned, desktopPinned)) {
                assertEquals("folding never reloads", 0, session.reloads + session.desktopReloads)
            }
            assertEquals(DesktopSiteState(DESKTOP_SITE, effectiveDesktopMode = true, isOverridden = true), site)

            controller.selectTab(
                controller.tabs.value.normalTabs[1]
                    .id,
            )
            controller.submit("https://plain.example/next", SEARCH)
            plain.finishLoading()
            assertTrue(plain.state.value.desktopMode)
            assertEquals(0, plain.desktopReloads)

            controller.onTierChanged(LayoutTier.Compact)
            assertTrue("unfolding back keeps the desktop page too", plain.state.value.desktopMode)
            assertEquals(0, plain.reloads + plain.desktopReloads)
        }

    @Test
    fun desktopSiteOnARegularTabIsRememberedForTheSiteAndReloads() =
        runTest {
            start(LayoutTier.Compact)
            controller.submit("example.com", SEARCH)
            val session = engine.session.also { it.finishLoading() }

            controller.toggleDesktopMode()
            assertTrue(session.state.value.desktopMode)
            assertEquals("the menu reloads the page in the new mode", 1, session.desktopReloads)
            assertEquals(listOf("https://example.com" to true), sites.writes)
            assertEquals(true, sites.desktopModes["https://example.com"])
            assertEquals(
                DesktopSiteState("https://example.com", effectiveDesktopMode = true, isOverridden = true),
                site,
            )

            assertTrue(
                "another tab on the site opens in desktop mode",
                open("https://example.com/other").state.value.desktopMode,
            )
            assertFalse("other sites still follow the tier", open("https://plain.example/").state.value.desktopMode)
        }

    @Test
    fun choosingTheTiersModeAgainReturnsTheSiteToTheTier() =
        runTest {
            start(LayoutTier.Compact)
            val session = open("https://example.com/")
            controller.toggleDesktopMode()
            session.finishLoading()

            controller.toggleDesktopMode()
            assertFalse(session.state.value.desktopMode)
            assertEquals(2, session.desktopReloads)
            assertEquals(listOf("https://example.com" to true, "https://example.com" to null), sites.writes)
            assertFalse("https://example.com" in sites.desktopModes)
            assertEquals(
                DesktopSiteState("https://example.com", effectiveDesktopMode = false, isOverridden = false),
                site,
            )

            controller.onTierChanged(LayoutTier.Expanded)
            assertTrue("the site follows the tier again", session.requestedDesktopMode)
        }

    @Test
    fun choosingTheTiersModeForASiteWithoutAnOverrideWritesNothing() =
        runTest {
            start(LayoutTier.Compact)
            val session = open("https://plain.example/")
            controller.onTierChanged(LayoutTier.Expanded)

            controller.toggleDesktopMode()
            assertTrue("the mobile page a fold left reloads as the tier's desktop one", session.state.value.desktopMode)
            assertEquals(1, session.desktopReloads)
            assertTrue(sites.writes.isEmpty())
            assertFalse(site.isOverridden)
        }

    @Test
    fun privateTabsKeepTheirOverridesInMemoryOnly() =
        runTest {
            start(LayoutTier.Compact)
            val private = open("https://secret.example/", isPrivate = true)
            controller.toggleDesktopMode()
            assertTrue(private.state.value.desktopMode)
            assertEquals(1, private.desktopReloads)
            assertEquals(
                DesktopSiteState("https://secret.example", effectiveDesktopMode = true, isOverridden = true),
                site,
            )

            assertTrue(
                "other private tabs share it",
                open("https://secret.example/2", isPrivate = true).state.value.desktopMode,
            )
            assertFalse("regular tabs never see it", open("https://secret.example/3").state.value.desktopMode)

            controller.switchPrivateMode(true)
            controller.toggleDesktopMode()
            controller.toggleDesktopMode()
            settle()
            assertTrue("a private tab never writes an override", sites.writes.isEmpty())
            assertEquals(mapOf(DESKTOP_SITE to true, MOBILE_SITE to false), sites.desktopModes)

            controller.closeAllPrivateTabs()
            assertFalse(
                "private overrides end with private browsing",
                open("https://secret.example/", isPrivate = true).state.value.desktopMode,
            )
        }

    @Test
    fun privateTabsFollowStoredOverridesAndCanOverrideThemInMemory() =
        runTest {
            start(LayoutTier.Compact)
            val private = open("$DESKTOP_SITE/", isPrivate = true)
            assertTrue(private.state.value.desktopMode)

            controller.toggleDesktopMode()
            assertFalse(private.state.value.desktopMode)
            assertEquals(DesktopSiteState(DESKTOP_SITE, effectiveDesktopMode = false, isOverridden = true), site)

            controller.toggleDesktopMode()
            assertTrue(private.state.value.desktopMode)
            assertEquals("back to the stored override", DesktopSiteState(DESKTOP_SITE, true, isOverridden = true), site)
            assertTrue(sites.writes.isEmpty())
            assertEquals(true, sites.desktopModes[DESKTOP_SITE])
        }

    @Test
    fun aLinkToAnotherSiteIsRequestedInThatSitesModeAndNeverReloads() =
        runTest {
            start(LayoutTier.Compact)
            val session = open("https://plain.example/")

            session.followLink("$DESKTOP_SITE/article")
            session.finishLoading()
            assertTrue("the first request already asks for the desktop page", session.state.value.desktopMode)
            assertEquals(DesktopSiteState(DESKTOP_SITE, effectiveDesktopMode = true, isOverridden = true), site)

            session.followLink("https://plain.example/back")
            session.finishLoading()
            assertFalse("a site without a choice gets the tier's page", session.state.value.desktopMode)

            controller.onTierChanged(LayoutTier.Expanded)
            session.followLink("$MOBILE_SITE/")
            session.finishLoading()
            assertFalse(session.state.value.desktopMode)
            session.followLink("https://plain.example/wide")
            session.finishLoading()
            assertTrue(session.state.value.desktopMode)

            assertEquals(0, session.reloads + session.desktopReloads)
            assertTrue(sites.writes.isEmpty())
        }

    @Test
    fun aServersRedirectToAnotherSiteIsRequestedInThatSitesMode() =
        runTest {
            start(LayoutTier.Compact)
            val session = open("https://plain.example/")
            session.followLink("https://short.example/abc")
            session.sendTo("$DESKTOP_SITE/article", isRedirect = true)
            session.finishLoading()
            assertTrue(session.state.value.desktopMode)
            assertEquals(0, session.reloads + session.desktopReloads)
        }

    @Test
    fun backAndForwardRequestEachPageInItsSitesMode() =
        runTest {
            start(LayoutTier.Compact)
            val session = open("https://plain.example/")
            session.followLink("$DESKTOP_SITE/")
            session.finishLoading()

            controller.goBack()
            session.finishLoading()
            assertFalse(session.state.value.desktopMode)
            controller.goForward()
            session.finishLoading()
            assertTrue(session.state.value.desktopMode)
        }

    @Test
    fun privateLinksFollowPrivateChoicesAndRegularOnesNeverDo() =
        runTest {
            start(LayoutTier.Compact)
            val private = open("https://secret.example/", isPrivate = true)
            controller.toggleDesktopMode()
            private.finishLoading()
            private.followLink("https://plain.example/")
            private.finishLoading()
            assertFalse(private.state.value.desktopMode)
            private.followLink("https://secret.example/again")
            private.finishLoading()
            assertTrue(private.state.value.desktopMode)

            val regular = open("https://plain.example/")
            regular.followLink("https://secret.example/")
            regular.finishLoading()
            assertFalse(regular.state.value.desktopMode)
            assertTrue(sites.writes.isEmpty())
        }

    @Test
    fun aLinkThatTurnsOutToBeADownloadLeavesThePagesModeForReloadAndBack() =
        runTest {
            start(LayoutTier.Compact)
            val session = open("https://plain.example/")
            session.followLink("https://plain.example/2")
            session.finishLoading()

            session.followLinkToDownload("$DESKTOP_SITE/file.zip")
            controller.reload()
            session.finishLoading()
            assertFalse(session.state.value.desktopMode)

            session.followLinkToDownload("$DESKTOP_SITE/file.zip")
            controller.goBack()
            assertFalse(session.requestedDesktopMode)
        }

    @Test
    fun hostsThatRedirectBetweenMobileAndDesktopNeverLoop() =
        runTest {
            start(LayoutTier.Compact)
            val session = open("https://m.shop.example/")
            controller.toggleDesktopMode()
            // The desktop reload is redirected to the desktop host.
            session.sendTo("https://www.shop.example/", isRedirect = true)
            session.finishLoading()
            assertTrue(session.state.value.desktopMode)
            assertEquals(
                "the menu's choice follows the reload it started to the other host",
                mapOf("https://m.shop.example" to true, "https://www.shop.example" to true),
                sites.desktopModes.filterKeys { "shop" in it },
            )
            assertEquals(
                DesktopSiteState("https://www.shop.example", effectiveDesktopMode = true, isOverridden = true),
                site,
            )

            // Later redirects back are ordinary navigations: they are not remembered or reloaded.
            session.sendTo("https://m.shop.example/cart")
            session.followLink("https://plain.example/")
            session.finishLoading()
            assertFalse(session.state.value.desktopMode)
            assertEquals(1, session.desktopReloads)
            assertEquals(2, sites.writes.size)
        }

    @Test
    fun aHostWithAChoiceSendingTheTabToOneWithoutSettlesOnOneLayout() =
        runTest {
            start(LayoutTier.Compact)
            val session = open("https://plain.example/")
            // Only the mobile host has a choice: desktop pages, which it sends to its other host,
            // which would send mobile visitors straight back.
            session.followLink("https://m.desk.example/")
            sites.setDesktopMode("https://m.desk.example", true)
            runCurrent()
            session.followLink("https://m.desk.example/")
            assertTrue(session.requestedDesktopMode)
            session.sendTo("https://www.desk.example/", isRedirect = true)
            assertTrue("the layout holds across the site's hosts", session.requestedDesktopMode)
            session.finishLoading()
            assertTrue(session.state.value.desktopMode)
        }

    @Test
    fun choosingALayoutInTheSiteSheetReloadsOnlyThatSitesPageOnScreen() =
        runTest {
            start(LayoutTier.Compact)
            val other = open("https://plain.example/1")
            val session = open("https://plain.example/2")
            val info = SiteInfo("https://plain.example")

            controller.siteSettings.setDesktop(info, true, reloadPage = true)
            assertEquals(1, session.desktopReloads)
            assertTrue(session.state.value.desktopMode)
            assertEquals("another tab takes it from its next page", 0, other.desktopReloads)
            assertTrue(other.requestedDesktopMode)
            session.finishLoading()

            controller.siteSettings.setDesktop(info, true, reloadPage = true)
            assertEquals("nothing to change", 1, session.desktopReloads)

            controller.siteSettings.reset(info, reloadPage = true)
            assertEquals(2, session.desktopReloads)
            assertFalse(session.state.value.desktopMode)
            assertTrue(sites.desktopModes.keys.none { "plain" in it })
        }

    @Test
    fun aLayoutPinnedInTheSiteSheetIsPinnedOnTheHostItsReloadLeadsTo() =
        runTest {
            start(LayoutTier.Compact)
            sites.setDesktopMode("https://www.shop.example", true)
            runCurrent()
            val session = open("https://www.shop.example/")
            controller.siteSettings.setDesktop(SiteInfo("https://www.shop.example"), false, reloadPage = true)
            session.sendTo("https://m.shop.example/", isRedirect = true)
            session.finishLoading()
            assertEquals(
                mapOf("https://www.shop.example" to false, "https://m.shop.example" to false),
                sites.desktopModes.filterKeys { "shop" in it },
            )
            controller.onTierChanged(LayoutTier.Expanded)
            assertFalse("it stays mobile on a wide screen", session.requestedDesktopMode)
        }

    @Test
    fun resettingASiteLeavesTheChoiceOfTheHostItsReloadLeadsTo() =
        runTest {
            start(LayoutTier.Compact)
            sites.setDesktopMode("https://www.shop.example", true)
            sites.setDesktopMode("https://m.shop.example", true)
            runCurrent()
            val session = open("https://www.shop.example/")
            controller.siteSettings.reset(SiteInfo("https://www.shop.example"), reloadPage = true)
            assertFalse(session.requestedDesktopMode)
            session.sendTo("https://m.shop.example/", isRedirect = true)
            assertTrue("which that host then gets", session.requestedDesktopMode)
            session.finishLoading()
            assertEquals(mapOf("https://m.shop.example" to true), sites.desktopModes.filterKeys { "shop" in it })
        }

    @Test
    fun aLayoutChosenInSettingsWaitsForTheNextPage() =
        runTest {
            start(LayoutTier.Compact)
            val session = open("https://plain.example/")
            controller.siteSettings.setDesktop(SiteInfo("https://plain.example"), true)
            assertEquals(0, session.desktopReloads)
            assertFalse(session.state.value.desktopMode)
            assertTrue(session.requestedDesktopMode)
        }

    @Test
    fun aChoiceThatMatchesTheTierIsKeptWhenMadeInSiteSettings() =
        runTest {
            start(LayoutTier.Compact)
            val session = open("https://plain.example/")
            controller.siteSettings.setDesktop(SiteInfo("https://plain.example"), false, reloadPage = true)
            assertEquals(0, session.desktopReloads)
            controller.onTierChanged(LayoutTier.Expanded)
            assertFalse("the site stays mobile on a wide screen", session.requestedDesktopMode)
        }

    @Test
    fun typedAddressesAndNewTabsLoadInTheirSitesModeDirectly() =
        runTest {
            start(LayoutTier.Compact)
            val session = open("https://plain.example/")
            controller.submit("desk.example", SEARCH)
            assertTrue(session.state.value.desktopMode)
            session.finishLoading()

            session.openInNewTab("$MOBILE_SITE/")
            engine.session.finishLoading()
            controller.onTierChanged(LayoutTier.Expanded)
            val fromLink = open("$MOBILE_SITE/x")
            assertFalse(fromLink.state.value.desktopMode)
            assertEquals(0, engine.sessions.sumOf { it.desktopReloads })
        }

    @Test
    fun aFoldDuringALoadFromAnotherSiteDoesNotReloadIt() =
        runTest {
            start(LayoutTier.Compact)
            val session = open("$DESKTOP_SITE/")
            session.followLink("https://plain.example/")
            controller.onTierChanged(LayoutTier.Expanded)
            session.finishLoading()
            assertFalse("the page keeps the layout it was requested in", session.state.value.desktopMode)
            assertTrue("the next one is a desktop page", session.requestedDesktopMode)
            assertEquals(0, session.desktopReloads)
        }

    @Test
    fun restoredTabsOpenInTheirSitesMode() =
        runTest {
            val saved =
                SavedTab("a", "$DESKTOP_SITE/", "A", 0, true, "fake-session-state:1\n0\n$DESKTOP_SITE/", null, 0)
            start(LayoutTier.Compact, saved)
            val session = engine.session
            assertTrue(session.state.value.desktopMode)
            session.finishLoading()
            assertEquals(0, session.desktopReloads)
        }

    @Test
    fun overridesClearedElsewhereApplyFromTheNextNavigation() =
        runTest {
            start(LayoutTier.Compact)
            val session = open("$DESKTOP_SITE/")
            backgroundScope.launch { sites.clearAll() }
            runCurrent()
            assertTrue("the page keeps its layout", session.state.value.desktopMode)
            assertFalse(session.requestedDesktopMode)
            assertEquals(0, session.desktopReloads)
            assertFalse(site.isOverridden)
        }

    @Test
    fun anOverrideThatCannotBeSavedIsDropped() =
        runTest {
            sites.failWrites = IOException("disk full")
            start(LayoutTier.Compact)
            val session = open("https://plain.example/")
            controller.toggleDesktopMode()
            settle()
            assertEquals(listOf("Could not save the site's desktop setting"), errors)
            assertTrue("the page still reloaded as asked", session.state.value.desktopMode)
            assertFalse(site.isOverridden)
            assertFalse("the site's next page follows the tier again", session.requestedDesktopMode)
        }

    @Test
    fun aPageOpenedBeforeTheOverridesAreReadReloadsInItsSitesMode() =
        runTest {
            val slow = MemorySiteOverrideRepository(mapOf(DESKTOP_SITE to true), readDelayMs = 5_000)
            controller =
                testBrowserController(
                    engine = engine,
                    scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
                    savedTabs = savedTabs,
                    siteOverrides = slow,
                    onError = { message, _ -> errors += message },
                )
            controller.onTierChanged(LayoutTier.Compact)
            controller.openFromApp("$DESKTOP_SITE/shared")
            val session = engine.session
            val plain = open("https://plain.example/")
            assertFalse(session.state.value.desktopMode)

            settle()
            assertTrue(session.state.value.desktopMode)
            assertEquals(1, session.desktopReloads)
            assertEquals("pages without an override are left alone", 0, plain.desktopReloads)
            assertTrue(errors.isEmpty())
        }

    @Test
    fun aPeekAndTheTabItBecomesRequestEachSiteInItsOwnLayout() =
        runTest {
            start(LayoutTier.Expanded)
            open("https://plain.example/")
            controller.peekAt("https://other.example/")
            val session = engine.session
            assertTrue("the tier's layout", session.state.value.desktopMode)
            session.followLink("$MOBILE_SITE/article")
            assertFalse("the site's own choice", session.state.value.desktopMode)

            controller.promotePeek()
            session.followLink("https://plain.example/back")
            assertTrue(session.state.value.desktopMode)
            session.followLink("$MOBILE_SITE/")
            assertFalse(session.state.value.desktopMode)
            session.finishLoading()
            assertEquals(DesktopSiteState(MOBILE_SITE, effectiveDesktopMode = false, isOverridden = true), site)
        }
}
