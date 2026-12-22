package org.iloni.fetch.browser

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.engine.DownloadRequest
import org.iloni.fetch.core.engine.ExternalLink
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.LayoutTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BrowserDownloadsTest {
    private val engine = FakeBrowserEngine()
    private val downloads = mutableListOf<DownloadRequest>()

    private val request =
        DownloadRequest(
            url = "https://example.com/a.pdf",
            fileName = "a.pdf",
            mimeType = "application/pdf",
            requestHeaders = mapOf("User-Agent" to "UA", "Referer" to "https://example.com/"),
        )

    @Test
    fun aTabsDownloadGoesToTheDownloadManager() =
        runTest {
            val controller =
                testBrowserController(
                    engine = engine,
                    scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
                    onDownload = downloads::add,
                )
            runCurrent()
            controller.openTab("https://example.com/")
            runCurrent()

            engine.session.requestDownload(request)
            runCurrent()

            assertEquals(listOf(request), downloads)
        }

    @Test
    fun theOtherPaneOfASplitMayStillAsk() =
        runTest {
            val controller =
                testBrowserController(
                    engine = engine,
                    scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
                    onDownload = downloads::add,
                )
            controller.onTierChanged(LayoutTier.Expanded)
            runCurrent()
            val first = controller.openTab("https://first.example/")
            runCurrent()
            val session = engine.session
            val second = controller.openTab("https://second.example/")
            runCurrent()
            controller.openInSplit(first, SplitSide.Left)
            controller.selectTab(second)

            session.requestDownload(request)
            val link = ExternalLink("mailto:someone@example.com", Intent(Intent.ACTION_VIEW), fallbackUrl = null)
            session.followExternalLink(link)
            runCurrent()

            assertEquals(listOf(request), downloads)
            assertEquals(first, controller.pendingAppLink.value?.tabId)
        }

    @Test
    fun aBackgroundTabCannotAskForADownload() =
        runTest {
            val controller =
                testBrowserController(
                    engine = engine,
                    scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
                    onDownload = downloads::add,
                )
            runCurrent()
            controller.openTab("https://first.example/")
            runCurrent()
            val background = engine.session
            controller.openTab("https://second.example/")
            runCurrent()

            background.requestDownload(request)
            runCurrent()

            assertTrue(downloads.isEmpty())
        }

    @Test
    fun aPrivateTabsDownloadIsMarkedPrivateAndCarriesNoReferer() =
        runTest {
            val controller =
                testBrowserController(
                    engine = engine,
                    scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
                    onDownload = downloads::add,
                )
            runCurrent()
            controller.openTab("https://example.com/", isPrivate = true)
            runCurrent()

            // A session that did not say it was private still belongs to a private tab.
            engine.session.requestDownload(request)
            runCurrent()

            val sent = downloads.single()
            assertTrue(sent.isPrivate)
            assertEquals(mapOf("User-Agent" to "UA"), sent.requestHeaders)
        }
}
