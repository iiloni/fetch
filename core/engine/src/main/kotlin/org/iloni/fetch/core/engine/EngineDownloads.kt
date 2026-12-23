package org.iloni.fetch.core.engine

import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * A response the engine will not show as a page, which the user can save instead (spec:
 * Downloads). The engine has not saved anything: [body] is its own copy of the response, still
 * arriving, so what the page was sent is what is saved, whatever cookies, form or `blob:` it
 * came from, and nothing is fetched twice.
 *
 * Whoever holds the request owns [body]: save it, or [close] the request. The engine keeps the
 * connection open until one of the two happens.
 */
data class DownloadRequest(
    /** The response's address: `http`, `https`, `blob:` or `data:` (which holds the whole file). */
    val url: String,
    /** The name the site suggested, or one taken from [url]; not yet safe as a file name. */
    val fileName: String,
    /** The response's type without parameters, lower case; [DEFAULT_MIME_TYPE] when unknown. */
    val mimeType: String,
    /**
     * The size in bytes the site announced for what [body] gives, or [UNKNOWN_LENGTH]. Fewer bytes
     * mean the response was cut off; more, that the site announced too little.
     */
    val contentLength: Long = UNKNOWN_LENGTH,
    /** The page the download started from, if any. */
    val pageUrl: String? = null,
    /** Started from a private tab: nothing about it may be written down by Fetch. */
    val isPrivate: Boolean = false,
    /** The page already asked the user (the PDF viewer's save button), so Fetch need not. */
    val skipConfirmation: Boolean = false,
    /**
     * The response's bytes, to be read once and off the main thread; null when the engine has
     * none to give. Read it in blocks: the engine's single-byte `read()` does not return bytes.
     */
    val body: InputStream? = null,
) : Closeable {
    /**
     * The host the file comes from: the address's own, the one that made a `blob:`, or for an
     * address without one (`data:`, a sandboxed page's `blob:`) the page's. Null if none has any.
     */
    val sourceHost: String?
        get() {
            val source = if (url.startsWith(BLOB_SCHEME, ignoreCase = true)) url.substring(BLOB_SCHEME.length) else url
            return hostOf(source) ?: pageUrl?.takeUnless { LinkKind.of(source) == LinkKind.Web }?.let(::hostOf)
        }

    /** Lets go of [body], read or not. Safe to call from any thread, and more than once. */
    override fun close() {
        try {
            body?.close()
        } catch (_: Exception) {
            // The stream is abandoned either way.
        }
    }

    companion object {
        const val UNKNOWN_LENGTH = -1L
        const val DEFAULT_MIME_TYPE = "application/octet-stream"
        const val FALLBACK_FILE_NAME = "download"
        private const val BLOB_SCHEME = "blob:"
    }
}

/**
 * Builds a [DownloadRequest] from a response's address, headers and [body]. [responseHeaders]
 * are matched without regard to case. [pageUrl] is the page the download started from.
 */
fun downloadRequestOf(
    url: String,
    responseHeaders: Map<String, String>,
    pageUrl: String?,
    isPrivate: Boolean,
    skipConfirmation: Boolean = false,
    body: InputStream? = null,
): DownloadRequest {
    val headers = responseHeaders.mapKeys { it.key.lowercase(Locale.ROOT) }
    // The engine decodes a compressed response, whose length then says nothing of the file's. It leaves
    // an encoding it does not know alone, but which those are is not ours to guess.
    val isEncoded = headers["content-encoding"]?.trim().let { !it.isNullOrEmpty() && !it.equals("identity", true) }
    return DownloadRequest(
        url = url,
        fileName = downloadFileName(headers["content-disposition"], url),
        mimeType = mimeTypeOf(headers["content-type"] ?: dataUrlType(url)),
        contentLength =
            headers["content-length"]?.trim()?.toLongOrNull()?.takeIf { it >= 0 && !isEncoded }
                ?: DownloadRequest.UNKNOWN_LENGTH,
        pageUrl = pageUrl,
        isPrivate = isPrivate,
        skipConfirmation = skipConfirmation,
        body = body,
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

/** The type a `data:` address gives its content, parameters included, or null. */
private fun dataUrlType(url: String): String? =
    url
        .takeIf { it.startsWith("data:", ignoreCase = true) }
        ?.substring("data:".length)
        ?.substringBefore(',')

/** A web address's host as the address bar would name it, or null. */
private fun hostOf(url: String): String? {
    if (LinkKind.of(url) != LinkKind.Web) return null
    return Uri
        .parse(url)
        .host
        ?.removePrefix("www.")
        ?.takeIf { it.isNotEmpty() }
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
    // An address Java's parser refuses (a stray `%`) still names its file.
    val path =
        runCatching { URI(url).rawPath }.getOrNull()
            ?: url
                .substringBefore('#')
                .substringBefore('?')
                .substringAfter("://")
                .substringAfter('/', "")
    val segment = path.substringAfterLast('/')
    return percentDecode(segment, StandardCharsets.UTF_8)?.takeIf { it.isNotBlank() }
}

/**
 * Decodes `%XX` escapes as bytes in [charset]; a `+` stays a plus, as it does in a path, and
 * a malformed escape is kept as written. Null when the bytes are not valid in [charset].
 */
private fun percentDecode(
    value: String,
    charset: Charset,
): String? {
    if ('%' !in value) return value
    val bytes = ByteArrayOutputStream(value.length)
    var index = 0
    while (index < value.length) {
        val char = value[index]
        val high = if (char == '%' && index + 2 < value.length) Character.digit(value[index + 1], 16) else -1
        val low = if (high >= 0) Character.digit(value[index + 2], 16) else -1
        if (high >= 0 && low >= 0) {
            bytes.write(high * 16 + low)
            index += 3
        } else {
            val end = index + Character.charCount(value.codePointAt(index))
            bytes.write(value.substring(index, end).toByteArray(StandardCharsets.UTF_8))
            index = end
        }
    }
    val decoder =
        charset
            .newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
    return runCatching { decoder.decode(ByteBuffer.wrap(bytes.toByteArray())).toString() }.getOrNull()
}
