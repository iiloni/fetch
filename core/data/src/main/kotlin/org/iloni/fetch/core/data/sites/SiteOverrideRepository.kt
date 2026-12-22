package org.iloni.fetch.core.data.sites

import kotlinx.coroutines.flow.Flow
import java.net.IDN

/**
 * Per-site choices that win over the responsive tier (spec: Responsive tiers) and the Dark web
 * pages setting, and what the site may do with the [camera] and the [microphone] (true allows,
 * false blocks), which the engine does not remember itself. A null choice follows the tier or the
 * setting, or asks; an origin with no choices left has no override at all.
 */
data class SiteOverride(
    val origin: String,
    val desktopMode: Boolean?,
    val updatedAtEpochMs: Long,
    val darkPages: Boolean? = null,
    val camera: Boolean? = null,
    val microphone: Boolean? = null,
)

interface SiteOverrideRepository {
    /** Every override, most recently changed first, for a site settings list. */
    fun overrides(): Flow<List<SiteOverride>>

    /** The override for [origin] (see [siteOrigin]), or null while it has none. */
    fun override(origin: String): Flow<SiteOverride?>

    /**
     * Requests desktop (true) or mobile (false) sites for [origin]; null returns it to
     * following the tier.
     */
    suspend fun setDesktopMode(
        origin: String,
        desktopMode: Boolean?,
    )

    /** Darkens [origin]'s pages (true) or never does (false); null returns it to the setting. */
    suspend fun setDarkPages(
        origin: String,
        darkPages: Boolean?,
    )

    /** Allows [origin] the camera (true) or blocks it (false); null asks each time. */
    suspend fun setCamera(
        origin: String,
        allowed: Boolean?,
    )

    /** Allows [origin] the microphone (true) or blocks it (false); null asks each time. */
    suspend fun setMicrophone(
        origin: String,
        allowed: Boolean?,
    )

    suspend fun clear(origin: String)

    suspend fun clearAll()
}

/**
 * The key overrides are stored under: a lowercase `scheme://host[:port]` without a default
 * port, or null for URLs without a host (`about:`, `data:`, …), which have no site settings.
 *
 * Only the scheme and authority are read, so characters a browser leaves unescaped in the
 * path or query (`|`, `{`, spaces) and hostnames with `_` still have an origin, which
 * `java.net.URI` would reject. Internationalized hosts are stored in their ASCII form.
 */
fun siteOrigin(url: String): String? {
    val match = ORIGIN.find(url.trim()) ?: return null
    val scheme = match.groupValues[1].lowercase()
    val authority = match.groupValues[2].substringAfterLast('@')
    val (rawHost, rawPort) =
        if (authority.startsWith("[")) {
            val end = authority.indexOf(']').takeIf { it > 0 } ?: return null
            authority.substring(0, end + 1) to authority.substring(end + 1).removePrefix(":")
        } else {
            authority.substringBefore(':') to authority.substringAfter(':', missingDelimiterValue = "")
        }
    val host = asciiHost(rawHost.trimEnd('.').lowercase()).takeIf { it.isNotEmpty() } ?: return null
    val port = if (rawPort.isEmpty()) null else rawPort.toIntOrNull()?.takeIf { it in 0..65_535 } ?: return null
    val defaultPort = (scheme == "http" && port == 80) || (scheme == "https" && port == 443)
    return if (port == null || defaultPort) "$scheme://$host" else "$scheme://$host:$port"
}

private val ORIGIN = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*)://([^/?#\\s]*)")

private fun asciiHost(host: String): String =
    if (host.all { it.code < 128 }) host else runCatching { IDN.toASCII(host, IDN.ALLOW_UNASSIGNED) }.getOrDefault(host)
