package org.iloni.fetch.e2e

import android.content.ContentResolver
import android.graphics.Color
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

    /** Files in Downloads outlive the app's data, so every run has a name of its own. */
    private val name = "e2e-${System.currentTimeMillis()}.bin"

    @Test
    fun aDownloadIsSavedWhole() {
        val item = download(announcedLength = contents.size)

        assertEquals(DownloadStatus.Completed, item.status)
        val saved = resolver.openInputStream(checkNotNull(item.destinationUri).toUri())?.use { it.readBytes() }
        assertArrayEquals("the file is what the site sent", contents, saved)
        assertEquals("it is there once, under its own name", listOf(name), savedFiles())
        assertEquals("the site was asked once", 1, site.requestsFor("/$name").size)
    }

    /** The engine reports this one itself. */
    @Test
    fun aDownloadCutOffHalfwayFailsAndLeavesNoFile() = isCutOff(protocol = "HTTP/1.1")

    /** The engine ends this one like a whole file, so it is for Fetch to notice. */
    @Test
    fun aDownloadCutOffWithoutTheEngineNoticingFailsToo() = isCutOff(protocol = "HTTP/1.0")

    private fun isCutOff(protocol: String) {
        val item = download(announcedLength = contents.size * 2, protocol = protocol)

        assertEquals(DownloadStatus.Failed, item.status)
        assertEquals("nothing is left of it", emptyList<String>(), savedFiles())
    }

    /** Follows a link to [name], agrees to download it and waits until that has ended, one way or another. */
    private fun download(
        announcedLength: Int,
        protocol: String = "HTTP/1.1",
    ): DownloadItem {
        site.serve("/$name") {
            FixtureSite.Response(
                type = "application/octet-stream",
                headers = mapOf("Content-Disposition" to "attachment; filename=\"$name\""),
                body = contents,
                announcedLength = announcedLength,
                protocol = protocol,
            )
        }
        val link = "<a href='/$name' style='position: fixed; inset: 0'>The file</a>"
        fetch.open(site.page("/", "Files", link, style = "body { background: #1E8C50 }"))
        fetch.awaitPageShows(Color.rgb(0x1E, 0x8C, 0x50))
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

    /** What Downloads has of [name], unfinished files and numbered copies included. */
    private fun savedFiles(): List<String> {
        val column = MediaStore.Downloads.DISPLAY_NAME
        val query =
            Bundle().apply {
                putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
                putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "$column LIKE ?")
                putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf("%${name.removeSuffix(".bin")}%"))
            }
        return resolver
            .query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, arrayOf(column), query, null)
            ?.use { rows -> generateSequence { if (rows.moveToNext()) rows.getString(0) else null }.toList() }
            .orEmpty()
    }
}
