package org.iloni.fetch.browser

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.iloni.fetch.core.data.sites.SiteOverride
import org.iloni.fetch.core.data.sites.SiteOverrideRepository
import org.iloni.fetch.core.data.sites.siteOrigin
import org.iloni.fetch.core.engine.BrowserEngine
import org.iloni.fetch.core.engine.LinkKind

/**
 * Whether the active tab's site has its pages darkened, for the menu. A site with a dark theme of
 * its own shows that instead, which this does not tell.
 */
data class DarkSiteState(
    /** The active page's [siteOrigin], or null for a new tab or anything but a web page. */
    val origin: String? = null,
    val isDarkened: Boolean = false,
    /** Whether the site differs from the Dark web pages setting. */
    val isOverridden: Boolean = false,
)

/**
 * The sites whose pages are darkened, or not, whatever the Dark web pages setting ([setting])
 * says. Regular tabs' choices are kept in [siteOverrides]; private tabs read those too, but keep
 * their own in memory until private browsing ends. The engine is told of every change and applies
 * it live. [BrowserController] owns the one instance; main thread only.
 */
internal class DarkSites(
    private val engine: BrowserEngine,
    private val siteOverrides: SiteOverrideRepository,
    tabs: StateFlow<BrowserTabsState>,
    setting: Flow<Boolean>,
    scope: CoroutineScope,
    /** Queues a write to [siteOverrides], in order with the other site choices. */
    private val write: (suspend () -> Unit) -> Unit,
    private val onError: (String, Throwable) -> Unit,
) {
    private val everySite = setting.distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, false)

    private val stored = MutableStateFlow<Map<String, Boolean>>(emptyMap())

    /** Changes on their way to Room, null for a choice taken back: they show at once. */
    private val unsaved = MutableStateFlow<Map<String, Boolean?>>(emptyMap())
    private val privateSites = MutableStateFlow<Map<String, Boolean>>(emptyMap())

    val state: StateFlow<DarkSiteState> =
        combine(tabs, everySite, stored, unsaved, privateSites) { current, _, _, _, _ ->
            val tab = current.activeTab
            val origin = tab?.url?.takeIf { LinkKind.of(it) == LinkKind.Web }?.let(::siteOrigin)
            if (origin == null) {
                DarkSiteState()
            } else {
                val choice = sites(tab.isPrivate)[origin]
                DarkSiteState(origin, isDarkened = choice ?: everySite.value, isOverridden = choice != null)
            }
        }.stateIn(scope, SharingStarted.Eagerly, DarkSiteState())

    init {
        scope.launch {
            combine(stored, unsaved, privateSites) { _, _, _ -> sites(isPrivate = false) to sites(isPrivate = true) }
                .distinctUntilChanged()
                .collect { (regular, private) -> engine.setDarkPageSites(regular, private) }
        }
    }

    private fun sites(isPrivate: Boolean): Map<String, Boolean> {
        val regular = stored.value.toMutableMap()
        unsaved.value.forEach { (origin, dark) -> if (dark == null) regular -= origin else regular[origin] = dark }
        return if (isPrivate) regular + privateSites.value else regular
    }

    /**
     * Darkens [origin]'s pages or stops, whichever they are not. Choosing what the site would get
     * anyway leaves it without a choice of its own, so it follows the setting again.
     */
    fun toggle(
        origin: String,
        isPrivate: Boolean,
    ) {
        val dark = !(sites(isPrivate)[origin] ?: everySite.value)
        if (isPrivate) {
            val otherwise = sites(isPrivate = false)[origin] ?: everySite.value
            privateSites.update { if (dark == otherwise) it - origin else it + (origin to dark) }
            return
        }
        val choice = dark.takeIf { it != everySite.value }
        unsaved.update { it + (origin to choice) }
        write {
            try {
                siteOverrides.setDarkPages(origin, choice)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError("Could not save the site's dark pages setting", e)
                unsaved.update { if (it[origin] == choice) it - origin else it }
            }
        }
    }

    /** Room reported the overrides: they replace the copy here, but for changes still being written. */
    fun onStored(rows: List<SiteOverride>) {
        val read = rows.mapNotNull { row -> row.darkPages?.let { row.origin to it } }.toMap()
        stored.value = read
        unsaved.update { waiting -> waiting.filterNot { (origin, dark) -> read[origin] == dark } }
    }

    /** The last private tab closed. */
    fun endPrivateBrowsing() {
        privateSites.value = emptyMap()
    }
}
