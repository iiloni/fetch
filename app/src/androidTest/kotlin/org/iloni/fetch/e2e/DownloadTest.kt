package org.iloni.fetch.e2e

import android.content.ContentResolver
import android.graphics.Color
import android.os.Bundle
import android.provider.MediaStore
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.iloni.fetch.R
import org.iloni.fetch.core.data.downloads.DownloadStatus
import org.iloni.fetch.downloads.DownloadItem
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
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
    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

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

    /** What only the real MediaStore shows: which file changes its name, what it does about one that is taken, and what goes. */
    @Test
    fun renamingAndDeletingChangeTheFileAndNoOtherApps() {
        val base = name.removeSuffix(".bin")
        val theirs = "$base-theirs.bin"
        val similar = "$base-new-2.bin"
        // As another app would, without Fetch owning them.
        listOf(theirs, similar).forEach { device.executeShellCommand("cp /system/etc/hosts $FOLDER/$it") }
        assertEquals(setOf(theirs, similar), listed().toSet())
        download(announcedLength = contents.size)
        openList()

        rename(name, "$base-new")
        assertEquals("the extension stays", "$base-new.bin", items().single().fileName)
        assertHasContents("$base-new.bin")
        assertEquals("under one name", emptyList<String>(), listed().filter { it == name })

        // Taken by a file Fetch cannot see: it gets a number, and theirs is left as it was.
        rename("$base-new.bin", theirs)
        val numbered = items().single().fileName
        assertNotEquals(theirs, numbered)
        assertTrue("$numbered is numbered", numbered.startsWith("$base-theirs") && numbered.endsWith(".bin"))
        assertHasContents(numbered)

        rename(numbered, "$base-new.txt")
        assertEquals("another extension, as typed", "$base-new.txt", items().single().fileName)
        assertHasContents("$base-new.txt")

        rename("$base-new.txt", "$base-NEW.txt")
        assertEquals("in capitals, with itself in the way", "$base-NEW.txt", items().single().fileName)
        assertHasContents("$base-NEW.txt")
        rename("$base-NEW.txt", "$base-new.txt")

        // Renamed in another app: still the file Fetch saved, by its size and when it was made.
        device.executeShellCommand("mv $FOLDER/$base-new.txt $FOLDER/$base-moved.txt")
        assertTrue("$base-moved.txt" in listed())
        fetch.tap(fetch.described("More options for $base-new.txt"))
        fetch.tap(fetch.labelled(R.string.downloads_delete))
        fetch.awaitShown(fetch.labelled("Delete $base-new.txt?"))
        assertTrue("still there while the user is asked", "$base-moved.txt" in listed())
        fetch.tap(fetch.labelled(R.string.downloads_delete))
        fetch.await("the entry is gone") { items().isEmpty() }

        assertEquals("only theirs are left", setOf(theirs, similar), listed().toSet())
        for (file in listOf(theirs, similar)) {
            assertEquals("$file is as it was", size("/system/etc/hosts"), size("$FOLDER/$file"))
            device.executeShellCommand("rm $FOLDER/$file")
        }
    }

    private fun openList() {
        fetch.tap(fetch.described(R.string.bar_menu))
        fetch.tap(fetch.labelled(R.string.downloads_title))
        fetch.awaitShown(fetch.described("More options for $name"))
    }

    private fun rename(
        from: String,
        typed: String,
    ) {
        fetch.tap(fetch.described("More options for $from"))
        fetch.tap(fetch.labelled(R.string.downloads_rename))
        fetch.awaitShown(fetch.labelled(R.string.downloads_rename_title))
        val field = By.clazz("android.widget.EditText").focused(true)
        fetch.await("the field has the cursor") { device.hasObject(field) }
        fetch.await("the field takes the name") { device.findObject(field)?.let { it.text = typed } != null }
        // The dialog moves up for it, and a tap where it was would close it.
        fetch.awaitKeyboard()
        fetch.tap(fetch.labelled(R.string.downloads_rename))
        fetch.await("$from is renamed") { items().single().fileName != from }
    }

    /** The files in the folder that this test has to do with, as the shell sees them, whoever's they are. */
    private fun listed(): List<String> =
        device.executeShellCommand("ls -1 $FOLDER").lines().filter { it.startsWith(name.removeSuffix(".bin")) }

    private fun size(path: String): Long = device.executeShellCommand("stat -c %s $path").trim().toLong()

    private fun assertHasContents(name: String) {
        assertTrue("$name is in ${listed()}", name in listed())
        val uri = checkNotNull(items().single().destinationUri).toUri()
        assertArrayEquals(contents, resolver.openInputStream(uri)?.use { it.readBytes() })
    }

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

    private companion object {
        const val FOLDER = "/sdcard/Download"
    }
}
