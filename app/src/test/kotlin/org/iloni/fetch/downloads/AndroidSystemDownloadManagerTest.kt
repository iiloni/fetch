package org.iloni.fetch.downloads

import android.app.DownloadManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

@RunWith(AndroidJUnit4::class)
class AndroidSystemDownloadManagerTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val platform = context.getSystemService(DownloadManager::class.java)
    private val manager = AndroidSystemDownloadManager(context)

    @Test
    fun aDownloadIsAVisibleRequestIntoDownloadsWithItsHeaders() {
        val id =
            manager.enqueue(
                SystemDownloadSpec(
                    url = "https://example.com/files/a.pdf",
                    fileName = "Q4 report.pdf",
                    mimeType = "application/pdf",
                    headers = mapOf("User-Agent" to "UA", "Referer" to "https://example.com/"),
                ),
            )

        val request = shadowOf(shadowOf(platform).getRequest(id))
        assertEquals("https://example.com/files/a.pdf", request.uri.toString())
        assertEquals("Q4 report.pdf", request.title)
        assertEquals("application/pdf", request.mimeType)
        assertEquals(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED, request.notificationVisibility)
        assertTrue(request.destination.toString(), request.destination.toString().endsWith("/Download/Q4 report.pdf"))
        assertEquals(
            listOf("User-Agent" to "UA", "Referer" to "https://example.com/"),
            request.requestHeaders.map { it.first to it.second },
        )
    }

    @Test
    fun theStateOfEachDownloadIsReadBackAndAForgottenOneIsMissing() {
        val id = manager.enqueue(SystemDownloadSpec("https://example.com/a.bin", "a.bin", "application/octet-stream"))
        val request = shadowOf(shadowOf(platform).getRequest(id))
        request.status = DownloadManager.STATUS_RUNNING
        request.bytesSoFar = 10
        request.totalSize = 40

        val states = manager.query(listOf(id, 999L))

        assertEquals(SystemDownloadInfo(SystemDownloadState.Running, 10, 40, null), states[id]?.copy(localUri = null))
        assertEquals(SystemDownloadState.Missing, states[999L]?.state)
        assertTrue(manager.query(emptyList()).isEmpty())
    }
}
