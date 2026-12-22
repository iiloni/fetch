package org.iloni.fetch.core.engine.gecko

import kotlinx.coroutines.withTimeoutOrNull
import org.iloni.fetch.core.engine.SiteData
import org.iloni.fetch.core.engine.SiteDataScope
import org.iloni.fetch.core.engine.SiteDataStore
import org.mozilla.geckoview.StorageController.ClearFlags
import java.io.IOException

/**
 * [SiteDataStore] over [SiteDataHelper], which reads, and GeckoView's `StorageController`, which
 * clears ([clearSite], its `clearDataFromBaseDomain`).
 *
 * The whole site is cleared because `clearDataFromHost` would not sign the user out: it takes only
 * the cookies of that exact host, while `www.example.com` mostly signs in with `example.com`'s. It
 * also leaves what embedded sites kept for its pages.
 */
internal class GeckoSiteDataStore(
    private val helper: SiteDataHelper,
    private val clearSite: suspend (site: String, flags: Long) -> Unit,
) : SiteDataStore {
    override suspend fun all(hosts: Collection<String>): List<SiteData> = helper.sites(hosts, all = true)

    override suspend fun of(host: String): SiteData =
        helper.sites(listOf(host), all = false).singleOrNull() ?: throw IOException("Not a host")

    override suspend fun clear(
        site: String,
        scope: SiteDataScope,
    ) {
        // GeckoView reports success whatever Gecko could clear, and nothing at all for a name that
        // Gecko does not take for a site.
        withTimeoutOrNull(CLEAR_TIMEOUT_MS) {
            clearSite(site, scope.flags)
            true
        } ?: throw IOException("The engine did not finish clearing the site")
    }

    internal companion object {
        const val CLEAR_TIMEOUT_MS = 30_000L

        /**
         * Never GeckoView's `SITE_DATA`, which takes the site's permissions too, nor its
         * `AUTH_SESSIONS`, which Gecko cannot limit to a site: every site's HTTP sign-in would go.
         */
        const val STORAGE_FLAGS = ClearFlags.DOM_STORAGES or ClearFlags.ALL_CACHES
    }
}

internal val SiteDataScope.flags: Long
    get() =
        when (this) {
            SiteDataScope.StorageOnly -> GeckoSiteDataStore.STORAGE_FLAGS
            SiteDataScope.CookiesAndStorage -> GeckoSiteDataStore.STORAGE_FLAGS or ClearFlags.COOKIES
        }
