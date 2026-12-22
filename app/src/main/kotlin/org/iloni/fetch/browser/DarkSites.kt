package org.iloni.fetch.browser

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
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
 * says: [choices], which private tabs start from. The engine is told of every change and applies
 * it live. [BrowserController] owns the one instance; main thread only.
 */
internal class DarkSites(
    private val engine: BrowserEngine,
    private val choices: SiteChoices,
    tabs: StateFlow<BrowserTabsState>,
    setting: Flow<Boolean>,
    scope: CoroutineScope,
) {
    private val everySite = setting.distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, false)

    val state: StateFlow<DarkSiteState> =
        combine(tabs, everySite, choices.sites) { current, _, _ ->
            val tab = current.activeTab
            val origin = tab?.url?.takeIf { LinkKind.of(it) == LinkKind.Web }?.let(::siteOrigin)
            if (origin == null) {
                DarkSiteState()
            } else {
                val choice = choices.of(origin, tab.isPrivate)
                DarkSiteState(origin, isDarkened = choice ?: everySite.value, isOverridden = choice != null)
            }
        }.stateIn(scope, SharingStarted.Eagerly, DarkSiteState())

    init {
        scope.launch { choices.sites.collect { engine.setDarkPageSites(it.regular, it.private) } }
    }

    /**
     * Darkens [origin]'s pages or stops, whichever they are not. Choosing what the site would get
     * anyway leaves it without a choice of its own, so it follows the setting again.
     */
    fun toggle(
        origin: String,
        isPrivate: Boolean,
    ) {
        val dark = choices.of(origin, isPrivate) ?: everySite.value
        choices.remember(origin, isPrivate, wanted = !dark, otherwise = everySite.value)
    }
}
