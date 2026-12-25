package org.iloni.fetch.core.engine.extensions

import java.net.URI

/** One uBlock Origin release on addons.mozilla.org: what to download and what it must hash to. */
internal data class UBlockOriginRelease(
    val version: String,
    /** An `https://addons.mozilla.org/` file URL ([AmoUrls.isTrusted]). */
    val fileUrl: String,
    /** Lowercase hex SHA-256 of the `.xpi`. */
    val sha256: String,
)

internal object UBlockOrigin {
    /** The add-on ID in uBlock Origin's manifest; GeckoView reports installed add-ons by it. */
    const val ID = "uBlock0@raymondhill.net"

    /**
     * The reviewed release Fetch installs (ADR 0004). Moving to a new release is a PR that
     * changes all three values together, copied from
     * `https://addons.mozilla.org/api/v5/addons/addon/ublock-origin/versions/<version>/`.
     * `scripts/ublock-bump.py` proposes that weekly, and finds the values by how they are written here.
     */
    val Pinned =
        UBlockOriginRelease(
            version = "1.78.2",
            fileUrl = "https://addons.mozilla.org/firefox/downloads/file/5456990/ublock_origin-1.78.2.xpi",
            sha256 = "8e2ab7a53250b3543318fe5bf98c5017333296b5d24d6070add67142818d10fe",
        )
}

internal object AmoUrls {
    const val HOST = "addons.mozilla.org"

    /** uBlock Origin's listing in AMO's v5 API, whose `current_version` is its latest release. */
    const val ADDON_API = "https://$HOST/api/v5/addons/addon/ublock-origin/"

    /**
     * Whether [url] is an HTTPS address on addons.mozilla.org itself: no other host, port,
     * scheme or user info, so a tampered answer cannot point a download elsewhere.
     */
    fun isTrusted(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        return uri.scheme.equals("https", ignoreCase = true) &&
            uri.host.equals(HOST, ignoreCase = true) &&
            uri.rawUserInfo == null &&
            (uri.port == -1 || uri.port == 443) &&
            uri.rawPath.orEmpty().startsWith("/")
    }
}

/**
 * Compares dotted release numbers numerically (`1.10.0` is newer than `1.9.9`). Parts that
 * are not numbers count as 0, which is enough for AMO's listed uBlock Origin releases.
 */
internal fun compareVersions(
    a: String,
    b: String,
): Int {
    val left = a.split('.').map { part -> part.takeWhile(Char::isDigit).toLongOrNull() ?: 0 }
    val right = b.split('.').map { part -> part.takeWhile(Char::isDigit).toLongOrNull() ?: 0 }
    for (i in 0 until maxOf(left.size, right.size)) {
        val diff = left.getOrElse(i) { 0 }.compareTo(right.getOrElse(i) { 0 })
        if (diff != 0) return diff
    }
    return 0
}
