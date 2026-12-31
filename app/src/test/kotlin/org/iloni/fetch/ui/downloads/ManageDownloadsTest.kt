package org.iloni.fetch.ui.downloads

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.MainActivity
import org.iloni.fetch.core.data.downloads.DownloadStatus
import org.iloni.fetch.downloads.DeletionResult
import org.iloni.fetch.downloads.DownloadItem
import org.iloni.fetch.downloads.SharedFile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ManageDownloadsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun file(
        id: Int,
        type: String,
    ) = SharedFile(Uri.parse("content://media/external_primary/downloads/$id"), type)

    /** What the share sheet is given for [files]. */
    private fun sent(vararg files: SharedFile): Intent {
        val chooser = shareDownloadsIntent(context, files.toList())
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        assertArrayEquals(
            "Fetch takes shared text itself",
            arrayOf(ComponentName(context, MainActivity::class.java)),
            chooser.getParcelableArrayExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, ComponentName::class.java),
        )
        return IntentCompat.getParcelableExtra(chooser, Intent.EXTRA_INTENT, Intent::class.java)!!
    }

    private val Intent.clipped get() = List(clipData!!.itemCount) { clipData!!.getItemAt(it).uri }

    @Test
    fun oneFileIsSharedAsItsAddressForReadingOnly() {
        val pdf = file(1, "application/pdf")

        val send = sent(pdf)

        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("application/pdf", send.type)
        assertEquals(pdf.uri, IntentCompat.getParcelableExtra(send, Intent.EXTRA_STREAM, Uri::class.java))
        assertEquals(listOf(pdf.uri), send.clipped)
        assertTrue(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertFalse(send.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION != 0)
    }

    @Test
    fun severalFilesAreSharedTogether() {
        val files = arrayOf(file(1, "image/png"), file(2, "image/jpeg"), file(3, "image/png"))

        val send = sent(*files)

        assertEquals(Intent.ACTION_SEND_MULTIPLE, send.action)
        assertEquals("image/*", send.type)
        assertEquals(
            files.map { it.uri },
            IntentCompat.getParcelableArrayListExtra(send, Intent.EXTRA_STREAM, Uri::class.java),
        )
        assertEquals("each can be read", files.map { it.uri }, send.clipped)
    }

    @Test
    fun severalTypesAreSharedAsWhatTheyHaveInCommon() {
        assertEquals("image/png", commonType(listOf("image/png", "image/png")))
        assertEquals("image/*", commonType(listOf("image/png", "image/jpeg")))
        assertEquals("*/*", commonType(listOf("image/png", "application/pdf")))
    }

    @Test
    fun onlyWhatDidNotGoAsAskedIsTold() {
        fun item(name: String) = DownloadItem(1, name, "application/pdf", DownloadStatus.Completed, 1)
        val (a, b) = listOf(item("a.pdf"), item("b.pdf"))

        assertTrue(deletionTexts(context, DeletionResult()).isEmpty())
        assertEquals(
            listOf("Could not delete a.pdf", "Fetch could not find b.pdf, and only took it off the list"),
            deletionTexts(context, DeletionResult(missing = listOf(b), kept = listOf(a))),
        )
        assertEquals(
            listOf("Could not delete 2 files"),
            deletionTexts(context, DeletionResult(kept = listOf(a, b))),
        )
    }
}
