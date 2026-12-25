package org.iloni.fetch.ui.downloads

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.downloads.DownloadItem
import org.iloni.fetch.ui.BulkAction
import org.iloni.fetch.ui.ItemSelection
import org.iloni.fetch.ui.consumeTaps
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.library.LibraryHeader
import org.iloni.fetch.ui.library.LibraryIconButton
import org.iloni.fetch.ui.library.LibraryPlaces
import org.iloni.fetch.ui.library.LibraryTitle
import org.iloni.fetch.ui.library.SHEET_TEXT_INSET

/** The sheet's title and Select, or while selecting, the way out of it and how many are chosen. */
@Composable
internal fun DownloadsHeader(
    selecting: Boolean,
    count: Int,
    canSelect: Boolean,
    onSelect: () -> Unit,
    onEndSelection: () -> Unit,
) {
    LibraryPlaces(key = selecting, value = count, modifier = Modifier.fillMaxWidth()) { isSelecting, chosen ->
        if (isSelecting) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LibraryIconButton(
                    icon = FetchIcons.Close,
                    contentDescription = stringResource(R.string.tabs_select_end),
                    onClick = onEndSelection,
                    modifier = Modifier.padding(start = FetchTheme.spacing.xs).testTag(DOWNLOAD_SELECT_END_TAG),
                )
                LibraryTitle(
                    text = pluralStringResource(R.plurals.tabs_selected, chosen, chosen),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        } else {
            LibraryHeader(title = stringResource(R.string.downloads_title), start = SHEET_TEXT_INSET) {
                if (canSelect) {
                    LibraryIconButton(
                        icon = FetchIcons.Select,
                        contentDescription = stringResource(R.string.downloads_select),
                        onClick = onSelect,
                        modifier = Modifier.testTag(DOWNLOAD_SELECT_TAG),
                    )
                }
            }
        }
    }
}

/**
 * What can be done with the chosen of [items], in the dock's place, as in the tab switcher. On its way out it keeps
 * showing what it last did.
 */
@Composable
internal fun DownloadsBulkBar(
    /** Every download that can be chosen. */
    items: List<DownloadItem>,
    selection: ItemSelection<Long>,
    onShare: (List<DownloadItem>) -> Unit,
    onDelete: (List<DownloadItem>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = FetchTheme.spacing
    val haptics = FetchTheme.haptics
    val active = selection.isActive
    val last = remember { arrayOf(items to emptyList<DownloadItem>()) }
    if (active) last[0] = items to items.filter { it.id in selection }
    val (listed, chosen) = last[0]
    val all = chosen.size == listed.size

    // On its way out it can still be tapped, as by the second of two quick taps.
    fun ifActive(action: () -> Unit) {
        if (selection.isActive) action()
    }
    Row(
        modifier
            .fillMaxWidth()
            .fetchGlassThick(FetchTheme.glass, FetchTheme.shapes.pill)
            .consumeTaps()
            .heightIn(min = spacing.pillHeight)
            .padding(horizontal = spacing.pillInset)
            .then(if (active) Modifier.testTag(DOWNLOAD_BULK_BAR_TAG) else Modifier.clearAndSetSemantics {}),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BulkAction(
            icon = if (all) FetchIcons.Deselect else FetchIcons.Select,
            label = stringResource(if (all) R.string.tabs_deselect else R.string.tabs_select_all),
            description = stringResource(if (all) R.string.tabs_deselect_description else R.string.tabs_select_all),
            onClick = {
                haptics.tabSwitch()
                selection.toggle(items.map { it.id })
            },
            modifier = Modifier.weight(1f).testTag(DOWNLOAD_SELECT_ALL_TAG),
        )
        BulkAction(
            icon = FetchIcons.Share,
            label = stringResource(R.string.downloads_share),
            description = stringResource(R.string.downloads_share_selected),
            onClick = { ifActive { onShare(chosen.filter { it.hasFile }) } },
            enabled = chosen.any { it.hasFile },
            modifier = Modifier.weight(1f).testTag(DOWNLOAD_BULK_SHARE_TAG),
        )
        BulkAction(
            icon = FetchIcons.Delete,
            label = stringResource(R.string.downloads_delete),
            description = stringResource(R.string.downloads_delete_selected),
            onClick = { ifActive { onDelete(chosen) } },
            enabled = chosen.isNotEmpty(),
            tint = FetchTheme.colors.destructive,
            modifier = Modifier.weight(1f).testTag(DOWNLOAD_BULK_DELETE_TAG),
        )
    }
}

const val DOWNLOAD_SELECT_TAG = "download_select"
const val DOWNLOAD_SELECT_END_TAG = "download_select_end"
const val DOWNLOAD_BULK_BAR_TAG = "download_bulk_bar"
const val DOWNLOAD_SELECT_ALL_TAG = "download_select_all"
const val DOWNLOAD_BULK_SHARE_TAG = "download_bulk_share"
const val DOWNLOAD_BULK_DELETE_TAG = "download_bulk_delete"
