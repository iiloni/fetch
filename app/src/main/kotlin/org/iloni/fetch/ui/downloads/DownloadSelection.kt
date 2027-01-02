package org.iloni.fetch.ui.downloads

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.downloads.DownloadItem
import org.iloni.fetch.ui.BulkAction
import org.iloni.fetch.ui.ItemSelection
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.library.LibraryBulkBar
import org.iloni.fetch.ui.library.LibraryHeader
import org.iloni.fetch.ui.library.LibraryIconButton
import org.iloni.fetch.ui.library.LibrarySelectionHeader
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
    LibrarySelectionHeader(selecting, count, onEndSelection, endTag = DOWNLOAD_SELECT_END_TAG) {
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

/** What can be done with the chosen of [items]. */
@Composable
internal fun DownloadsBulkBar(
    /** Every download that can be chosen. */
    items: List<DownloadItem>,
    selection: ItemSelection<Long>,
    onShare: (List<DownloadItem>) -> Unit,
    onDelete: (List<DownloadItem>) -> Unit,
    modifier: Modifier = Modifier,
) {
    LibraryBulkBar(
        items = items,
        idOf = { it.id },
        selection = selection,
        tag = DOWNLOAD_BULK_BAR_TAG,
        allTag = DOWNLOAD_SELECT_ALL_TAG,
        modifier = modifier,
    ) { chosen, ifActive ->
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
