package org.iloni.fetch.e2e

import android.content.ContentResolver
import android.os.Bundle
import android.provider.MediaStore
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.iloni.fetch.R
import org.iloni.fetch.core.data.downloads.DownloadStatus
import org.iloni.fetch.downloads.DownloadItem
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import kotlin.random.Random

/** Downloads from the page's link to the file in the public Downloads folder. */
@RunWith(AndroidJUnit4::class)
class DownloadTest {
    private val site = FixtureSite()
    private val fetch = FetchDriver()
    private val resolver = InstrumentationRegistry.getInstrumentation().targetContext.contentResolver

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(site).around(fetch)

    private val contents = Random(seed = 22).nextBytes(3_000_000)

    @Test
    fun aDownloadIsSavedWhole() {
        val item = download("whole.bin", contents.size)

        assertEquals(DownloadStatus.Completed, item.status)
        val saved = resolver.openInputStream(checkNotNull(item.destinationUri).toUri())?.use { it.readBytes() }
        assertArrayEquals("the file is what the site sent", contents, saved)
        assertEquals(listOf("whole.bin"), filesNamed("whole"))
        assertEquals("the site was asked once", 1, site.requestsFor("/whole.bin").size)
    }

    @Test
    fun aDownloadCutOffHalfwayFailsAndLeavesNoFile() {
        val item = download("cut-off.bin", announcedLength = contents.size * 2)

        assertEquals(DownloadStatus.Failed, item.status)
        assertEquals("nothing is left of it", emptyList<String>(), filesNamed("cut-off"))
    }

    /** Follows a link to [name], agrees to download it and waits until that has ended, one way or another. */
    private fun download(
        name: String,
        announcedLength: Int,
    ): DownloadItem {
        site.serve("/$name") {
            FixtureSite.Response(
                type = "application/octet-stream",
                headers = mapOf("Content-Disposition" to "attachment; filename=\"$name\""),
                body = contents,
                announcedLength = announcedLength,
            )
        }
        val link = "<a href='/$name' style='position: fixed; inset: 0'>The file</a>"
        fetch.open(site.page("/", "Files", link))
        fetch.tapPage(0.5f, 0.35f)
        fetch.awaitShown(fetch.labelled(R.string.download_confirm_title))
        fetch.tap(fetch.labelled(R.string.download_confirm_download))
        fetch.await("the download has ended") { items().singleOrNull()?.status?.isFinished == true }
        return items().single()
    }

    private fun items(): List<DownloadItem> {
        val downloads = fetch.container.downloadManager
        return runBlocking { downloads.items.first() }
    }

    /** The files in Downloads, unfinished ones included, whose names start with [prefix]. */
    private fun filesNamed(prefix: String): List<String> {
        val name = MediaStore.Downloads.DISPLAY_NAME
        val query =
            Bundle().apply {
                putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
                putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "$name LIKE ?")
                putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf("$prefix%"))
            }
        return resolver
            .query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, arrayOf(name), query, null)
            ?.use { rows -> generateSequence { if (rows.moveToNext()) rows.getString(0) else null }.toList() }
            .orEmpty()
    }
}
