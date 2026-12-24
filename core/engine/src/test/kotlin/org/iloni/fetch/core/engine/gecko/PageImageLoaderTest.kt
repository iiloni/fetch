package org.iloni.fetch.core.engine.gecko

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.engine.ImageProblem
import org.iloni.fetch.core.engine.PageImage
import org.iloni.fetch.core.engine.PageImageResult
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.GeckoWebExecutor
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream

@RunWith(AndroidJUnit4::class)
class PageImageLoaderTest {
    private val answers = mutableMapOf<String, ImageResponse>()
    private val requests = mutableListOf<ImageRequest>()
    private val loader =
        PageImageLoader(
            fetcher = { request ->
                requests += request
                answers[request.url]
            },
            io = Dispatchers.Unconfined,
        )

    private class Body(
        content: ByteArray,
    ) : ByteArrayInputStream(content) {
        var isClosed = false

        override fun close() {
            isClosed = true
        }
    }

    private fun answer(
        url: String,
        content: ByteArray = PNG,
        status: Int = 200,
        headers: Map<String, String> = emptyMap(),
    ): Body = Body(content).also { answers[url] = ImageResponse(status, headers, it) }

    private fun redirect(
        from: String,
        to: String,
    ): Body = answer(from, status = 302, headers = mapOf("location" to to))

    private suspend fun load(
        url: String,
        page: String = PAGE,
        isPrivate: Boolean = false,
    ) = loader.load(PageImage(url, pageUrl = page), isPrivate)

    private fun problem(result: PageImageResult) = (result as PageImageResult.Failed).problem

    @Test
    fun thePictureArrivesWholeNamedAndTypedByItsBytes() =
        runTest {
            val picture = PNG + ByteArray(5_000) { it.toByte() }
            answer(
                "https://example.com/cat.jpg",
                picture,
                headers = mapOf("Content-Type" to "text/html", "Content-Length" to "${picture.size}"),
            )
            val request = (load("https://example.com/cat.jpg") as PageImageResult.Loaded).request
            assertArrayEquals(picture, request.body!!.readBlocks())
            assertEquals("cat.png", request.fileName)
            assertEquals("image/png", request.mimeType)
            assertEquals(picture.size.toLong(), request.contentLength)
            assertEquals(PAGE, request.pageUrl)
            assertFalse(request.isPrivate)
            assertFalse("the user is asked as for any download", request.skipConfirmation)
        }

    @Test
    fun aPrivateTabsRequestsAreAllPrivateAndARegularOnesNever() =
        runTest {
            redirect("https://example.com/a", "/b.png")
            for (isPrivate in listOf(true, false)) {
                answer("https://example.com/b.png")
                requests.clear()
                val request = (load("https://example.com/a", isPrivate = isPrivate) as PageImageResult.Loaded).request
                assertEquals(isPrivate, request.isPrivate)
                assertEquals(listOf(isPrivate, isPrivate), requests.map { it.isPrivate })
            }
        }

    @Test
    fun cookiesOnlyGoWhereThePageIs() =
        runTest {
            val sites =
                mapOf(
                    "https://example.com/a.png" to true,
                    "https://www.example.com/a.png" to true,
                    "https://img.example.com/a.png" to true,
                    "https://cdn.test/a.png" to false,
                    "https://notexample.com/a.png" to false,
                    "https://com/a.png" to false,
                )
            for ((url, withCookies) in sites) assertEquals(url, withCookies, sharesCookies(url, PAGE))
            assertTrue(sharesCookies("https://example.com/a.png", "https://shop.example.com/"))
            assertFalse("siblings may be strangers", sharesCookies("https://a.co.uk/1.png", "https://b.co.uk/"))
            assertFalse(sharesCookies("https://example.com/a.png", ""))

            redirect("https://example.com/a", "https://cdn.test/a.png")
            answer("https://cdn.test/a.png")
            load("https://example.com/a")
            assertEquals("a redirect leaves them behind", listOf(true, false), requests.map { it.withCookies })
        }

    @Test
    fun theFlagsSayWhatTheRequestMayCarry() {
        fun flags(
            isPrivate: Boolean,
            withCookies: Boolean,
        ) = imageFetchFlags(ImageRequest("https://example.com/", isPrivate, withCookies, referrer = null))
        val always = GeckoWebExecutor.FETCH_FLAGS_NO_REDIRECTS
        assertEquals(always, flags(isPrivate = false, withCookies = true))
        assertEquals(always or GeckoWebExecutor.FETCH_FLAGS_ANONYMOUS, flags(isPrivate = false, withCookies = false))
        assertEquals(always or GeckoWebExecutor.FETCH_FLAGS_PRIVATE, flags(isPrivate = true, withCookies = true))
        assertEquals(
            always or GeckoWebExecutor.FETCH_FLAGS_PRIVATE or GeckoWebExecutor.FETCH_FLAGS_ANONYMOUS,
            flags(isPrivate = true, withCookies = false),
        )
    }

    @Test
    fun theSiteIsToldThePagesOriginAndNoMore() =
        runTest {
            answer("https://cdn.test/a.png")
            load("https://cdn.test/a.png", page = "https://me:secret@example.com:8443/inbox?q=private#x")
            assertEquals("https://example.com:8443/", requests.single().referrer)
        }

    @Test
    fun aRedirectCannotLeaveTheWebOrReachTheUsersNetwork() =
        runTest {
            for (target in listOf(
                "file:///data/data/org.iloni.fetch/files/a",
                "content://media/1",
                "moz-extension://1/a.png",
                "data:image/png;base64,AAAA",
                "blob:https://example.com/1",
                "javascript:1",
                "http://cdn.test/a.png",
                "https://192.168.1.1/a.png",
                "https://localhost/a.png",
                "https://[::1]/a.png",
            )) {
                requests.clear()
                val first = redirect("https://cdn.test/a", target)
                assertEquals(target, ImageProblem.Refused, problem(load("https://cdn.test/a")))
                assertEquals("$target is never asked", 1, requests.size)
                assertTrue(first.isClosed)
            }
        }

    @Test
    fun aPageOnTheUsersNetworkMayHaveItsNeighborsPictures() {
        assertTrue(isLoadableImage("http://192.168.1.2/a.png", "http://192.168.1.1/"))
        assertTrue(isLoadableImage("http://localhost:8080/a.png", "http://localhost:8080/"))
        assertFalse(isLoadableImage("http://192.168.1.2/a.png", "http://example.com/"))
    }

    @Test
    fun endlessRedirectsEnd() =
        runTest {
            redirect("https://cdn.test/a", "https://cdn.test/a")
            assertEquals(ImageProblem.Refused, problem(load("https://cdn.test/a")))
            assertTrue(requests.size < 10)
        }

    @Test
    fun anEncryptedPagesImagesAreAskedForEncrypted() =
        runTest {
            answer("https://cdn.test/a.png")
            assertTrue(load("http://cdn.test/a.png") is PageImageResult.Loaded)
            assertEquals("https://cdn.test/a.png", requests.single().url)
            assertEquals(ImageProblem.Refused, problem(load("http://cdn.test:8080/a.png")))
        }

    @Test
    fun whatIsNoImageIsLetGo() =
        runTest {
            val page = answer("https://example.com/a.png", "<!doctype html><title>Sign in</title>".toByteArray())
            assertEquals(ImageProblem.NotAnImage, problem(load("https://example.com/a.png")))
            assertTrue(page.isClosed)

            val missing = answer("https://example.com/b.png", status = 403)
            assertEquals(ImageProblem.Refused, problem(load("https://example.com/b.png")))
            assertTrue(missing.isClosed)

            assertEquals("no answer", ImageProblem.Unreachable, problem(load("https://example.com/c.png")))

            answers["https://example.com/d.png"] =
                ImageResponse(
                    200,
                    body =
                        object : InputStream() {
                            override fun read(): Int = throw IOException("Unknown error")
                        },
                )
            assertEquals(ImageProblem.Unreachable, problem(load("https://example.com/d.png")))
        }

    @Test
    fun aSilentSiteIsGivenUpOn() =
        runTest {
            val silent = PageImageLoader(fetcher = { awaitCancellation() }, io = Dispatchers.Unconfined)
            val result = silent.load(PageImage("https://example.com/a.png", pageUrl = PAGE), isPrivate = false)
            assertEquals(ImageProblem.Unreachable, problem(result))
        }

    @Test
    fun aBlobGoesWithoutCookiesOrReferrer() =
        runTest {
            // As the engine answers for one.
            answer("blob:https://example.com/1", status = 0)
            val request = (load("blob:https://example.com/1") as PageImageResult.Loaded).request
            assertEquals("image.png", request.fileName)
            assertEquals(ImageRequest("blob:https://example.com/1", false, false, null), requests.single())
        }

    @Test
    fun anInlineImageIsReadWithoutARequest() =
        runTest {
            val base64 = android.util.Base64.encodeToString(PNG, android.util.Base64.NO_WRAP)
            val image = (load("data:;base64,$base64", isPrivate = true) as PageImageResult.Loaded).request
            assertArrayEquals(PNG, image.body!!.readBlocks())
            assertEquals("image.png", image.fileName)
            assertTrue(image.isPrivate)

            val drawing = (load("data:image/svg+xml,%3Csvg%20a='%23'/>") as PageImageResult.Loaded).request
            assertEquals("<svg a='#'/>", String(drawing.body!!.readBlocks()))
            assertEquals("image.svg", drawing.fileName)

            assertEquals(ImageProblem.NotAnImage, problem(load("data:image/png,hello")))
            assertEquals(ImageProblem.NotAnImage, problem(load("data:image/png")))
            assertTrue(requests.isEmpty())
            assertNull(inlineStream("data:nothing"))
            assertEquals("no base64", ImageProblem.NotAnImage, problem(load("data:image/png;base64,=AAA")))
        }

    @Test
    fun anInlineImageIsReadHoweverItIsWritten() {
        val picture = ByteArray(200_001) { (it * 31).toByte() }
        val base64 = android.util.Base64.encodeToString(picture, android.util.Base64.NO_WRAP)
        for (uri in listOf(
            "data:image/png;base64,$base64",
            "data:image/png; BASE64 ,$base64",
            // Lines that end anywhere but between groups of four, no padding, and escapes across blocks.
            "data:image/png;base64," + base64.trimEnd('=').chunked(77).joinToString("%0A"),
            "data:image/png;base64,$base64#fragment",
            "data:image/png," + picture.joinToString("") { "%%%02x".format(it) },
        )) {
            assertArrayEquals(uri.take(40), picture, inlineStream(uri)!!.readBlocks())
        }
        val text = "a\uD83D\uDE00%25é".repeat(20_000)
        assertEquals(text.replace("%25", "%"), String(inlineStream("data:,$text")!!.readBlocks()))
    }

    @Test
    fun aRedirectLeadsWhereABrowserWouldGo() {
        val base = "https://a.example/img/cat.php?x=1#y"
        val targets =
            mapOf(
                "?v=2" to "https://a.example/img/cat.php?v=2",
                "b.png" to "https://a.example/img/b.png",
                "/b.png?c" to "https://a.example/b.png?c",
                "//cdn.test/b.png" to "https://cdn.test/b.png",
                "https://cdn.test/a|b c.png" to "https://cdn.test/a%7Cb%20c.png",
                "/50%.png" to "https://a.example/50%25.png",
                "/50%25.png" to "https://a.example/50%25.png",
            )
        for ((location, url) in targets) assertEquals(location, url, resolved(base, location))
        assertEquals("https://a.example/img/b.png?q=a%7Cb", resolved("$base|", "b.png?q=a|b"))
        assertEquals("https://a.example/b.png", resolved("https://a.example", "b.png"))
        assertEquals("https://a.example/?v=2", resolved("https://a.example", "?v=2"))
        // The engine drops a tab or a line break, so neither may hide a host from the check.
        for (location in listOf("https://local\thost/a.png", "https://local\nhost/a.png")) {
            assertNull(resolved(base, location))
        }
        for (location in listOf("https:\\\\localhost\\a.png", "https:/localhost/a.png", "https:localhost/a.png")) {
            assertFalse(location, resolved(base, location)?.let { isLoadableImage(it, PAGE) } == true)
        }
    }

    /** As the engine's stream has to be read. */
    private fun InputStream.readBlocks(): ByteArray {
        val block = ByteArray(700)
        var all = ByteArray(0)
        while (true) {
            val count = read(block, 0, block.size)
            if (count < 0) return all
            all += block.copyOf(count)
        }
    }

    private companion object {
        const val PAGE = "https://example.com/"
        val PNG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3)
    }
}
