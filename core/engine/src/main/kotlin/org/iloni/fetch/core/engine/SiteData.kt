package org.iloni.fetch.core.engine

/** What the engine can tell of the data one site keeps in regular browsing. */
data class SiteData(
    /**
     * The site as a whole: its registrable domain (`example.co.uk`), which its subdomains share, or
     * the host itself for an address or a name such as `localhost`.
     */
    val site: String,
    /**
     * How many cookies it has, with those of sites embedded in its pages. None does not mean it
     * keeps nothing: the engine cannot say which sites have other storage, or how much.
     */
    val cookies: Int,
)

/** What to clear of a site. */
enum class SiteDataScope {
    /** Storage, service workers and caches. Sites that keep a sign-in there still forget it. */
    StorageOnly,

    /** The cookies too, which signs the user out. */
    CookiesAndStorage,
}

/**
 * The cookies and storage the engine keeps for each site in regular browsing. Private browsing's
 * are never read: they go when its last tab closes, and the engine cannot clear one site's there.
 *
 * Reading or clearing starts the engine if it was not running. Every call can fail, and none waits
 * forever. Main thread only.
 */
interface SiteDataStore {
    /** Every site with cookies, and the sites of [hosts] whether or not they have any; in no order. */
    suspend fun all(hosts: Collection<String>): List<SiteData>

    /** The site [host] belongs to. */
    suspend fun of(host: String): SiteData

    /**
     * Clears [site], as [all] or [of] named it, with every subdomain and what sites embedded in its
     * pages kept there. Its permissions stay. Open pages stay as they are until they load again.
     * Private tabs keep their cookies of it, but lose its other storage: the engine cannot tell the
     * two kinds of browsing apart there.
     */
    suspend fun clear(
        site: String,
        scope: SiteDataScope,
    )
}
