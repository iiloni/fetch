package org.iloni.fetch.core.engine.gecko

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.engine.DownloadRequest
import org.iloni.fetch.core.engine.EngineEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.WebResponse
import java.io.ByteArrayInputStream

@RunWith(AndroidJUnit4::class)
class ExternalResponsesTest {
    private class Body : ByteArrayInputStream("a,b".toByteArray()) {
        var isClosed = false

        override fun close() {
            isClosed = true
        }
    }

    private val body = Body()

    @Test
    fun aResponseBecomesARequestWithItsBodyStillOpen() {
        for (url in listOf("https://e.com/export", "blob:https://e.com/1-2", "data:text/csv,a%2Cb")) {
            val response =
                WebResponse
                    .Builder(url)
                    .header("Content-Type", "text/csv")
                    .header("Content-Disposition", "attachment; filename=\"export.csv\"")
                    .skipConfirmation(true)
                    .body(body)
                    .build()

            val request = response.toDownloadRequest(pageUrl = "https://e.com/", isPrivate = true)

            assertEquals(url, request.url)
            assertEquals("export.csv", request.fileName)
            assertEquals("text/csv", request.mimeType)
            assertEquals("https://e.com/", request.pageUrl)
            assertTrue(request.isPrivate)
            assertTrue(request.skipConfirmation)
            assertSame(body, request.body)
            assertFalse(body.isClosed)
        }
    }

    @Test
    fun aRequestGoesToWhoeverFollowsTheSession() =
        runTest {
            val events = MutableSharedFlow<EngineEvent>(extraBufferCapacity = 1)
            val received = mutableListOf<EngineEvent>()
            val follower = launch(UnconfinedTestDispatcher(testScheduler)) { events.collect(received::add) }
            val request = DownloadRequest("https://e.com/a", "a", "text/plain", body = body)

            events.offerDownload(request)

            assertEquals(listOf<EngineEvent>(EngineEvent.DownloadRequested(request)), received)
            assertFalse(body.isClosed)
            follower.cancel()
        }

    @Test
    fun aRequestNobodyFollowsIsClosed() {
        val events = MutableSharedFlow<EngineEvent>(extraBufferCapacity = 1)

        events.offerDownload(DownloadRequest("https://e.com/a", "a", "text/plain", body = body))

        assertTrue(body.isClosed)
    }
}
