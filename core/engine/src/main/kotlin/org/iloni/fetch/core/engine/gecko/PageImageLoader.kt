package org.iloni.fetch.core.engine.gecko

import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.iloni.fetch.core.engine.DownloadRequest
import org.iloni.fetch.core.engine.ImageFormat
import org.iloni.fetch.core.engine.ImageProblem
import org.iloni.fetch.core.engine.LinkKind
import org.iloni.fetch.core.engine.PageImage
import org.iloni.fetch.core.engine.PageImageResult
import org.iloni.fetch.core.engine.downloadRequestOf
import org.iloni.fetch.core.engine.imageFileName
import org.iloni.fetch.core.engine.webSiteOf
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoWebExecutor
import org.mozilla.geckoview.WebRequest
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.URISyntaxException

/** One answer to a request for an image. Whoever gets it closes [body]. */
internal class ImageResponse(
    val statusCode: Int,
    val headers: Map<String, String> = emptyMap(),
    val body: InputStream? = null,
    /** How long a read of [body] may wait from now on. */
    val setReadTimeout: (Long) -> Unit = {},
) {
    fun header(name: String): String? = headers.entries.firstOrNull { it.key.equals(name, true) }?.value

    fun close() {
        try {
            body?.close()
        } catch (_: IOException) {
            // It is abandoned either way.
        }
    }
}

/** What a request for an image may carry. */
internal data class ImageRequest(
    val url: String,
    /** Private browsing's own cookies and cache, or regular browsing's: never the other's. */
    val isPrivate: Boolean,
    /** Whether the site's cookies go with it at all. */
    val withCookies: Boolean,
    /** The address it says it comes from. */
    val referrer: String?,
)

internal fun interface ImageFetcher {
    /** Sends [request] without following redirects. Null when no answer came. Called on the main thread. */
    suspend fun fetch(request: ImageRequest): ImageResponse?
}

/**
 * Fetches the picture of an image held in a page. GeckoView gives out neither the picture it has
 * drawn nor the bytes it came from, so this asks for them again, as the page would, but it is the
 * app's own request, outside the page's limits. So it keeps those that matter:
 *
 * - Only `http(s)`, `data:` and `blob:`, on every redirect `http(s)` alone; nothing unencrypted for an
 *   encrypted page, and nothing on this device or its network for a page from anywhere else.
 * - Cookies only go to the page's own host, or one directly above or below it. Gecko keeps another
 *   site's cookies apart for each site it is embedded in; this request would send the ones it has
 *   from being visited, and tell it who looked at the page.
 * - The referrer is the page's origin, never its address.
 *
 * What arrives counts only once its first bytes are an image's.
 */
internal class PageImageLoader(
    private val fetcher: ImageFetcher,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    suspend fun load(
        image: PageImage,
        isPrivate: Boolean,
    ): PageImageResult =
        if (isDataUri(image.url)) {
            loadInline(image, isPrivate)
        } else {
            withTimeoutOrNull(RESPONSE_TIMEOUT_MS) { request(image, isPrivate) } ?: failed(ImageProblem.Unreachable)
        }

    private suspend fun loadInline(
        image: PageImage,
        isPrivate: Boolean,
    ): PageImageResult {
        if (image.url.length > MAX_DATA_URI_CHARS) return failed(ImageProblem.TooLarge)
        val bytes = withContext(io) { inlineBytes(image.url) } ?: return failed(ImageProblem.NotAnImage)
        return recognized(image.url, image, isPrivate, ImageResponse(200, body = ByteArrayInputStream(bytes)))
    }

    private suspend fun request(
        image: PageImage,
        isPrivate: Boolean,
    ): PageImageResult {
        var url = upgraded(image.url, image.pageUrl)
        repeat(MAX_REDIRECTS + 1) { redirects ->
            val isBlob = url.startsWith("blob:", ignoreCase = true)
            if (if (isBlob) redirects > 0 else !isLoadableImage(url, image.pageUrl)) return failed(ImageProblem.Refused)
            val request =
                ImageRequest(
                    url = url,
                    isPrivate = isPrivate,
                    withCookies = !isBlob && sharesCookies(url, image.pageUrl),
                    referrer = if (isBlob) null else originOf(image.pageUrl),
                )
            val response = fetcher.fetch(request) ?: return failed(ImageProblem.Unreachable)
            val location = response.header("Location")
            if (response.statusCode in 300..399 && location != null) {
                response.close()
                url = resolved(url, location) ?: return failed(ImageProblem.Refused)
            } else if ((isBlob || response.statusCode in 200..299) && response.body != null) {
                // A `blob:` is no HTTP answer: the engine gives it no status.
                return recognized(url, image, isPrivate, response)
            } else {
                response.close()
                return failed(ImageProblem.Refused)
            }
        }
        return failed(ImageProblem.Refused)
    }

    /** [response] as a download of the image it starts as, or what it is instead. */
    private suspend fun recognized(
        url: String,
        image: PageImage,
        isPrivate: Boolean,
        response: ImageResponse,
    ): PageImageResult {
        val body = response.body ?: return failed(ImageProblem.Refused)
        response.setReadTimeout(HEAD_TIMEOUT_MS)
        // Not a child of this coroutine: nothing ends a read that is waiting, so none is waited for.
        val reading = CoroutineScope(io).async { body.readHead(ImageFormat.HEAD_BYTES) }
        val head =
            try {
                reading.await()
            } catch (e: CancellationException) {
                reading.cancel()
                response.close()
                throw e
            } catch (_: IOException) {
                response.close()
                return failed(ImageProblem.Unreachable)
            }
        val format = ImageFormat.of(head)
        if (format == null) {
            response.close()
            return failed(ImageProblem.NotAnImage)
        }
        response.setReadTimeout(READ_TIMEOUT_MS)
        val suggested =
            downloadRequestOf(
                url = url,
                responseHeaders = response.headers,
                pageUrl = image.pageUrl,
                isPrivate = isPrivate,
                body = ReplayedStream(head, body),
            )
        return PageImageResult.Loaded(
            suggested.copy(fileName = imageFileName(suggested.fileName, format), mimeType = format.mimeType),
        )
    }

    private fun failed(problem: ImageProblem) = PageImageResult.Failed(problem)

    private companion object {
        /** From the request to the first bytes of the picture, redirects included. */
        const val RESPONSE_TIMEOUT_MS = 30_000L
        const val HEAD_TIMEOUT_MS = 15_000L
        const val MAX_REDIRECTS = 5

        /** The page and its engine hold such an address whole already; this only bounds the copies. */
        const val MAX_DATA_URI_CHARS = 32 * 1_024 * 1_024
    }
}

/** [ImageFetcher] on Gecko's own network stack: its proxy, DNS, TLS, cookies and `blob:`s. */
internal class GeckoImageFetcher(
    runtime: GeckoRuntime,
) : ImageFetcher {
    private val executor = GeckoWebExecutor(runtime)

    override suspend fun fetch(request: ImageRequest): ImageResponse? =
        try {
            val web =
                WebRequest
                    .Builder(request.url)
                    // Not the newest formats by name: what a site sends then is what most apps can open.
                    .header("Accept", "image/*,*/*;q=0.5")
                    .apply { request.referrer?.let(::referrer) }
                    .build()
            // An answer nobody waits for any more still holds its connection open.
            executor.fetch(web, imageFetchFlags(request)).await { it.body?.close() }?.let { response ->
                ImageResponse(
                    statusCode = response.statusCode,
                    headers = response.headers,
                    body = response.body,
                    setReadTimeout = response::setReadTimeoutMillis,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
}

internal fun imageFetchFlags(request: ImageRequest): Int {
    var flags = GeckoWebExecutor.FETCH_FLAGS_NO_REDIRECTS
    if (!request.withCookies) flags = flags or GeckoWebExecutor.FETCH_FLAGS_ANONYMOUS
    if (request.isPrivate) flags = flags or GeckoWebExecutor.FETCH_FLAGS_PRIVATE
    return flags
}

/** Whether Fetch may ask [imageUrl], the image's or a redirect's, for a picture in [pageUrl]. */
internal fun isLoadableImage(
    imageUrl: String,
    pageUrl: String,
): Boolean {
    if (LinkKind.of(imageUrl) != LinkKind.Web) return false
    val host = Uri.parse(imageUrl).host
    if (host.isNullOrEmpty()) return false
    if (isEncrypted(pageUrl) && !isEncrypted(imageUrl)) return false
    // A page on the network itself, such as a router's or a camera's, may well have others' pictures.
    return !isLocalHost(host) || Uri.parse(pageUrl).host?.let(::isLocalHost) == true
}

/** Gecko loads an encrypted page's unencrypted images over HTTPS, though the page still names `http:`. */
private fun upgraded(
    imageUrl: String,
    pageUrl: String,
): String =
    if (isEncrypted(pageUrl) && imageUrl.startsWith("http://", ignoreCase = true) && Uri.parse(imageUrl).port == -1) {
        "https://" + imageUrl.substring("http://".length)
    } else {
        imageUrl
    }

private fun isEncrypted(url: String): Boolean = url.startsWith("https://", ignoreCase = true)

/**
 * Whether [imageUrl]'s host is [pageUrl]'s, or one directly above or below it (`example.com` and
 * `img.example.com`). Two names below the same one are not enough: telling `example.com` from `co.uk`
 * takes the whole Public Suffix List, which Fetch does not have.
 */
internal fun sharesCookies(
    imageUrl: String,
    pageUrl: String,
): Boolean {
    val image = webSiteOf(imageUrl) ?: return false
    val page = webSiteOf(pageUrl) ?: return false
    if (image == page) return true
    val (parent, child) = if (image.length < page.length) image to page else page to image
    // A name of one label is a top-level domain or a device's; neither is a site with others below it.
    return '.' in parent && child.endsWith(".$parent")
}

/** `https://example.com/` for any address there; null for no web page. */
private fun originOf(pageUrl: String): String? {
    if (LinkKind.of(pageUrl) != LinkKind.Web) return null
    val page = Uri.parse(pageUrl)
    val authority = page.encodedAuthority?.substringAfterLast('@')?.takeIf { it.isNotEmpty() } ?: return null
    return "${page.scheme?.lowercase()}://$authority/"
}

private fun resolved(
    base: String,
    location: String,
): String? =
    try {
        URI(base).resolve(location).toString()
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: URISyntaxException) {
        // An address Java refuses may still lead to one that is whole.
        location.takeIf { LinkKind.of(it) == LinkKind.Web }
    }

/** What a `data:` address holds, base64 or percent-encoded, or null when it is malformed. */
internal fun inlineBytes(uri: String): ByteArray? {
    val comma = uri.indexOf(',')
    if (comma < 0) return null
    val content = uri.substring(comma + 1)
    val isBase64 = uri.substring(0, comma).trimEnd().endsWith(";base64", ignoreCase = true)
    val bytes = percentDecoded(content.substringBefore('#'))
    if (!isBase64) return bytes
    return try {
        Base64.decode(bytes, Base64.DEFAULT)
    } catch (_: IllegalArgumentException) {
        null
    }
}

/** [text] with its `%XX` escapes as bytes. Not as text, which a picture is not. */
private fun percentDecoded(text: String): ByteArray {
    val bytes = text.toByteArray()
    if ('%' !in text) return bytes
    val decoded = ByteArrayOutputStream(bytes.size)
    var index = 0
    while (index < bytes.size) {
        val isEscape = bytes[index] == '%'.code.toByte() && index + 2 < bytes.size
        val high = if (isEscape) Character.digit(bytes[index + 1].toInt(), 16) else -1
        val low = if (isEscape) Character.digit(bytes[index + 2].toInt(), 16) else -1
        if (high >= 0 && low >= 0) {
            decoded.write(high * 16 + low)
            index += 3
        } else {
            decoded.write(bytes[index].toInt())
            index++
        }
    }
    return decoded.toByteArray()
}

/** Up to [limit] bytes from the start of the stream, fewer only when it ends sooner. */
private fun InputStream.readHead(limit: Int): ByteArray {
    val head = ByteArray(limit)
    var size = 0
    while (size < limit) {
        val count = read(head, size, limit - size)
        if (count < 0) break
        size += count
    }
    return head.copyOf(size)
}

/** [rest] with the [head] already read from it back in front. */
private class ReplayedStream(
    head: ByteArray,
    private val rest: InputStream,
) : InputStream() {
    private val head = ByteArrayInputStream(head)

    // The engine's own single-byte read does not return a byte.
    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
    }

    override fun read(
        block: ByteArray,
        offset: Int,
        length: Int,
    ): Int = if (head.available() > 0) head.read(block, offset, length) else rest.read(block, offset, length)

    override fun close() = rest.close()
}
