package org.iloni.fetch.core.engine.extensions

import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** A failure with a known [problem], as opposed to an unexpected exception. */
internal class AdBlockerException(
    val problem: AdBlockerProblem,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * addons.mozilla.org, as the installer needs it. Calls block: run them off the main thread.
 * Network failures throw [java.io.IOException]; anything else throws [AdBlockerException].
 */
internal interface AmoClient {
    /** uBlock Origin's latest release, from its listing's `current_version`. */
    fun currentRelease(): UBlockOriginRelease

    /** Downloads [url] (which must be [AmoUrls.isTrusted]) to [destination], at most [maxBytes]. */
    fun download(
        url: String,
        destination: File,
        maxBytes: Long,
    )
}

/** Reads AMO's v5 API answers. */
internal object AmoMetadata {
    private val SHA256 = Regex("sha256:([0-9a-fA-F]{64})")

    /** An add-on listing (`/api/v5/addons/addon/<slug>/`): uBlock Origin's `current_version`. */
    fun parseAddon(json: String): UBlockOriginRelease =
        parse {
            val addon = JSONObject(json)
            val guid = addon.optString("guid")
            if (guid != UBlockOrigin.ID) bad("Listing is for $guid, not uBlock Origin")
            parseVersion(addon.getJSONObject("current_version"))
        }

    /** A version object: `version`, `file.url` and `file.hash` (`sha256:<hex>`). */
    fun parseVersion(version: JSONObject): UBlockOriginRelease =
        parse {
            val file = version.getJSONObject("file")
            val url = file.getString("url")
            if (!AmoUrls.isTrusted(url)) bad("File URL is not on ${AmoUrls.HOST}: $url")
            val hash =
                SHA256.matchEntire(file.getString("hash"))?.groupValues?.get(1)
                    ?: bad("File hash is not a SHA-256")
            val number = version.getString("version")
            if (number.isBlank()) bad("Version is blank")
            UBlockOriginRelease(version = number, fileUrl = url, sha256 = hash.lowercase())
        }

    private inline fun <T> parse(block: () -> T): T =
        try {
            block()
        } catch (error: JSONException) {
            throw AdBlockerException(AdBlockerProblem.BadResponse, "Malformed AMO metadata", error)
        }

    private fun bad(message: String): Nothing = throw AdBlockerException(AdBlockerProblem.BadResponse, message)
}

/** Lowercase hex SHA-256 of [file]. */
internal fun sha256Of(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(BUFFER_SIZE)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { byte -> "%02x".format(byte) }
}

/** Whether [file] hashes to [expectedSha256] (hex, any case), compared in constant time. */
internal fun hasSha256(
    file: File,
    expectedSha256: String,
): Boolean = MessageDigest.isEqual(sha256Of(file).toByteArray(), expectedSha256.lowercase().toByteArray())

/**
 * [AmoClient] over [HttpURLConnection], so the engine needs no HTTP library. Redirects are
 * not followed: AMO serves both the API and its files directly, and a redirect elsewhere
 * would bypass [AmoUrls.isTrusted].
 */
internal class HttpAmoClient(
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 30_000,
    private val open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) : AmoClient {
    override fun currentRelease(): UBlockOriginRelease {
        val body = get(AmoUrls.ADDON_API, accept = "application/json") { input -> input.readCapped(MAX_METADATA_BYTES) }
        return AmoMetadata.parseAddon(body.decodeToString())
    }

    override fun download(
        url: String,
        destination: File,
        maxBytes: Long,
    ) {
        get(url, accept = "application/x-xpinstall") { input ->
            destination.outputStream().use { output -> input.copyCapped(output, maxBytes) }
        }
    }

    private fun <T> get(
        url: String,
        accept: String,
        read: (InputStream) -> T,
    ): T {
        if (!AmoUrls.isTrusted(url)) {
            throw AdBlockerException(AdBlockerProblem.BadResponse, "Refusing a URL outside ${AmoUrls.HOST}: $url")
        }
        val connection = open(URL(url))
        try {
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.setRequestProperty("Accept", accept)
            connection.setRequestProperty("User-Agent", USER_AGENT)
            val status = connection.responseCode
            if (status != HttpURLConnection.HTTP_OK) {
                val problem =
                    if (status >= 500 ||
                        status == HTTP_TOO_MANY_REQUESTS
                    ) {
                        AdBlockerProblem.ServerBusy
                    } else {
                        AdBlockerProblem.BadResponse
                    }
                throw AdBlockerException(problem, "addons.mozilla.org answered $status for $url")
            }
            return connection.inputStream.use(read)
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val USER_AGENT = "Fetch (Android)"
        const val HTTP_TOO_MANY_REQUESTS = 429
        const val MAX_METADATA_BYTES = 2L * 1024 * 1024
    }
}

private const val BUFFER_SIZE = 64 * 1024

/** Reads at most [maxBytes], failing rather than truncating a longer body. */
internal fun InputStream.readCapped(maxBytes: Long): ByteArray {
    val output = ByteArrayOutputStream()
    copyCapped(output, maxBytes)
    return output.toByteArray()
}

internal fun InputStream.copyCapped(
    output: OutputStream,
    maxBytes: Long,
) {
    val buffer = ByteArray(BUFFER_SIZE)
    var total = 0L
    while (true) {
        val read = read(buffer)
        if (read < 0) return
        total += read
        if (total >
            maxBytes
        ) {
            throw AdBlockerException(AdBlockerProblem.BadResponse, "Response is larger than $maxBytes bytes")
        }
        output.write(buffer, 0, read)
    }
}
