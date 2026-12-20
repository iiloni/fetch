package org.iloni.fetch.core.data.sites

import kotlinx.coroutines.flow.Flow
import java.net.URI

/**
 * Per-site choices that win over the responsive tier (spec: Responsive tiers). A null
 * setting follows the tier; an origin with no settings left has no override at all.
 */
data class SiteOverride(
    val origin: String,
    val desktopMode: Boolean?,
    val updatedAtEpochMs: Long,
)

interface SiteOverrideRepository {
    /** Every override, most recently changed first, for a site settings list. */
    fun overrides(): Flow<List<SiteOverride>>

    /** The override for [origin] (see [siteOrigin]), or null while it follows the tier. */
    fun override(origin: String): Flow<SiteOverride?>

    /**
     * Requests desktop (true) or mobile (false) sites for [origin]; null returns it to
     * following the tier and removes the override.
     */
    suspend fun setDesktopMode(
        origin: String,
        desktopMode: Boolean?,
    )

    suspend fun clear(origin: String)

    suspend fun clearAll()
}

/**
 * The key overrides are stored under: a lowercase `scheme://host[:port]` without a default
 * port, or null for URLs without a host (`about:`, `data:`, …), which have no site settings.
 */
fun siteOrigin(url: String): String? {
    val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return null
    val scheme = uri.scheme?.lowercase() ?: return null
    val host = uri.host?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
    val defaultPort = (scheme == "http" && uri.port == 80) || (scheme == "https" && uri.port == 443)
    val port = if (uri.port == -1 || defaultPort) "" else ":${uri.port}"
    return "$scheme://$host$port"
}
