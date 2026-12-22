package org.iloni.fetch.browser

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.testing.MemorySiteOverrideRepository
import org.iloni.fetch.testing.testBrowserController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

private const val SITE = "https://example.com"
private const val OTHER = "https://other.example"

/** Darkened pages: the setting, each site's own choice and private tabs. */
@RunWith(AndroidJUnit4::class)
class DarkSitesTest {
    private val engine = FakeBrowserEngine()
    private val sites = MemorySiteOverrideRepository()
    private val setting = MutableStateFlow(false)
    private val isAppDark = MutableStateFlow(true)
    private val errors = mutableListOf<String>()
    private lateinit var controller: BrowserController

    private val state get() = controller.darkSite.value

    private fun TestScope.start() {
        controller =
            testBrowserController(
                engine = engine,
                scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
                siteOverrides = sites,
                onError = { message, _ -> errors += message },
                darkPages = setting,
                isAppDark = isAppDark,
            )
        runCurrent()
    }

    private fun open(
        url: String,
        isPrivate: Boolean = false,
    ) {
        controller.openTab(url, isPrivate = isPrivate)
        engine.session.finishLoading()
    }

    @Test
    fun aSiteFollowsTheSettingLive() =
        runTest {
            start()
            open("$SITE/page")
            assertEquals(DarkSiteState(SITE, isDarkened = false, isOverridden = false), state)

            setting.value = true
            assertEquals(DarkSiteState(SITE, isDarkened = true, isOverridden = false), state)
        }

    @Test
    fun aSiteCanBeLeftLightAndGoBackToTheSetting() =
        runTest {
            setting.value = true
            start()
            open("$SITE/page")

            controller.toggleDarkPage()
            assertEquals(DarkSiteState(SITE, isDarkened = false, isOverridden = true), state)
            assertEquals(mapOf(SITE to false), engine.darkPageSites)
            assertEquals("private tabs read regular choices", mapOf(SITE to false), engine.privateDarkPageSites)
            assertEquals("the page is never reloaded", 0, engine.session.reloads)

            controller.toggleDarkPage()
            assertEquals(DarkSiteState(SITE, isDarkened = true, isOverridden = false), state)
            assertTrue(engine.darkPageSites.isEmpty())
            assertEquals(listOf(SITE to false, SITE to null), sites.darkWrites)
        }

    @Test
    fun aSiteCanBeDarkenedAlone() =
        runTest {
            start()
            open("$SITE/page")
            controller.toggleDarkPage()
            assertEquals(DarkSiteState(SITE, isDarkened = true, isOverridden = true), state)

            open("$OTHER/")
            assertEquals(DarkSiteState(OTHER, isDarkened = false, isOverridden = false), state)
        }

    @Test
    fun aStoredChoiceIsReadAtLaunchAndClearedWithBrowsingData() =
        runTest {
            sites.setDarkPages(SITE, true)
            start()
            open("$SITE/page")
            assertTrue(state.isDarkened)
            assertEquals(mapOf(SITE to true), engine.darkPageSites)

            sites.clearAll()
            runCurrent()
            assertEquals(DarkSiteState(SITE, isDarkened = false, isOverridden = false), state)
            assertTrue(engine.darkPageSites.isEmpty())
        }

    @Test
    fun aPrivateTabsChoiceStaysInMemoryAndEndsWithPrivateBrowsing() =
        runTest {
            start()
            open("$SITE/page", isPrivate = true)
            controller.toggleDarkPage()
            assertTrue(state.isDarkened)
            assertEquals(mapOf(SITE to true), engine.privateDarkPageSites)
            assertTrue("regular tabs never hear of it", engine.darkPageSites.isEmpty())
            assertTrue("nothing is written", sites.darkWrites.isEmpty() && sites.state.value.isEmpty())

            controller.closeAllPrivateTabs()
            assertTrue(engine.privateDarkPageSites.isEmpty())
        }

    @Test
    fun aPrivateTabCanDifferFromAStoredChoice() =
        runTest {
            sites.setDarkPages(SITE, true)
            sites.darkWrites.clear()
            start()
            open("$SITE/page", isPrivate = true)

            controller.toggleDarkPage()
            assertEquals(mapOf(SITE to false), engine.privateDarkPageSites)
            assertEquals(mapOf(SITE to true), engine.darkPageSites)

            controller.toggleDarkPage()
            assertEquals(mapOf(SITE to true), engine.privateDarkPageSites)
            assertTrue(sites.darkWrites.isEmpty())
        }

    @Test
    fun aChoiceThatCannotBeSavedIsTakenBack() =
        runTest {
            sites.failWrites = IOException("disk full")
            start()
            open("$SITE/page")
            controller.toggleDarkPage()
            runCurrent()
            assertEquals(DarkSiteState(SITE, isDarkened = false, isOverridden = false), state)
            assertEquals(1, errors.size)
        }

    @Test
    fun darkAndDesktopChoicesForASiteAreApart() =
        runTest {
            start()
            open("$SITE/page")
            controller.toggleDesktopMode()
            engine.session.finishLoading()
            controller.toggleDarkPage()
            controller.toggleDesktopMode()
            assertTrue(state.isDarkened)
            assertEquals(
                true,
                sites.state.value
                    .single()
                    .darkPages,
            )
        }

    @Test
    fun aNewTabHasNoSiteToDarken() =
        runTest {
            setting.value = true
            start()
            assertEquals(DarkSiteState(), state)
            controller.toggleDarkPage()
            assertTrue(sites.darkWrites.isEmpty())
        }

    @Test
    fun inALightAppEverythingIsPausedAndResumesLive() =
        runTest {
            setting.value = true
            start()
            open("$SITE/page")
            assertTrue(state.isDarkened)

            isAppDark.value = false
            assertEquals(DarkSiteState(SITE, isDarkened = false, isOverridden = false, isPaused = true), state)

            isAppDark.value = true
            assertEquals(DarkSiteState(SITE, isDarkened = true, isOverridden = false), state)
            assertEquals("the page is never reloaded", 0, engine.session.reloads)
        }

    @Test
    fun aSitesOwnChoiceIsKeptWhilePaused() =
        runTest {
            sites.setDarkPages(SITE, true)
            sites.darkWrites.clear()
            isAppDark.value = false
            start()
            open("$SITE/page")
            assertEquals(DarkSiteState(SITE, isDarkened = false, isOverridden = true, isPaused = true), state)

            // A tap that comes as the app turns light would not show, so it changes nothing.
            controller.toggleDarkPage()
            assertTrue(sites.darkWrites.isEmpty())
            assertEquals(mapOf(SITE to true), engine.darkPageSites)

            isAppDark.value = true
            assertEquals(DarkSiteState(SITE, isDarkened = true, isOverridden = true), state)
        }

    @Test
    fun aPrivateTabsChoiceIsKeptWhilePaused() =
        runTest {
            start()
            open("$SITE/page", isPrivate = true)
            controller.toggleDarkPage()

            isAppDark.value = false
            assertFalse(state.isDarkened)
            assertTrue(state.isOverridden)
            controller.toggleDarkPage()

            isAppDark.value = true
            assertTrue(state.isDarkened)
            assertEquals(mapOf(SITE to true), engine.privateDarkPageSites)
            assertTrue(sites.darkWrites.isEmpty())
        }
}
