package org.iloni.fetch.ui.sites

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import org.iloni.fetch.R
import org.iloni.fetch.browser.SiteDataManager
import org.iloni.fetch.browser.SiteInfo
import org.iloni.fetch.browser.SiteSettings
import org.iloni.fetch.browser.isWebOrigin
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.SiteData
import org.iloni.fetch.core.engine.SiteDataScope
import org.iloni.fetch.ui.library.LibraryHeader
import org.iloni.fetch.ui.library.LibrarySheetSurface

/** The site the active tab shows, for its sheet. */
class ActiveSite(
    val settings: SiteSettings,
    val data: SiteDataManager,
    /** The page's site origin. */
    val origin: String,
    val isPrivate: Boolean,
    /** Whether the page came over a verified secure connection; null until that is known. */
    val isSecure: Boolean?,
    /** Whether the app is light, where no page is darkened whatever is chosen. */
    val isDarkPaused: Boolean = false,
    /** Whether its page is loading, and may be storing things. */
    val isLoading: Boolean = false,
)

/**
 * The open site's settings, over its page: a new layout reloads the page in it at once, and dark
 * pages apply as they are picked, or are muted while the app is light. In a private tab everything shown and changed is private
 * browsing's own. What the site stored can be cleared here too, but only in a regular tab: the engine
 * would clear regular browsing's from a private one, and private browsing's goes with its last tab.
 */
@Composable
internal fun SiteSheet(
    site: ActiveSite,
    modifier: Modifier = Modifier,
) {
    val settings = site.settings
    val info by remember(settings, site.origin, site.isPrivate) { settings.site(site.origin, site.isPrivate) }
        .collectAsStateWithLifecycle(initialValue = null)
    val haptics = FetchTheme.haptics
    val actions =
        remember(settings, haptics) {
            SiteActions(
                onDesktop = { changed, desktop -> settings.setDesktop(changed, desktop, reloadPage = true) },
                onDark = settings::setDark,
                onPermission = settings::setPermission,
                onReset = {
                    haptics.confirm()
                    settings.reset(it, reloadPage = true)
                },
            )
        }
    // Never asked for in a private tab, whose cookies are not the ones that would be counted.
    // Read again once the page has loaded, as after a clear, which reloads it.
    val data by remember(site.data, site.origin, site.isPrivate, site.isLoading) {
        if (site.isPrivate) flowOf(null) else site.data.site(site.origin).map { site.origin to it }
    }.collectAsStateWithLifecycle(initialValue = null)
    val clear = rememberSiteDataClearer(site.data, reloadOrigin = site.origin)
    SiteSheetContent(
        // Until its own is read, a site is shown without choices, so the sheet opens at its height;
        // never with another site's, which this one's controls would then seem to change.
        site = info?.takeIf { it.origin == site.origin } ?: SiteInfo(site.origin, site.isPrivate),
        isSecure = site.isSecure,
        isDarkPaused = site.isDarkPaused,
        actions = actions,
        // Nor with another site's, which the button would clear.
        data = data?.takeIf { !site.isPrivate && it.first == site.origin }?.second,
        onClearData = clear,
        modifier = modifier,
    )
}

@Composable
internal fun SiteSheetContent(
    site: SiteInfo,
    isSecure: Boolean?,
    actions: SiteActions,
    modifier: Modifier = Modifier,
    isDarkPaused: Boolean = false,
    data: SiteData? = null,
    onClearData: (site: String, SiteDataScope) -> Unit = { _, _ -> },
) {
    val spacing = FetchTheme.spacing
    LibrarySheetSurface(modifier) {
        LibraryHeader(title = site.displayName) {}
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = spacing.gutter),
                verticalArrangement = Arrangement.spacedBy(spacing.xxs),
            ) {
                Text(
                    text =
                        when (isSecure) {
                            null -> ""
                            true -> stringResource(R.string.site_secure)
                            false -> stringResource(R.string.site_not_secure)
                        },
                    style = FetchTheme.typography.bodySmall,
                    color = FetchTheme.colors.contentMuted,
                    modifier = Modifier.testTag(SITE_SECURITY_TAG),
                )
                if (site.isPrivate) {
                    Text(
                        text = stringResource(R.string.site_private),
                        style = FetchTheme.typography.bodySmall,
                        color = FetchTheme.colors.contentMuted,
                        modifier = Modifier.testTag(SITE_PRIVATE_TAG),
                    )
                }
            }
            SiteControls(
                site = site,
                actions = actions,
                modifier = Modifier.padding(vertical = spacing.sm),
                isDarkPaused = isDarkPaused,
                // The page is in sight and would not change.
                isDarkEnabled = !isDarkPaused,
            )
            if (isWebOrigin(site.origin)) SiteDataSection(site, data, onClearData)
        }
    }
}

internal const val SITE_SECURITY_TAG = "site_security"
internal const val SITE_PRIVATE_TAG = "site_private"
