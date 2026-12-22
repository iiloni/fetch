package org.iloni.fetch.downloads

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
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

    /** As an earlier version of Fetch did. */
    private fun enqueue(): Long =
        platform.enqueue(
            DownloadManager
                .Request(Uri.parse("https://example.com/a.bin"))
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "a.bin"),
        )

    @Test
    fun theStateOfEachDownloadIsReadBackAndAForgottenOneIsMissing() {
        val id = enqueue()
        val request = shadowOf(shadowOf(platform).getRequest(id))
        request.status = DownloadManager.STATUS_RUNNING
        request.bytesSoFar = 10
        request.totalSize = 40

        val states = manager.query(listOf(id, 999L))

        assertEquals(SystemDownloadInfo(SystemDownloadState.Running, 10, 40, null), states[id]?.copy(localUri = null))
        assertEquals(SystemDownloadState.Missing, states[999L]?.state)
        assertTrue(manager.query(emptyList()).isEmpty())
    }

    @Test
    fun aRemovedDownloadIsMissing() {
        val id = enqueue()

        manager.remove(id)

        assertEquals(SystemDownloadState.Missing, manager.query(listOf(id))[id]?.state)
    }
}
