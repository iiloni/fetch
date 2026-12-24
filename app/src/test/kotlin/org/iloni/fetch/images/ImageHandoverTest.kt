package org.iloni.fetch.images

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.iloni.fetch.core.engine.DownloadRequest
import org.iloni.fetch.core.engine.ImageProblem
import org.iloni.fetch.downloads.ArrivingBody
import org.iloni.fetch.downloads.TestBody
import org.iloni.fetch.downloads.TestFileTypes
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import java.io.File
import java.io.InputStream

@RunWith(AndroidJUnit4::class)
class ImageHandoverTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val directory = File(context.cacheDir, ImageHandover.DIRECTORY)
    private var now = System.currentTimeMillis()

    private fun handover(
        maxBytes: Int = 100,
        timeoutMs: Long = 5_000,
    ) = ImageHandover(
        context,
        types = TestFileTypes,
        clock = { now },
        maxBytes = maxBytes,
        timeoutMs = timeoutMs,
        addressOf = Uri::fromFile,
    )

    private fun request(
        body: InputStream,
        isPrivate: Boolean = false,
        length: Long = -1,
        name: String = "cat.png",
    ) = DownloadRequest("https://example.com/cat.png", name, "image/png", length, isPrivate = isPrivate, body = body)

    private fun files(): List<File> = directory.walk().filter { it.isFile }.toList()

    private fun awaitNoFiles() {
        val deadline = System.currentTimeMillis() + 5_000
        while (directory.listFiles().orEmpty().isNotEmpty()) {
            check(System.currentTimeMillis() < deadline) { "left behind: ${files()}" }
            Thread.sleep(10)
        }
    }

    private fun ready(result: HandoverResult) = (result as HandoverResult.Ready).image

    @After
    fun forget() {
        PrivateImages.clear()
        directory.deleteRecursively()
    }

    @Test
    fun aRegularTabsPictureIsAFileOfItsOwn() =
        runBlocking {
            val body = TestBody("picture")
            val image = ready(handover().hold(request(body, name = "../../cat.png")))
            assertTrue(body.isClosed)
            assertEquals("cat.png", image.fileName)
            assertEquals("picture", files().single().readText())
            val again = ready(handover().hold(request(TestBody("other"))))
            assertFalse("one address leads to one picture", image.uri == again.uri)
        }

    @Test
    fun aPrivateTabsPictureNeverReachesTheDisk() =
        runBlocking {
            val image = ready(handover().hold(request(TestBody("secret"), isPrivate = true)))
            assertTrue(image.isPrivate)
            assertFalse(directory.exists())
            assertArrayEquals("secret".toByteArray(), PrivateImages.find(image.uri.lastPathSegment!!)?.bytes)
            assertFalse("nor is its name in the address", "cat" in image.uri.toString())

            handover().forgetPrivate()
            assertNull(PrivateImages.find(image.uri.lastPathSegment!!))
        }

    @Test
    fun aPictureTooLargeLeavesNothing() =
        runBlocking {
            for (request in listOf(
                request(TestBody("x".repeat(101))),
                request(TestBody("x"), length = 101),
                request(TestBody("x".repeat(101)), isPrivate = true),
            )) {
                assertEquals(HandoverResult.Failed(ImageProblem.TooLarge), handover().hold(request))
                assertTrue((request.body as TestBody).isClosed)
            }
            awaitNoFiles()
            assertNotNull("just within it", ready(handover().hold(request(TestBody("x".repeat(100))))))
        }

    @Test
    fun aPictureThereIsNoMemoryForIsTooLarge() =
        runBlocking {
            var isClosed = false
            val body =
                object : InputStream() {
                    override fun read(): Int = throw OutOfMemoryError("Java heap space")

                    override fun close() {
                        isClosed = true
                    }
                }
            assertEquals(
                HandoverResult.Failed(ImageProblem.TooLarge),
                handover().hold(request(body, isPrivate = true)),
            )
            assertTrue(isClosed)
        }

    @Test
    fun aPrivatePictureIsWholeWhateverLengthWasAnnounced() =
        runBlocking {
            for (length in listOf(-1L, 3L, 6L)) {
                val image = ready(handover().hold(request(TestBody("secret"), isPrivate = true, length = length)))
                val kept = PrivateImages.find(image.uri.lastPathSegment!!)
                assertArrayEquals("$length", "secret".toByteArray(), kept?.bytes)
            }
        }

    @Test
    fun aPictureCutShortLeavesNothing() =
        runBlocking {
            assertEquals(
                HandoverResult.Failed(ImageProblem.Unreachable),
                handover().hold(request(TestBody("half"), length = 8)),
            )
            val broken = ArrivingBody().apply { send("half") }.apply { breakOff() }
            assertEquals(HandoverResult.Failed(ImageProblem.Unreachable), handover().hold(request(broken)))
            assertTrue(broken.isClosed)
            awaitNoFiles()
        }

    @Test
    fun aPictureThatStopsArrivingIsGivenUpOn() =
        runBlocking {
            val stuck = ArrivingBody().apply { send("half") }
            assertEquals(
                HandoverResult.Failed(ImageProblem.Unreachable),
                handover(timeoutMs = 50).hold(request(stuck)),
            )
            assertTrue(stuck.isClosed)
            stuck.end()
            awaitNoFiles()
        }

    @Test
    fun oneCalledOffLeavesNothingEither() =
        runBlocking {
            val body = ArrivingBody().apply { send("half") }
            val holding = launch(Dispatchers.Default) { handover().hold(request(body)) }
            while (files().isEmpty()) yield()
            holding.cancelAndJoin()
            assertTrue(body.isClosed)
            body.end()
            awaitNoFiles()
        }

    @Test
    fun filesGoAfterADayOrWithTheBrowsingData() =
        runBlocking {
            handover().hold(request(TestBody("old")))
            now += ImageHandover.KEPT_MS + 60_000
            handover().hold(request(TestBody("new")))
            handover().tidy()
            assertEquals(listOf("new"), files().map { it.readText() })
            handover().clear()
            assertFalse(directory.exists())
            handover().tidy()
        }

    @Test
    fun memoryKeepsOnlyWhatFits() {
        fun image(size: Long) = PrivateImages.Image("a.png", "image/png", ByteArray(size.toInt()))
        val first = PrivateImages.add(image(PrivateImages.MAX_BYTES / 2))
        val second = PrivateImages.add(image(PrivateImages.MAX_BYTES / 2))
        assertNotNull(PrivateImages.find(first))
        val third = PrivateImages.add(image(1))
        assertNull("the oldest makes room", PrivateImages.find(first))
        assertNotNull(PrivateImages.find(second))
        assertNotNull(PrivateImages.find(third))
    }

    @Test
    fun thePrivateProviderGivesOutThePictureAndNothingElse() =
        runBlocking {
            val provider = Robolectric.buildContentProvider(PrivateImageProvider::class.java).create().get()
            val image = ready(handover().hold(request(TestBody("secret"), isPrivate = true)))
            assertEquals("image/png", provider.getType(image.uri))
            provider.query(image.uri, null, null, null, null)!!.use { row ->
                assertTrue(row.moveToFirst())
                assertEquals("cat.png", row.getString(row.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)))
                assertEquals(6, row.getInt(row.getColumnIndexOrThrow(OpenableColumns.SIZE)))
            }
            assertThrows(SecurityException::class.java) { provider.openFile(image.uri, "rw") }
            val unknown = Uri.parse("content://${image.uri.authority}/other")
            assertNull(provider.getType(unknown))
            assertNull(provider.query(unknown, null, null, null, null))
            assertThrows(java.io.FileNotFoundException::class.java) { provider.openFile(unknown, "r") }
            Unit
        }

    @Test
    fun readsStayWithinThePicture() {
        val file = BytesCallback("picture".toByteArray())
        val read = ByteArray(4)
        assertEquals(7, file.onGetSize())
        assertEquals(4, file.onRead(0, 4, read))
        assertEquals("pict", String(read))
        assertEquals(3, file.onRead(4, 4, read))
        assertEquals("ure", String(read, 0, 3))
        assertEquals(0, file.onRead(7, 4, read))
        assertEquals(0, file.onRead(Long.MAX_VALUE, 4, read))
    }

    // One test only: FileProvider caches its folders for the process, and each Robolectric test has
    // a cache directory of its own.
    @Test
    fun onlyThePicturesDirectoryIsShared() {
        val shared = ImageHandover.sharedAddress(context, File(directory, "1/cat.png"))
        assertEquals("content://${context.packageName}.images/images/1/cat.png", shared.toString())
        for (file in listOf(File(context.cacheDir, "updates/a.apk"), File(context.filesDir, "a"), File("/etc/hosts"))) {
            assertThrows(IllegalArgumentException::class.java) { ImageHandover.sharedAddress(context, file) }
        }
    }

    @Test
    fun noOtherAppReachesEitherProviderUnasked() {
        for (name in listOf("images", "private_images")) {
            val provider = context.packageManager.resolveContentProvider("${context.packageName}.$name", 0)!!
            assertFalse(name, provider.exported)
            assertTrue(name, provider.grantUriPermissions)
        }
    }
}
