package org.iloni.fetch.core.engine.testing

import kotlinx.coroutines.CompletableDeferred
import org.iloni.fetch.core.engine.SiteData
import org.iloni.fetch.core.engine.SiteDataScope
import org.iloni.fetch.core.engine.SiteDataStore

/** [SiteDataStore] in memory. A test plays sites setting cookies by filling [cookies]. */
class FakeSiteDataStore : SiteDataStore {
    /** How many cookies each site has. */
    val cookies = mutableMapOf<String, Int>()

    /** Every site cleared, in order. */
    val clears = mutableListOf<Pair<String, SiteDataScope>>()

    /** Thrown by every read, like a helper that does not answer. */
    var readFailure: Exception? = null

    /** Holds every read until it completes, like a helper still starting. */
    var reading: CompletableDeferred<Unit>? = null

    /** Thrown by every clear. */
    var clearFailure: Exception? = null

    override suspend fun all(hosts: Collection<String>): List<SiteData> {
        reading?.await()
        readFailure?.let { throw it }
        return (cookies.keys + hosts.map(::siteOf)).map { SiteData(it, cookies[it] ?: 0) }
    }

    override suspend fun of(host: String): SiteData {
        reading?.await()
        readFailure?.let { throw it }
        return siteOf(host).let { SiteData(it, cookies[it] ?: 0) }
    }

    override suspend fun clear(
        site: String,
        scope: SiteDataScope,
    ) {
        clearFailure?.let { throw it }
        clears += site to scope
        if (scope == SiteDataScope.CookiesAndStorage) cookies -= site
    }

    /** The last two labels: near enough to the engine's for `example.com` and its like. */
    private fun siteOf(host: String): String = host.split('.').takeLast(2).joinToString(".")
}
