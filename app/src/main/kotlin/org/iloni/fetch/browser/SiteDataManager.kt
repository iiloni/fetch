package org.iloni.fetch.browser

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.update
import org.iloni.fetch.core.data.history.HistoryRepository
import org.iloni.fetch.core.data.sites.siteOrigin
import org.iloni.fetch.core.engine.SiteData
import org.iloni.fetch.core.engine.SiteDataScope
import org.iloni.fetch.core.engine.SiteDataStore

/** The sites Settings lists for clearing. */
sealed interface SiteDataList {
    /** The engine could not say. */
    data object Unavailable : SiteDataList

    /** Both by name. */
    data class Sites(
        val withCookies: List<SiteData>,
        /** Known from history or site settings alone: whether they keep anything cannot be told. */
        val others: List<SiteData>,
        /** The page origin last visited of each site, where known, which its icon is kept under. */
        val origins: Map<String, String> = emptyMap(),
    ) : SiteDataList
}

/**
 * The cookies and site data the engine keeps for each site in regular browsing
 * ([SiteDataStore]), read anew by whoever looks and after each clear. Reading starts the engine.
 *
 * [BrowserController] owns the one instance; main thread only.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SiteDataManager internal constructor(
    private val store: SiteDataStore,
    private val history: HistoryRepository,
    /** The origins of the sites with settings of their own in regular browsing. */
    private val sitesWithChoices: suspend () -> List<String>,
    private val scope: CoroutineScope,
    /** The site was cleared from the page of the origin given. */
    private val onCleared: (origin: String) -> Unit,
    private val onError: (String, Throwable) -> Unit,
) {
    /** Counts up whenever what is stored may have changed at once, which the engine does not report. */
    private val changes = MutableStateFlow(0)

    /** Every site with cookies, then those the user visited or has settings for. */
    fun sites(): Flow<SiteDataList> =
        changes.mapLatest {
            read {
                val origins = knownOrigins()
                store.all(origins.mapTo(LinkedHashSet(), ::hostOf)) to origins
            }?.let { (sites, origins) ->
                val (withCookies, others) = sites.sortedBy { it.site }.partition { it.cookies > 0 }
                SiteDataList.Sites(withCookies, others, origins.bySite(sites.mapTo(HashSet()) { it.site }))
            } ?: SiteDataList.Unavailable
        }

    /** What is known of the site [origin] is of; null when the engine cannot say or it is no [isWebOrigin]. */
    fun site(origin: String): Flow<SiteData?> =
        if (isWebOrigin(origin)) changes.mapLatest { read { store.of(hostOf(origin)) } } else flowOf(null)

    /** Reads again. */
    fun refresh() = changes.update { it + 1 }

    /**
     * Clears [site], as [sites] or [site] named it, and says whether that worked. It goes on if the
     * caller goes away. The page on screen reloads if it is of [reloadOrigin].
     */
    suspend fun clear(
        site: String,
        what: SiteDataScope,
        reloadOrigin: String? = null,
    ): Boolean =
        scope
            .async {
                try {
                    store.clear(site, what)
                    reloadOrigin?.let(onCleared)
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onError("Could not clear the site's data", e)
                    false
                } finally {
                    refresh()
                }
            }.await()

    /** The last visited first. */
    private suspend fun knownOrigins(): Set<String> {
        val visited = history.entries(limit = HISTORY_LIMIT).first().map { it.url }
        return (visited + sitesWithChoices()).mapNotNullTo(LinkedHashSet()) { siteOrigin(it)?.takeIf(::isWebOrigin) }
    }

    private suspend fun <T> read(block: suspend () -> T): T? =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError("Could not read sites' data", e)
            null
        }

    private companion object {
        /** Pages, not sites; far more than anyone scrolls through, without reading years of them. */
        const val HISTORY_LIMIT = 5_000
    }
}

/** Whether [origin], a [siteOrigin], is a website's: an extension's own pages have one too. */
internal fun isWebOrigin(origin: String): Boolean = origin.startsWith("http://") || origin.startsWith("https://")

/** The first of these origins that is of each of [sites], by the longest name that matches. */
private fun Set<String>.bySite(sites: Set<String>): Map<String, String> =
    buildMap {
        for (origin in this@bySite) {
            generateSequence(hostOf(origin)) { it.substringAfter('.', "").ifEmpty { null } }
                .firstOrNull { it in sites }
                ?.let { putIfAbsent(it, origin) }
        }
    }

/** The host of a [siteOrigin], without its scheme and port. */
private fun hostOf(origin: String): String {
    val authority = origin.substringAfter("://")
    return if (authority.startsWith('[')) authority.substringBefore(']') + "]" else authority.substringBefore(':')
}
