package org.iloni.fetch.core.engine.gecko

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.iloni.fetch.core.engine.EngineFavicon
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoWebExecutor
import org.mozilla.geckoview.WebRequest
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URI
import java.net.URISyntaxException
import kotlin.math.roundToInt

/** One answer to a request for an icon: its bytes, or where it moved to. */
internal class IconResponse(
    val body: ByteArray? = null,
    val redirect: String? = null,
)

internal fun interface IconFetcher {
    /** Requests [url] without following redirects. Null when it failed. Called on the main thread. */
    suspend fun fetch(
        url: String,
        isPrivate: Boolean,
    ): IconResponse?
}

/**
 * Loads a page's icon from the addresses [iconChoices] picked: the first that answers with an
 * image. Each redirect is held to the same rules as the address the page gave
 * ([isLoadableIcon]). Decoding stays off the main thread, and an SVG is drawn by [svgDrawer].
 */
internal class PageIconLoader(
    private val fetcher: IconFetcher,
    private val svgDrawer: SvgIconDrawer,
    private val worker: CoroutineDispatcher = Dispatchers.Default,
) {
    suspend fun load(
        pageUrl: String,
        choices: List<IconChoice>,
        isPrivate: Boolean,
    ): Bitmap? =
        choices.firstNotNullOfOrNull { choice ->
            val file = withTimeoutOrNull(TIMEOUT_MS) { bytesOf(choice.url, pageUrl, isPrivate) }
            val image = if (file != null && choice.isSvg) svgDrawer.draw(file, isPrivate) else file
            if (image == null) null else withContext(worker) { decodeIcon(image) }
        }

    private suspend fun bytesOf(
        url: String,
        pageUrl: String,
        isPrivate: Boolean,
    ): ByteArray? {
        if (isDataUri(url)) return withContext(worker) { dataUriBytes(url) }
        var next = url
        repeat(MAX_REDIRECTS + 1) {
            if (isDataUri(next) || !isLoadableIcon(next, pageUrl)) return null
            val response = fetcher.fetch(next, isPrivate) ?: return null
            next = response.redirect?.let { resolve(next, it) } ?: return response.body
        }
        return null
    }

    private fun resolve(
        base: String,
        location: String,
    ): String? =
        try {
            URI(base).resolve(location).toString()
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: URISyntaxException) {
            null
        }

    private companion object {
        const val TIMEOUT_MS = 15_000L
        const val MAX_REDIRECTS = 3
    }
}

/**
 * What looking up [choices] gave at [at]: an icon a site's pages share, or null for none, which
 * is worth asking again after a while, since the network may have been what failed.
 */
internal class IconLookup(
    private val choices: List<IconChoice>,
    val icon: Bitmap?,
    private val at: Long,
) {
    /** Whether this still answers for [choices] at [now], without another request. */
    fun answers(
        choices: List<IconChoice>,
        now: Long,
    ): Boolean = choices == this.choices && (icon != null || now - at < RETRY_AFTER_MS)

    private companion object {
        const val RETRY_AFTER_MS = 60_000L
    }
}

/**
 * [IconFetcher] on Gecko's own network stack, so an icon goes out as the page's requests do
 * (same proxy, DNS and TLS), without cookies either way. A private tab's goes through the
 * private browsing context, whose cache is in memory and ends with it.
 */
internal class GeckoIconFetcher(
    runtime: GeckoRuntime,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : IconFetcher {
    private val executor = GeckoWebExecutor(runtime)

    override suspend fun fetch(
        url: String,
        isPrivate: Boolean,
    ): IconResponse? =
        try {
            val request = WebRequest.Builder(url).header("Accept", "image/*").build()
            // The body has to be closed whatever the answer, or its connection stays open: also
            // when it comes after the page has moved on and nobody waits for it.
            val response = executor.fetch(request, iconFetchFlags(isPrivate)).await { it.body?.close() }
            response?.body.use { body ->
                val location =
                    response
                        ?.headers
                        ?.entries
                        ?.firstOrNull { it.key.equals("Location", true) }
                        ?.value
                when {
                    response == null -> null
                    response.statusCode in 300..399 && location != null -> IconResponse(redirect = location)
                    response.statusCode !in 200..299 || body == null -> null
                    else -> withContext(io) { IconResponse(body = body.readAtMost(MAX_ICON_BYTES)) }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Offline, blocked, not found: the tab keeps its monogram.
            null
        }
}

internal fun iconFetchFlags(isPrivate: Boolean): Int {
    val flags = GeckoWebExecutor.FETCH_FLAGS_ANONYMOUS or GeckoWebExecutor.FETCH_FLAGS_NO_REDIRECTS
    return if (isPrivate) flags or GeckoWebExecutor.FETCH_FLAGS_PRIVATE else flags
}

/** Everything in the stream, or null when it is longer than [limit]: no icon is that big. */
internal fun InputStream.readAtMost(limit: Int): ByteArray? {
    val read = ByteArrayOutputStream()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        val count = read(buffer)
        if (count < 0) return read.toByteArray()
        if (read.size() + count > limit) return null
        read.write(buffer, 0, count)
    }
}

/**
 * The image in a `data:` address, in base64 or, as SVGs often are, in percent-encoded text. What follows a `#`
 * is no part of it, as in any address.
 */
internal fun dataUriBytes(uri: String): ByteArray? {
    val comma = uri.indexOf(',')
    if (comma < 0) return null
    val data = percentDecoded(uri.substring(comma + 1).substringBefore('#'))
    if (!uri.substring(0, comma).endsWith(";base64", ignoreCase = true)) return data
    return try {
        Base64.decode(data, Base64.DEFAULT)
    } catch (_: IllegalArgumentException) {
        null
    }
}

/** As browsers do, and unlike [android.net.Uri.decode]: a `%` that begins no escape, as in `width='100%'`, stays. */
private fun percentDecoded(text: String): ByteArray {
    val source = text.toByteArray()
    val decoded = ByteArrayOutputStream(source.size)
    var at = 0
    while (at < source.size) {
        val high = if (source[at] == '%'.code.toByte()) source.hexDigit(at + 1) else -1
        val low = if (high >= 0) source.hexDigit(at + 2) else -1
        if (low >= 0) {
            decoded.write(high * HEX + low)
            at += 3
        } else {
            decoded.write(source[at].toInt())
            at++
        }
    }
    return decoded.toByteArray()
}

private fun ByteArray.hexDigit(at: Int): Int = getOrNull(at)?.let { Character.digit(it.toInt(), HEX) } ?: -1

/**
 * [bytes] as an icon at most [EngineFavicon.MAX_SIZE_PX] on its longer side, or null when it is
 * not an image, is absurdly large, or shows nothing (a tracking pixel, a blank placeholder).
 */
internal fun decodeIcon(bytes: ByteArray): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val longer = maxOf(bounds.outWidth, bounds.outHeight)
    if (minOf(bounds.outWidth, bounds.outHeight) < MIN_ICON_PX || longer > MAX_SOURCE_PX) return null
    val max = EngineFavicon.MAX_SIZE_PX
    val options =
        BitmapFactory.Options().apply {
            // Halved while it stays larger than needed; the last step is a smooth scale.
            while (longer / (inSampleSize.coerceAtLeast(1) * 2) >= max) {
                inSampleSize = inSampleSize.coerceAtLeast(1) * 2
            }
        }
    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
    val scale = max / maxOf(decoded.width, decoded.height).toFloat()
    val icon =
        if (scale >= 1f) {
            decoded
        } else {
            Bitmap.createScaledBitmap(
                decoded,
                (decoded.width * scale).roundToInt().coerceAtLeast(1),
                (decoded.height * scale).roundToInt().coerceAtLeast(1),
                true,
            )
        }
    return icon.takeUnless { it.isClear() }
}

private fun Bitmap.isClear(): Boolean {
    if (!hasAlpha()) return false
    val pixels = IntArray(width * height)
    getPixels(pixels, 0, width, 0, 0, width, height)
    return pixels.all { it ushr 24 == 0 }
}

internal const val MAX_ICON_BYTES = 1_024 * 1_024
private const val HEX = 16
private const val MIN_ICON_PX = 8
private const val MAX_SOURCE_PX = 4_096
