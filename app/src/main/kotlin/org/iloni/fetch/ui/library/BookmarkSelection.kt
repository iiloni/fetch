package org.iloni.fetch.ui.library

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import org.iloni.fetch.R
import org.iloni.fetch.core.data.bookmarks.Bookmark
import org.iloni.fetch.core.data.bookmarks.BookmarkFolder
import org.iloni.fetch.core.data.bookmarks.BookmarkReach
import org.iloni.fetch.core.data.bookmarks.BookmarkTree
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.BulkAction
import org.iloni.fetch.ui.ItemSelection
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.prompts.ActionEmphasis
import org.iloni.fetch.ui.prompts.PromptAction
import org.iloni.fetch.ui.prompts.PromptDialog
import org.iloni.fetch.ui.shareSheet

/** A folder's or a bookmark's key in the list and in a selection. */
internal fun folderKey(id: Long) = "folder:$id"

internal fun bookmarkKey(id: Long) = "bookmark:$id"

/** The [folders] and [bookmarks] chosen in the sheet, which are in [tree]. */
internal class ChosenBookmarks(
    tree: BookmarkTree,
    val folders: List<BookmarkFolder>,
    val bookmarks: List<Bookmark>,
) {
    val isEmpty: Boolean get() = folders.isEmpty() && bookmarks.isEmpty()
    val count: Int get() = folders.size + bookmarks.size
    val keys: Set<String> get() =
        folders.mapTo(mutableSetOf()) { folderKey(it.id) } + bookmarks.map { bookmarkKey(it.id) }

    /** With all that is in the folders. */
    val reach: BookmarkReach by lazy { tree.reach(folders, bookmarks) }

    /** The one folder they are all directly in, null for the top level. [areTogether] says whether there is one. */
    val parentId: Long? get() = parents.singleOrNull()
    val areTogether: Boolean get() = parents.size == 1
    private val parents: Set<Long?> by lazy {
        folders.mapTo(mutableSetOf()) { it.parentId }.apply { bookmarks.mapTo(this) { it.folderId } }
    }
}

/** What can be done with what is [chosen] of the rows with the [keys]. */
@Composable
internal fun BookmarksBulkBar(
    keys: List<String>,
    chosen: ChosenBookmarks,
    selection: ItemSelection<String>,
    onMove: () -> Unit,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // As the bar itself does on its way out.
    val last = remember { arrayOf(chosen) }
    if (selection.isActive) last[0] = chosen
    val hasPages = last[0].reach.bookmarks.isNotEmpty()
    LibraryBulkBar(
        items = keys,
        idOf = { it },
        selection = selection,
        tag = BOOKMARK_BULK_BAR_TAG,
        allTag = BOOKMARK_SELECT_ALL_TAG,
        modifier = modifier,
    ) { chosenKeys, ifActive ->
        BulkAction(
            icon = FetchIcons.Folder,
            label = stringResource(R.string.bookmarks_move),
            description = stringResource(R.string.bookmarks_move_selected),
            onClick = { ifActive(onMove) },
            enabled = chosenKeys.isNotEmpty(),
            modifier = Modifier.weight(1f).testTag(BOOKMARK_BULK_MOVE_TAG),
        )
        BulkAction(
            icon = FetchIcons.Tabs,
            label = stringResource(R.string.bookmarks_open),
            description = stringResource(R.string.bookmarks_open_selected),
            onClick = { ifActive(onOpen) },
            enabled = hasPages,
            modifier = Modifier.weight(1f).testTag(BOOKMARK_BULK_OPEN_TAG),
        )
        BulkAction(
            icon = FetchIcons.Share,
            label = stringResource(R.string.bookmarks_share),
            description = stringResource(R.string.bookmarks_share_selected),
            onClick = { ifActive(onShare) },
            enabled = hasPages,
            modifier = Modifier.weight(1f).testTag(BOOKMARK_BULK_SHARE_TAG),
        )
        BulkAction(
            icon = FetchIcons.Delete,
            label = stringResource(R.string.bookmarks_delete),
            description = stringResource(R.string.bookmarks_delete_selected),
            onClick = { ifActive(onDelete) },
            enabled = chosenKeys.isNotEmpty(),
            tint = FetchTheme.colors.destructive,
            modifier = Modifier.weight(1f).testTag(BOOKMARK_BULK_DELETE_TAG),
        )
    }
}

/** Before several bookmarks or folders go, which never come back: says how many, with all in the folders. */
@Composable
internal fun DeleteBookmarksDialog(
    chosen: ChosenBookmarks,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    PromptDialog(
        title = stringResource(R.string.bookmarks_folder_delete_title, countsText(chosen.reach.counts)),
        body =
            stringResource(
                if (chosen.folders.isEmpty()) {
                    R.string.bookmarks_delete_selected_body
                } else {
                    R.string.bookmarks_delete_selected_folders_body
                },
            ),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(BOOKMARKS_DELETE_DIALOG_TAG),
        actions = {
            PromptAction(stringResource(R.string.library_cancel), onDismiss)
            PromptAction(
                text = stringResource(R.string.bookmarks_delete),
                onClick = onDelete,
                modifier = Modifier.testTag(BOOKMARKS_DELETE_CONFIRM_TAG),
                emphasis = ActionEmphasis.Destructive,
            )
        },
    )
}

/** Before [count] tabs open at once, which a folder can hold more of than anyone meant to. */
@Composable
internal fun OpenManyDialog(
    count: Int,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
) {
    PromptDialog(
        title = pluralStringResource(R.plurals.bookmarks_open_many_title, count, count),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(BOOKMARKS_OPEN_DIALOG_TAG),
        actions = {
            PromptAction(stringResource(R.string.library_cancel), onDismiss)
            PromptAction(
                text = stringResource(R.string.bookmarks_open),
                onClick = onOpen,
                modifier = Modifier.testTag(BOOKMARKS_OPEN_CONFIRM_TAG),
                emphasis = ActionEmphasis.Primary,
            )
        },
    )
}

/** Hands the addresses of [bookmarks] to Android's share sheet, as text. */
internal fun shareBookmarks(
    context: Context,
    bookmarks: List<Bookmark>,
) {
    val urls = sharedUrls(bookmarks.map { it.url })
    if (urls.isEmpty()) {
        Toast.makeText(context.applicationContext, R.string.bookmarks_share_too_long, Toast.LENGTH_LONG).show()
        return
    }
    val send =
        Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, urls.joinToString("\n"))
            bookmarks.singleOrNull()?.let { if (it.title.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, it.title) }
        }
    val said =
        try {
            context.startActivity(shareSheet(context, send, R.string.bookmarks_share))
            val isCut = urls.size < bookmarks.distinctBy { it.url }.size
            if (isCut) {
                context.resources.getQuantityString(R.plurals.bookmarks_share_limit, urls.size, urls.size)
            } else {
                return
            }
        } catch (_: ActivityNotFoundException) {
            context.getString(R.string.downloads_share_none)
        }
    Toast.makeText(context.applicationContext, said, Toast.LENGTH_LONG).show()
}

/** As many of [urls], each once, as fit in one message between apps, which Android limits to 1 MB for all at a time. */
internal fun sharedUrls(urls: List<String>): List<String> {
    var length = 0
    return urls.distinct().filter { url ->
        val fits = length + url.length + 1 <= MAX_SHARED_TEXT
        if (fits) length += url.length + 1
        fits
    }
}

/** In characters, of two bytes each. An address from a file has fewer. */
internal const val MAX_SHARED_TEXT = 100_000

/** The most tabs that open without asking. */
internal const val MAX_TABS_UNASKED = 15

internal const val BOOKMARK_SELECT_TAG = "bookmark_select"
internal const val BOOKMARK_SELECT_END_TAG = "bookmark_select_end"
internal const val BOOKMARK_BULK_BAR_TAG = "bookmark_bulk_bar"
internal const val BOOKMARK_SELECT_ALL_TAG = "bookmark_select_all"
internal const val BOOKMARK_BULK_MOVE_TAG = "bookmark_bulk_move"
internal const val BOOKMARK_BULK_OPEN_TAG = "bookmark_bulk_open"
internal const val BOOKMARK_BULK_SHARE_TAG = "bookmark_bulk_share"
internal const val BOOKMARK_BULK_DELETE_TAG = "bookmark_bulk_delete"
internal const val BOOKMARKS_DELETE_DIALOG_TAG = "bookmarks_delete_dialog"
internal const val BOOKMARKS_DELETE_CONFIRM_TAG = "bookmarks_delete_confirm"
internal const val BOOKMARKS_OPEN_DIALOG_TAG = "bookmarks_open_dialog"
internal const val BOOKMARKS_OPEN_CONFIRM_TAG = "bookmarks_open_confirm"
