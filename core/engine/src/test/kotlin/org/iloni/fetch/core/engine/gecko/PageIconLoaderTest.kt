package org.iloni.fetch.core.engine.gecko

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Looper
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.engine.EngineFavicon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoWebExecutor
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream

private const val PAGE = "https://example.com/"

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PageIconLoaderTest {
    private val answers = mutableMapOf<String, IconResponse>()
    private val requests = mutableListOf<Pair<String, Boolean>>()

    private fun TestScope.loader() =
        PageIconLoader(
            fetcher = { url, isPrivate ->
                requests += url to isPrivate
                answers[url]
            },
            worker = StandardTestDispatcher(testScheduler),
        )

    private fun png(
        width: Int = 32,
        height: Int = width,
        color: Int = Color.RED,
    ): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    @Test
    fun theFirstAddressWithAnImageWins() =
        runTest {
            answers["https://example.com/broken.png"] = IconResponse(body = "<html>".toByteArray())
            answers["https://example.com/favicon.ico"] = IconResponse(body = png(48))
            val icon =
                loader().load(
                    PAGE,
                    listOf(
                        "https://example.com/missing.png",
                        "https://example.com/broken.png",
                        "https://example.com/favicon.ico",
                    ),
                    isPrivate = false,
                )
            assertEquals(48, icon?.width)
            assertEquals(3, requests.size)
        }

    @Test
    fun aPrivateTabsRequestsAreAllPrivate() =
        runTest {
            answers["https://example.com/a.png"] = IconResponse(redirect = "/b.png")
            answers["https://example.com/b.png"] = IconResponse(body = png())
            assertNotNull(loader().load(PAGE, listOf("https://example.com/a.png"), isPrivate = true))
            assertEquals(
                listOf("https://example.com/a.png" to true, "https://example.com/b.png" to true),
                requests,
            )
        }

    @Test
    fun requestsCarryNoCookiesAndFollowNoRedirectsThemselves() {
        for (isPrivate in listOf(true, false)) {
            val flags = iconFetchFlags(isPrivate)
            assertEquals(GeckoWebExecutor.FETCH_FLAGS_ANONYMOUS, flags and GeckoWebExecutor.FETCH_FLAGS_ANONYMOUS)
            assertEquals(GeckoWebExecutor.FETCH_FLAGS_NO_REDIRECTS, flags and GeckoWebExecutor.FETCH_FLAGS_NO_REDIRECTS)
            assertEquals(isPrivate, flags and GeckoWebExecutor.FETCH_FLAGS_PRIVATE != 0)
        }
    }

    @Test
    fun aRedirectIsHeldToTheSameRules() =
        runTest {
            for (target in listOf(
                "http://example.com/a.png",
                "https://192.168.1.1/a.png",
                "https://0300.0250.1.1/a.png",
                "https://%31%32%37.0.0.1/a.png",
                "https://\u2460\u2461\u2466.0.0.1/a.png",
                "https://router.lan/a.png",
                "file:///etc/hosts",
            )) {
                requests.clear()
                answers["https://example.com/a.png"] = IconResponse(redirect = target)
                answers[target] = IconResponse(body = png())
                assertNull(target, loader().load(PAGE, listOf("https://example.com/a.png"), isPrivate = false))
                assertEquals(target, 1, requests.size)
            }
        }

    @Test
    fun aRedirectLoopEnds() =
        runTest {
            answers["https://example.com/a.png"] = IconResponse(redirect = "https://example.com/a.png")
            assertNull(loader().load(PAGE, listOf("https://example.com/a.png"), isPrivate = false))
            assertEquals(4, requests.size)
        }

    @Test
    fun anInlineIconNeedsNoRequest() =
        runTest {
            val uri = "data:image/png;base64," + Base64.encodeToString(png(), Base64.NO_WRAP)
            assertEquals(32, loader().load(PAGE, listOf(uri), isPrivate = false)?.width)
            assertEquals(0, requests.size)
            assertNull(dataUriBytes("data:image/png,plain"))
            assertNull("cut short", dataUriBytes("data:image/png;base64,A"))
        }

    @Test
    fun iconsAreScaledDownToTheSizeShownKeepingTheirShape() {
        val icon = decodeIcon(png(512, 256))!!
        assertEquals(EngineFavicon.MAX_SIZE_PX, icon.width)
        assertEquals(EngineFavicon.MAX_SIZE_PX / 2, icon.height)
        assertEquals("a small icon is not blown up", 16, decodeIcon(png(16))?.width)
    }

    @Test
    fun whatShowsNothingIsNoIcon() {
        assertNull("a tracking pixel", decodeIcon(png(1)))
        assertNull("a blank placeholder", decodeIcon(png(32, color = Color.TRANSPARENT)))
        assertNull(decodeIcon("not an image".toByteArray()))
        assertNull(decodeIcon(ByteArray(0)))
    }

    @Test
    fun aSitesIconIsAskedForOnceButAFailureIsTriedAgain() {
        val choices = listOf("https://example.com/a.png")
        val found = IconLookup(choices, decodeIcon(png()), at = 1_000)
        assertTrue(found.answers(choices, now = 10_000_000))
        assertFalse(found.answers(listOf("https://example.com/b.png"), now = 1_000))
        val failed = IconLookup(choices, icon = null, at = 1_000)
        assertTrue("not for every page while a site has none", failed.answers(choices, now = 30_000))
        assertFalse(failed.answers(choices, now = 62_000))
    }

    @Test
    fun anAnswerNobodyWaitsForAnyMoreIsStillClosed() =
        runTest {
            val closed = mutableListOf<String>()
            val abandoned = GeckoResult<String>()
            val waiting = launch(UnconfinedTestDispatcher(testScheduler)) { abandoned.await { closed += it } }
            waiting.cancelAndJoin()
            abandoned.complete("late")
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(listOf("late"), closed)

            val claimed = GeckoResult<String>()
            var answer: String? = null
            val reading = launch(UnconfinedTestDispatcher(testScheduler)) { answer = claimed.await { closed += it } }
            claimed.complete("in time")
            shadowOf(Looper.getMainLooper()).idle()
            reading.join()
            assertEquals("in time", answer)
            assertEquals("the one waiting closes it", listOf("late"), closed)
        }

    @Test
    fun aBodyPastTheLimitIsRefused() {
        assertEquals(10, ByteArray(10).inputStream().readAtMost(10)?.size)
        assertNull(ByteArray(11).inputStream().readAtMost(10))
    }
}
