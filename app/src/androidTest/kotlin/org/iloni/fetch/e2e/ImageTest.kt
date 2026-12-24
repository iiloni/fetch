package org.iloni.fetch.e2e

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.iloni.fetch.R
import org.iloni.fetch.downloads.DownloadItem
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File

/** Images held in a page: which one the engine says it is, and what its site is asked for the picture. */
@RunWith(AndroidJUnit4::class)
class ImageTest {
    private val site = FixtureSite()
    private val fetch = FetchDriver()
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(site).around(fetch)

    private val picture =
        ByteArrayOutputStream()
            .also { output ->
                val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(GREEN) }
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
            }.toByteArray()

    /** Only for whoever has the page's cookie, and under a name and type that are both wrong. */
    private fun servePicture() =
        site.serve("/cat.php") { request ->
            if (request.headers["cookie"] == "seen=1") {
                FixtureSite.Response(type = "text/plain", body = picture)
            } else {
                FixtureSite.Response(status = "403 Forbidden", type = "text/plain")
            }
        }

    private fun imagePage(
        path: String,
        body: String = "<img src='/cat.php' alt='A cat' $FILLED>",
    ): String = site.page(path, "Pictures", body, headers = mapOf("Set-Cookie" to "seen=1; Path=/"))

    @Test
    fun aHeldImageIsSavedAsTheSiteSendsItToThePage() {
        servePicture()
        fetch.open(imagePage("/"))
        fetch.awaitPageShows(GREEN)
        val before = site.requestsFor("/cat.php").size

        fetch.holdPage(0.5f, 0.35f, fetch.labelled(R.string.image_save))
        fetch.tap(fetch.labelled(R.string.image_save))
        fetch.awaitShown(fetch.labelled(R.string.download_confirm_title))
        fetch.tap(fetch.labelled(R.string.download_confirm_download))
        fetch.await("the download has ended") { items().singleOrNull()?.status?.isFinished == true }

        val item = items().single()
        assertEquals("image/png", item.mimeType)
        assertTrue(item.fileName, item.fileName.startsWith("cat.php") && item.fileName.endsWith(".png"))
        assertArrayEquals(picture, read(checkNotNull(item.destinationUri).toUri()))
        val asked = site.requestsFor("/cat.php").drop(before).single()
        assertEquals("the page's origin is all it is told", site.url("/"), asked.headers["referer"])
    }

    @Test
    fun aPrivateTabsImageIsCopiedWithItsOwnCookiesAndWithoutAFile() {
        servePicture()
        // Regular browsing has another cookie for the site.
        site.serve("/regular") {
            FixtureSite.Response(
                headers = mapOf("Set-Cookie" to "seen=regular; Path=/"),
                body = "<!doctype html><title>Regular</title>Something to draw".toByteArray(),
            )
        }
        fetch.open(site.url("/regular"))
        fetch.openPrivateTab()
        fetch.goTo(site, imagePage("/"))
        fetch.awaitPageShows(GREEN)

        fetch.holdPage(0.5f, 0.35f, fetch.labelled(R.string.image_copy))
        val clip = copyImage()
        assertEquals("${context.packageName}.private_images", clip.getItemAt(0).uri.authority)
        assertEquals("image/png", clip.description.getMimeType(0))
        assertEquals(true, clip.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE))
        assertArrayEquals(picture, read(clip.getItemAt(0).uri))
        assertTrue("it is in no file", File(context.cacheDir, "shared_images").listFiles().isNullOrEmpty())
        assertEquals("seen=1", site.requestsFor("/cat.php").last().headers["cookie"])
    }

    @Test
    fun aLinkedImageIsSharedFromItsOwnSideOfTheMenu() {
        servePicture()
        fetch.open(imagePage("/", "<a href='/elsewhere'><img src='/cat.php' alt='A cat' $FILLED></a>"))
        fetch.awaitPageShows(GREEN)

        fetch.holdPage(0.5f, 0.35f, fetch.labelled(R.string.link_peek))
        assertTrue("one of the two at a time", !fetch.shows(fetch.labelled(R.string.image_share)))
        fetch.tap(fetch.labelled(R.string.hold_image))
        fetch.tap(fetch.labelled(R.string.image_share))
        val shareSheet = By.pkg("com.android.intentresolver")
        fetch.awaitShown(shareSheet)
        // It is on Fetch's task. Left there, Android may still be removing it when the next test starts,
        // and then kills that test's process with it.
        fetch.goBack()
        fetch.await("the share sheet is closed") { !fetch.shows(shareSheet) }

        val shared = File(context.cacheDir, "shared_images").walk().filter { it.isFile }.single()
        assertArrayEquals(picture, shared.readBytes())
    }

    /** Only the page has it: there is no site to ask, nor any address to name. */
    @Test
    fun anImageThePageMadeItselfCanBeCopied() {
        val body =
            """
            <img id="made" $FILLED><script>
            const canvas = document.createElement("canvas");
            canvas.width = canvas.height = 64;
            const pen = canvas.getContext("2d");
            pen.fillStyle = "#1E8C50";
            pen.fillRect(0, 0, 64, 64);
            canvas.toBlob(blob => { document.getElementById("made").src = URL.createObjectURL(blob); });
            </script>
            """.trimIndent()
        fetch.open(imagePage("/", body))
        fetch.awaitPageShows(GREEN)

        fetch.holdPage(0.5f, 0.35f, fetch.labelled(R.string.image_copy))
        assertTrue(!fetch.shows(fetch.labelled(R.string.image_copy_address)))
        val clip = copyImage()
        val copied = read(clip.getItemAt(0).uri)
        assertEquals("a PNG", "PNG", String(copied, 1, 3, Charsets.US_ASCII))
    }

    /** `localhost` and `127.0.0.1` are the same server and two sites. */
    @Test
    fun anotherSitesImageIsAskedForWithoutItsCookies() {
        site.serve("/cat.php") { FixtureSite.Response(type = "image/png", body = picture) }
        val elsewhere = site.url("/cat.php").replace("localhost", "127.0.0.1")
        fetch.open(imagePage("/visited").replace("localhost", "127.0.0.1"))
        fetch.open(imagePage("/", "<img src='$elsewhere' $FILLED>"))
        fetch.awaitPageShows(GREEN)
        val before = site.requestsFor("/cat.php").size

        fetch.holdPage(0.5f, 0.35f, fetch.labelled(R.string.image_copy))
        fetch.tap(fetch.labelled(R.string.image_copy))
        fetch.await("the site is asked") { site.requestsFor("/cat.php").size > before }
        assertNull(site.requestsFor("/cat.php").last().headers["cookie"])
    }

    /** Taps Copy image and waits for the clip. Android's clipboard outlives a test, so it is emptied first. */
    private fun copyImage(): ClipData {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        clipboard.clearPrimaryClip()
        fetch.await("the clipboard is empty") { !clipboard.hasPrimaryClip() }
        fetch.tap(fetch.labelled(R.string.image_copy))
        fetch.await("the image is on the clipboard") { clipboard.primaryClip?.getItemAt(0)?.uri != null }
        return checkNotNull(clipboard.primaryClip)
    }

    private fun items(): List<DownloadItem> {
        val downloads = fetch.container.downloadManager
        return runBlocking { downloads.items.first() }
    }

    private fun read(uri: Uri): ByteArray =
        checkNotNull(context.contentResolver.openInputStream(uri)).use { it.readBytes() }

    private companion object {
        val GREEN = Color.rgb(0x1E, 0x8C, 0x50)
        const val FILLED = "style='position: fixed; inset: 0; width: 100%; height: 100%; object-fit: fill'"
    }
}
