package org.iloni.fetch.core.engine

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * A response the engine will not show as a page, which the user can save instead (spec:
 * Downloads). The engine has not saved anything: the app hands [url] to Android's
 * `DownloadManager`, which fetches it again, so [requestHeaders] carries what the engine
 * would have sent that the fetch can reuse.
 */
data class DownloadRequest(
    /** The address to fetch. Only `http` and `https` can be handed to `DownloadManager`. */
    val url: String,
    /** The name the site suggested, or one taken from [url]; not yet safe as a file name. */
    val fileName: String,
    /** The response's type without parameters, lower case; [DEFAULT_MIME_TYPE] when unknown. */
    val mimeType: String,
    /** The response's size in bytes, or [UNKNOWN_LENGTH]. */
    val contentLength: Long = UNKNOWN_LENGTH,
    /**
     * Headers for the fetch: the engine's `User-Agent`, and for a regular tab the page's
     * origin as `Referer`. The engine shares no cookies, so a download that needs a signed-in
     * session may be refused by its site.
     */
    val requestHeaders: Map<String, String> = emptyMap(),
    /** Started from a private tab: nothing about it may be written down by Fetch. */
    val isPrivate: Boolean = false,
    /** The page already asked the user (the PDF viewer's save button), so Fetch need not. */
    val skipConfirmation: Boolean = false,
) {
    /** Whether `DownloadManager` can fetch it; `blob:` and `data:` downloads it cannot. */
    val isFetchable: Boolean get() = LinkKind.of(url) == LinkKind.Web

    companion object {
        const val UNKNOWN_LENGTH = -1L
        const val DEFAULT_MIME_TYPE = "application/octet-stream"
        const val FALLBACK_FILE_NAME = "download"
    }
}

/**
 * Builds a [DownloadRequest] from a response's address and headers. [responseHeaders] are
 * matched without regard to case. [pageUrl] is the page the download started from: its
 * origin is sent as `Referer` (the engine's default referrer policy), except from a private
 * tab, whose request headers `DownloadManager` would keep, or when it would leak an `https`
 * page to an `http` address.
 */
fun downloadRequestOf(
    url: String,
    responseHeaders: Map<String, String>,
    pageUrl: String?,
    userAgent: String?,
    isPrivate: Boolean,
    skipConfirmation: Boolean = false,
): DownloadRequest {
    val headers = responseHeaders.mapKeys { it.key.lowercase(Locale.ROOT) }
    val requestHeaders = buildMap {
        userAgent?.takeIf { it.isNotBlank() }?.let { put("User-Agent", it) }
        if (!isPrivate) refererFor(pageUrl, url)?.let { put("Referer", it) }
    }
    return DownloadRequest(
        url = url,
        fileName = downloadFileName(headers["content-disposition"], url),
        mimeType = mimeTypeOf(headers["content-type"]),
        contentLength = headers["content-length"]?.trim()?.toLongOrNull()?.takeIf { it >= 0 }
            ?: DownloadRequest.UNKNOWN_LENGTH,
        requestHeaders = requestHeaders,
        isPrivate = isPrivate,
        skipConfirmation = skipConfirmation,
    )
}

/**
 * The file name a response suggests: `Content-Disposition`'s `filename*` (RFC 6266 and 5987),
 * then its `filename`, then the last segment of [url]'s path, then
 * [DownloadRequest.FALLBACK_FILE_NAME]. The result is not sanitized: it may hold path
 * separators or characters a file system refuses.
 */
fun downloadFileName(
    contentDisposition: String?,
    url: String,
): String {
    val parameters = contentDisposition?.let(::dispositionParameters).orEmpty()
    return parameters["filename*"]?.let(::decodeExtendedValue)?.takeIf { it.isNotBlank() }
        ?: parameters["filename"]?.takeIf { it.isNotBlank() }
        ?: fileNameFromUrl(url)
        ?: DownloadRequest.FALLBACK_FILE_NAME
}

/** `Content-Type` without its parameters, in lower case, or the generic binary type. */
fun mimeTypeOf(contentType: String?): String =
    contentType
        ?.substringBefore(';')
        ?.trim()
        ?.lowercase(Locale.ROOT)
        ?.takeIf { it.isNotEmpty() && '/' in it }
        ?: DownloadRequest.DEFAULT_MIME_TYPE

/**
 * The `Referer` for fetching [target] from [pageUrl]: the page's origin, as the default
 * `strict-origin-when-cross-origin` policy sends across sites, or null for a page that is not
 * on the web or an `https` page fetching over `http`.
 */
internal fun refererFor(
    pageUrl: String?,
    target: String,
): String? {
    if (pageUrl == null || LinkKind.of(pageUrl) != LinkKind.Web) return null
    val page = runCatching { URI(pageUrl) }.getOrNull() ?: return null
    val scheme = page.scheme?.lowercase(Locale.ROOT) ?: return null
    val host = page.host ?: return null
    if (scheme == "https" && target.startsWith("http:", ignoreCase = true)) return null
    val port = if (page.port == -1) "" else ":${page.port}"
    return "$scheme://$host$port/"
}

/** Splits a `Content-Disposition` value into its parameters, names in lower case. */
private fun dispositionParameters(value: String): Map<String, String> {
    val result = mutableMapOf<String, String>()
    var index = value.indexOf(';')
    if (index < 0) return result
    index++
    while (index < value.length) {
        while (index < value.length && (value[index] == ' ' || value[index] == '\t' || value[index] == ';')) index++
        val nameEnd = value.indexOfAny(charArrayOf('=', ';'), index).let { if (it < 0) value.length else it }
        val name = value.substring(index, nameEnd).trim().lowercase(Locale.ROOT)
        if (nameEnd >= value.length || value[nameEnd] == ';') {
            index = nameEnd + 1
            continue
        }
        index = nameEnd + 1
        while (index < value.length && value[index] == ' ') index++
        val parameterValue: String
        if (index < value.length && value[index] == '"') {
            val quoted = StringBuilder()
            index++
            while (index < value.length && value[index] != '"') {
                if (value[index] == '\\' && index + 1 < value.length) index++
                quoted.append(value[index])
                index++
            }
            index++
            parameterValue = quoted.toString()
        } else {
            val end = value.indexOf(';', index).let { if (it < 0) value.length else it }
            parameterValue = value.substring(index, end).trim()
            index = end
        }
        if (name.isNotEmpty() && name !in result) result[name] = parameterValue
    }
    return result
}

/** An RFC 5987 `charset'language'percent-encoded` value, or null if it cannot be read. */
private fun decodeExtendedValue(value: String): String? {
    val parts = value.split('\'', limit = 3)
    if (parts.size != 3) return null
    val charset =
        runCatching { Charset.forName(parts[0].trim()) }.getOrNull()
            ?: return null
    return percentDecode(parts[2], charset)
}

private fun fileNameFromUrl(url: String): String? {
    if (LinkKind.of(url) != LinkKind.Web) return null
    val path = runCatching { URI(url).rawPath }.getOrNull() ?: return null
    val segment = path.substringAfterLast('/')
    return percentDecode(segment, StandardCharsets.UTF_8)?.takeIf { it.isNotBlank() }
}

/** Decodes `%XX` escapes only; a `+` stays a plus, as it does in a path. */
private fun percentDecode(
    value: String,
    charset: Charset,
): String? = runCatching { URLDecoder.decode(value.replace("+", "%2B"), charset) }.getOrNull()
