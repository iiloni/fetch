package org.iloni.fetch.ui.sites

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.flowWithLifecycle
import org.iloni.fetch.R
import org.iloni.fetch.browser.SiteDataList
import org.iloni.fetch.browser.SiteDataManager
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.SiteData
import org.iloni.fetch.core.engine.SiteDataScope
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.library.LibraryRow
import org.iloni.fetch.ui.settings.SettingsActionRow
import org.iloni.fetch.ui.settings.SettingsDivider
import org.iloni.fetch.ui.settings.SettingsGroup

/**
 * Settings' list of what sites stored, as [SiteDataListHost] last read it, and what the user is doing
 * with it. Settings holds it, apart from the page, so a fold or a look at another page loses nothing,
 * and floats its search.
 */
@Stable
class SiteDataListState(
    query: String = "",
    asking: String? = null,
) {
    /** Null until it is read. */
    var list by mutableStateOf<SiteDataList?>(null)
    var query by mutableStateOf(query)

    /** The site whose clearing is being confirmed. */
    internal var asking by mutableStateOf(asking)

    /** How many rows show of each group in each search, where Show more was tapped. */
    internal val shown = mutableStateMapOf<String, Int>()

    /** Whether the list is long enough to search. */
    val isSearchable: Boolean
        get() = (list as? SiteDataList.Sites)?.let { it.withCookies.size + it.others.size > SEARCHABLE } == true

    internal companion object {
        val Saver =
            listSaver<SiteDataListState, String?>(
                save = { listOf(it.query, it.asking) },
                restore = { (query, asking) -> SiteDataListState(query.orEmpty(), asking) },
            )
    }
}

/**
 * What each site stored, over [data], on Settings' Browsing data page, read into [state] while it is
 * shown: tapping one asks what to clear. Nothing behind Settings reloads.
 */
@Composable
fun SiteDataListHost(
    data: SiteDataManager,
    state: SiteDataListState,
    modifier: Modifier = Modifier,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(data, state, lifecycle) {
        data.sites().flowWithLifecycle(lifecycle).collect { state.list = it }
    }
    SiteDataListContent(
        state = state,
        onClear = rememberSiteDataClearer(data),
        onRetry = {
            // Says that it is looking again, which can take a while.
            state.list = null
            data.refresh()
        },
        modifier = modifier,
    )
}

@Composable
internal fun SiteDataListContent(
    state: SiteDataListState,
    onClear: (site: String, SiteDataScope) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(FetchTheme.spacing.xl)) {
        when (val list = state.list) {
            null -> {
                SettingsGroup { Note(stringResource(R.string.site_data_reading)) }
            }

            SiteDataList.Unavailable -> {
                SettingsGroup {
                    SettingsActionRow(
                        title = stringResource(R.string.site_data_retry),
                        detail = stringResource(R.string.site_data_read_failed),
                        onClick = onRetry,
                        modifier = Modifier.testTag(SITE_DATA_RETRY_TAG),
                    )
                }
            }

            is SiteDataList.Sites -> {
                Sites(list, state)
            }
        }
    }
    state.asking?.let { site ->
        ClearSiteDataDialog(
            site = site,
            onDismiss = { state.asking = null },
            onConfirm = { what ->
                state.asking = null
                onClear(site, what)
            },
        )
    }
}

@Composable
private fun Sites(
    list: SiteDataList.Sites,
    state: SiteDataListState,
) {
    // A search left over from a longer list must not hide what is left of it.
    val wanted = if (state.isSearchable) state.query.trim() else ""
    val withCookies = remember(list, wanted) { list.withCookies.matching(wanted) }
    val others = remember(list, wanted) { list.others.matching(wanted) }
    if (wanted.isNotEmpty() && withCookies.isEmpty() && others.isEmpty()) {
        SettingsGroup { Note(stringResource(R.string.site_data_no_matches)) }
        return
    }
    if (withCookies.isNotEmpty() || wanted.isEmpty()) {
        SettingsGroup(
            title = stringResource(R.string.site_data_with_cookies),
            footer = stringResource(R.string.site_data_with_cookies_footer),
        ) {
            if (withCookies.isEmpty()) Note(stringResource(R.string.site_data_empty))
            SiteRows(withCookies, list.origins, state, key = "cookies $wanted")
        }
    }
    if (others.isNotEmpty()) {
        SettingsGroup(
            title = stringResource(R.string.site_data_others),
            footer = stringResource(R.string.site_data_others_footer),
        ) {
            SiteRows(others, list.origins, state, key = "others $wanted")
        }
    }
}

/** [sites] a page at a time, as Settings lays out everything it shows. */
@Composable
private fun SiteRows(
    sites: List<SiteData>,
    origins: Map<String, String>,
    state: SiteDataListState,
    key: String,
) {
    val shown = state.shown[key] ?: ROWS
    val clearLabel = stringResource(R.string.site_data_clear)
    sites.take(shown).forEachIndexed { index, data ->
        key(data.site) {
            if (index > 0) SettingsDivider()
            LibraryRow(
                title = data.site,
                subtitle = data.cookiesLabel(),
                url = "https://${data.site}",
                iconUrl = origins[data.site] ?: "https://${data.site}",
                onClick = { state.asking = data.site },
                modifier =
                    Modifier
                        .semantics { onClick(label = clearLabel, action = null) }
                        .testTag(siteDataRowTag(data.site)),
                trailing = {
                    Icon(
                        imageVector = FetchIcons.Delete,
                        contentDescription = null,
                        tint = FetchTheme.colors.contentMuted,
                        modifier = Modifier.padding(horizontal = FetchTheme.spacing.md).size(ICON_SIZE),
                    )
                },
            )
        }
    }
    if (sites.size > shown) {
        SettingsDivider()
        SettingsActionRow(
            title = stringResource(R.string.site_data_show_more),
            onClick = { state.shown[key] = shown + ROWS },
            modifier = Modifier.testTag(SITE_DATA_MORE_TAG),
        )
    }
}

@Composable
private fun Note(text: String) {
    Text(
        text = text,
        style = FetchTheme.typography.body,
        color = FetchTheme.colors.contentMuted,
        modifier = Modifier.padding(FetchTheme.spacing.lg).testTag(SITE_DATA_NOTE_TAG),
    )
}

private fun List<SiteData>.matching(query: String): List<SiteData> =
    if (query.isEmpty()) this else filter { it.site.contains(query, ignoreCase = true) }

/** How many sites show at first, and with each Show more. */
internal const val ROWS = 50

/** More sites than this can be searched. */
internal const val SEARCHABLE = 10
private val ICON_SIZE = 20.dp

internal const val SITE_DATA_NOTE_TAG = "site_data_note"
internal const val SITE_DATA_RETRY_TAG = "site_data_retry"
internal const val SITE_DATA_MORE_TAG = "site_data_more"

internal fun siteDataRowTag(site: String): String = "site_data_row_$site"
