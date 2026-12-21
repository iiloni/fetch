package org.iloni.fetch.updates

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URISyntaxException
import java.net.URL

/**
 * Where the updater may go. It starts only at Fetch's own release assets (or GitHub's API for
 * the list of releases) and builds those addresses itself from a tag and an asset name, never
 * from a URL a response hands it. Redirects may lead only to GitHub's asset storage, over HTTPS.
 */
object UpdateUrls {
    private const val OWNER_REPO = "iiloni/fetch"

    /** The channel's releases, newest first. 30 is GitHub's default page; ample for one channel. */
    const val RELEASES_API = "https://api.github.com/repos/$OWNER_REPO/releases?per_page=30"

    /** Every asset the updater downloads lives under this prefix. */
    const val DOWNLOAD_PREFIX = "https://github.com/$OWNER_REPO/releases/download/"

    /**
     * The latest stable release's description, GitHub's redirect to the newest full release:
     * the fallback while the API refuses anonymous requests. Pre-releases have no such address.
     */
    const val LATEST_STABLE_MANIFEST =
        "https://github.com/$OWNER_REPO/releases/latest/download/${ReleaseManifests.NAME}"

    /** The releases as people browse them on GitHub. */
    const val RELEASES_PAGE = "https://github.com/$OWNER_REPO/releases"

    private const val GITHUB = "github.com"
    private val RELEASE_PATH = Regex("/$OWNER_REPO/releases/download/([A-Za-z0-9._-]+)/([A-Za-z0-9._-]+)")

    /** Where GitHub keeps release assets; `github.com` redirects downloads to one of them. */
    private val ASSET_HOSTS = setOf("objects.githubusercontent.com", "release-assets.githubusercontent.com")

    private val SAFE_PART = Regex("[A-Za-z0-9._-]+")

    /** The download address of [name] in the release tagged [tag]. */
    fun asset(
        tag: String,
        name: String,
    ): String {
        require(
            SAFE_PART.matches(tag) && SAFE_PART.matches(name) && tag != "." && tag != ".." && name != "." &&
                name != "..",
        ) {
            "Unsafe release asset $tag/$name"
        }
        return "$DOWNLOAD_PREFIX$tag/$name"
    }

    /** One release's page on GitHub, with its full notes. */
    fun releasePage(tag: String): String {
        require(SAFE_PART.matches(tag) && tag != "." && tag != "..") { "Unsafe release tag $tag" }
        return "$RELEASES_PAGE/tag/$tag"
    }

    /** Whether [url] is exactly one of Fetch's release assets on github.com. */
    fun isReleaseAsset(url: String): Boolean {
        val uri = parse(url) ?: return false
        if (!isPlainHttps(uri) || uri.host != GITHUB || uri.rawQuery != null) return false
        val match = RELEASE_PATH.matchEntire(uri.rawPath ?: return false) ?: return false
        return match.groupValues.drop(1).none { it == "." || it == ".." }
    }

    /** Whether the updater may start a request at [url]. */
    fun isStart(url: String): Boolean = url == RELEASES_API || url == LATEST_STABLE_MANIFEST || isReleaseAsset(url)

    /** Whether a redirect may lead to [url]: another of Fetch's assets, or GitHub's asset storage. */
    fun isRedirectTarget(url: String): Boolean {
        val uri = parse(url) ?: return false
        if (!isPlainHttps(uri)) return false
        return uri.host in ASSET_HOSTS || isReleaseAsset(url)
    }

    private fun isPlainHttps(uri: URI): Boolean =
        uri.scheme == "https" &&
            uri.rawUserInfo == null &&
            (uri.port == -1 || uri.port == HTTPS_PORT) &&
            uri.rawFragment == null &&
            !uri.host.isNullOrEmpty()

    private fun parse(url: String): URI? =
        try {
            URI(url).takeIf { it.isAbsolute && !it.isOpaque }
        } catch (_: URISyntaxException) {
            null
        }

    private const val HTTPS_PORT = 443
}

/**
 * The network as the updater needs it. Calls block: run them off the main thread. Failures
 * throw [UpdateException].
 */
interface UpdateClient {
    /** The text at [url] (which must be [UpdateUrls.isStart]), at most [maxBytes] long. */
    fun text(
        url: String,
        maxBytes: Int,
    ): String

    /**
     * Downloads [url] to [destination], refusing more than [maxBytes], and tells [onProgress]
     * the bytes so far. [onProgress] may throw to stop the download.
     */
    fun download(
        url: String,
        destination: File,
        maxBytes: Long,
        onProgress: (bytes: Long) -> Unit,
    )
}

/**
 * [UpdateClient] over [HttpURLConnection]. Redirects are followed by hand, each one checked
 * against [UpdateUrls.isRedirectTarget], so a response can never lead the updater off HTTPS or
 * off GitHub. GitHub's API is never redirected.
 */
class HttpUpdateClient(
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 30_000,
    private val open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) : UpdateClient {
    override fun text(
        url: String,
        maxBytes: Int,
    ): String =
        get(url) { input ->
            val output = ByteArrayOutputStream()
            input.copyCapped(
                maxBytes.toLong(),
                UpdateProblem.BadRelease,
            ) { buffer, count -> output.write(buffer, 0, count) }
            output.toByteArray().decodeToString()
        }

    override fun download(
        url: String,
        destination: File,
        maxBytes: Long,
        onProgress: (bytes: Long) -> Unit,
    ) {
        get(url) { input ->
            val output =
                try {
                    destination.outputStream()
                } catch (error: IOException) {
                    throw UpdateException(UpdateProblem.Storage, "Could not write $destination", error)
                }
            output.use {
                input.copyCapped(maxBytes, UpdateProblem.ChecksumMismatch, onProgress) { buffer, count ->
                    try {
                        output.write(buffer, 0, count)
                    } catch (error: IOException) {
                        throw UpdateException(UpdateProblem.Storage, "Could not write $destination", error)
                    }
                }
            }
        }
    }

    private fun <T> get(
        url: String,
        read: (InputStream) -> T,
    ): T {
        if (!UpdateUrls.isStart(url)) throw UpdateException(UpdateProblem.BadRelease, "Refusing to start at $url")
        var current = url
        repeat(MAX_REDIRECTS + 1) {
            val connection =
                try {
                    open(URL(current))
                } catch (error: IOException) {
                    throw UpdateException(UpdateProblem.Network, "Could not open $current", error)
                }
            try {
                connection.connectTimeout = connectTimeoutMs
                connection.readTimeout = readTimeoutMs
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.setRequestProperty("User-Agent", USER_AGENT)
                if (current == UpdateUrls.RELEASES_API) {
                    connection.setRequestProperty("Accept", "application/vnd.github+json")
                    connection.setRequestProperty("X-GitHub-Api-Version", GITHUB_API_VERSION)
                }
                val status = connection.responseCode
                when {
                    status == HttpURLConnection.HTTP_OK -> {
                        return connection.inputStream.use(read)
                    }

                    status in REDIRECTS && current != UpdateUrls.RELEASES_API -> {
                        val location =
                            connection.getHeaderField("Location")
                                ?: throw UpdateException(
                                    UpdateProblem.BadRelease,
                                    "Redirect without a location from $current",
                                )
                        val next =
                            try {
                                URI(current).resolve(location).toString()
                            } catch (error: IllegalArgumentException) {
                                throw UpdateException(UpdateProblem.BadRelease, "Bad redirect from $current", error)
                            }
                        if (!UpdateUrls.isRedirectTarget(next)) {
                            throw UpdateException(UpdateProblem.BadRelease, "Refusing a redirect to $next")
                        }
                        current = next
                    }

                    else -> {
                        throw UpdateException(problemFor(url, status), "GitHub answered $status for $current")
                    }
                }
            } catch (error: IOException) {
                throw UpdateException(UpdateProblem.Network, "Request to $current failed", error)
            } finally {
                connection.disconnect()
            }
        }
        throw UpdateException(UpdateProblem.BadRelease, "Too many redirects from $url")
    }

    /**
     * What [status] means for a request that started at [start]. Only the listing addresses can be
     * rate limited or have no release; a listed release's asset that is missing is a broken
     * release, and its storage refusing a signed address is worth another try.
     */
    private fun problemFor(
        start: String,
        status: Int,
    ): UpdateProblem {
        val listing = start == UpdateUrls.RELEASES_API || start == UpdateUrls.LATEST_STABLE_MANIFEST
        return when {
            status >= HttpURLConnection.HTTP_INTERNAL_ERROR -> {
                UpdateProblem.Network
            }

            status == HttpURLConnection.HTTP_FORBIDDEN || status == HTTP_TOO_MANY_REQUESTS -> {
                if (listing) UpdateProblem.RateLimited else UpdateProblem.Network
            }

            status == HttpURLConnection.HTTP_NOT_FOUND -> {
                if (listing) UpdateProblem.NoRelease else UpdateProblem.BadRelease
            }

            else -> {
                UpdateProblem.BadRelease
            }
        }
    }

    private companion object {
        const val MAX_REDIRECTS = 5
        const val HTTP_TOO_MANY_REQUESTS = 429
        const val GITHUB_API_VERSION = "2022-11-28"

        // Generic on purpose: nothing about the device or its user.
        const val USER_AGENT = "Fetch-Android-Updater"
        val REDIRECTS = setOf(301, 302, 303, 307, 308)
    }
}

/**
 * Copies this stream to [write] in chunks, telling [onChunk] the total after each, and fails
 * with [tooLarge] once more than [maxBytes] arrive.
 */
internal fun InputStream.copyCapped(
    maxBytes: Long,
    tooLarge: UpdateProblem,
    onChunk: (total: Long) -> Unit = {},
    write: (buffer: ByteArray, count: Int) -> Unit,
): Long {
    val buffer = ByteArray(BUFFER_SIZE)
    var total = 0L
    while (true) {
        val read = read(buffer)
        if (read < 0) return total
        total += read
        if (total > maxBytes) throw UpdateException(tooLarge, "More than $maxBytes bytes")
        write(buffer, read)
        onChunk(total)
    }
}

private const val BUFFER_SIZE = 64 * 1024
