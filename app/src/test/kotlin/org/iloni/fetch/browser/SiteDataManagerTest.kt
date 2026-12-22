package org.iloni.fetch.browser

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.data.history.HistoryEntry
import org.iloni.fetch.core.data.sites.SiteOverride
import org.iloni.fetch.core.engine.SiteData
import org.iloni.fetch.core.engine.SiteDataScope
import org.iloni.fetch.core.engine.SitePermission
import org.iloni.fetch.core.engine.SitePermissionChoice
import org.iloni.fetch.core.engine.SitePermissionKind
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.testing.MemorySiteOverrideRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.ui.library.FakeHistoryRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

private const val SITE = "https://www.example.com"

/** Which sites are listed for clearing, and what clearing one does to the page on screen. */
@RunWith(AndroidJUnit4::class)
class SiteDataManagerTest {
    private val engine = FakeBrowserEngine()
    private val history = FakeHistoryRepository()
    private val overrides = MemorySiteOverrideRepository()
    private val errors = mutableListOf<String>()
    private lateinit var controller: BrowserController

    private val data get() = controller.siteData

    private fun TestScope.start() {
        controller =
            testBrowserController(
                engine = engine,
                scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
                history = history,
                siteOverrides = overrides,
                onError = { message, _ -> errors += message },
            )
        runCurrent()
    }

    private fun visited(vararg urls: String) {
        history.state.value = urls.mapIndexed { index, url -> HistoryEntry(index + 1L, url, "", index.toLong(), 1) }
    }

    @Test
    fun sitesWithCookiesAreApartFromThoseOnlyKnownToFetch() =
        runTest {
            engine.siteData.cookies += mapOf("shop.example" to 2, "ads.example" to 1)
            visited(
                "https://www.shop.example/a?b",
                "http://read.example:8080/",
                "about:config",
                "file:///sdcard/a.html",
            )
            overrides.state.value = listOf(SiteOverride("https://chosen.example", true, 0))
            engine.sitePermissions.stored +=
                SitePermission("https://maps.example", SitePermissionKind.Location, SitePermissionChoice.Allow)
            start()

            val list = data.sites().first() as SiteDataList.Sites
            assertEquals(listOf(SiteData("ads.example", 1), SiteData("shop.example", 2)), list.withCookies)
            assertEquals(listOf("chosen.example", "maps.example", "read.example"), list.others.map { it.site })
            assertEquals("https://www.shop.example", list.origins["shop.example"])
            assertEquals("http://read.example:8080", list.origins["read.example"])
            assertNull(list.origins["ads.example"])
        }

    @Test
    fun anExtensionsPageIsNoSite() =
        runTest {
            start()
            assertNull(data.site("moz-extension://0f63faf6").first())
            assertTrue(errors.isEmpty())
        }

    @Test
    fun whatTheEngineCannotSayIsNotPassedOffAsNothing() =
        runTest {
            visited("https://read.example/")
            engine.siteData.readFailure = IOException()
            start()
            assertEquals(SiteDataList.Unavailable, data.sites().first())
            assertNull(data.site(SITE).first())
            assertEquals(2, errors.size)
        }

    @Test
    fun clearingFromThePageReloadsItAndReadsAgain() =
        runTest {
            engine.siteData.cookies["example.com"] = 3
            start()
            controller.openTab("$SITE/account")
            engine.session.finishLoading()
            val seen = mutableListOf<Int?>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                data.site(SITE).collect { seen += it?.cookies }
            }
            val reloads = engine.session.reloads

            assertTrue(data.clear("example.com", SiteDataScope.CookiesAndStorage, reloadOrigin = SITE))
            assertEquals(listOf("example.com" to SiteDataScope.CookiesAndStorage), engine.siteData.clears)
            assertEquals(listOf(3, 0), seen)
            assertEquals(reloads + 1, engine.session.reloads)

            // Settings covers the page, and names none.
            assertTrue(data.clear("example.com", SiteDataScope.StorageOnly))
            assertEquals(reloads + 1, engine.session.reloads)
        }

    @Test
    fun anotherSitesPageAndPrivateTabsDoNotReload() =
        runTest {
            start()
            controller.openTab("https://other.example/")
            engine.session.finishLoading()
            val other = engine.session
            data.clear("example.com", SiteDataScope.CookiesAndStorage, reloadOrigin = SITE)
            assertEquals(0, other.reloads)

            controller.openTab("$SITE/", isPrivate = true)
            engine.session.finishLoading()
            data.clear("example.com", SiteDataScope.CookiesAndStorage, reloadOrigin = SITE)
            assertEquals(0, engine.session.reloads)
        }

    @Test
    fun aFailedClearSaysSoAndLeavesThePage() =
        runTest {
            engine.siteData.clearFailure = IOException()
            start()
            controller.openTab("$SITE/")
            engine.session.finishLoading()
            assertFalse(data.clear("example.com", SiteDataScope.CookiesAndStorage, reloadOrigin = SITE))
            assertEquals(0, engine.session.reloads)
            assertEquals(1, errors.size)
        }
}
