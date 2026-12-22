package org.iloni.fetch.browser

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.engine.DownloadRequest
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.downloads.TestBody
import org.iloni.fetch.testing.testBrowserController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BrowserDownloadsTest {
    private val engine = FakeBrowserEngine()
    private val downloads = mutableListOf<DownloadRequest>()

    private val body = TestBody("%PDF")

    private val request =
        DownloadRequest(
            url = "https://example.com/a.pdf",
            fileName = "a.pdf",
            mimeType = "application/pdf",
            body = body,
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
            assertFalse("the download manager's to close", body.isClosed)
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
            assertTrue("nobody else will", body.isClosed)
        }

    @Test
    fun aPrivateTabsDownloadIsMarkedPrivate() =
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

            assertEquals(listOf(request.copy(isPrivate = true)), downloads)
        }
}
