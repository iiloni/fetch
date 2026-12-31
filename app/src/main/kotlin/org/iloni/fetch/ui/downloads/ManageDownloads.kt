package org.iloni.fetch.ui.downloads

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.iloni.fetch.R
import org.iloni.fetch.downloads.DeletionResult
import org.iloni.fetch.downloads.DownloadItem
import org.iloni.fetch.downloads.FetchDownloadManager
import org.iloni.fetch.downloads.RenameResult
import org.iloni.fetch.downloads.SharedFile
import org.iloni.fetch.downloads.renamedFileName
import org.iloni.fetch.ui.shareSheet

/** What the Downloads sheet can do to what it lists. */
@Immutable
class DownloadActions(
    val onOpen: (DownloadItem) -> Unit = {},
    val onCancel: (DownloadItem) -> Unit = {},
    val onShare: (List<DownloadItem>) -> Unit = {},
    /** Deletes the files of those that have one and takes them all off the list. Returns the ids of any that stay. */
    val onDelete: suspend (List<DownloadItem>) -> Set<Long> = { emptySet() },
    /** Renames a download to what the user typed. */
    val onRename: suspend (item: DownloadItem, typed: String) -> RenameResult = { _, _ -> RenameResult.Failed },
)

/** Those of [downloads], which say so when something does not go as asked. */
@Composable
internal fun rememberDownloadActions(downloads: FetchDownloadManager): DownloadActions {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val open = rememberDownloadOpener(downloads)
    return remember(downloads, context, scope, open) {
        DownloadActions(
            onOpen = open,
            onCancel = downloads::cancel,
            onShare = { items -> scope.launch { context.share(items.size, downloads.files(items.take(MAX_SHARED))) } },
            // Both go on to their end once begun, and so does saying what came of them, though the sheet has closed.
            onDelete = { items ->
                withContext(NonCancellable) {
                    val result = downloads.delete(items)
                    deletionTexts(context, result).forEach(context::toast)
                    (result.kept + result.stillListed).mapTo(mutableSetOf()) { it.id }
                }
            },
            onRename = { item, typed ->
                withContext(NonCancellable) {
                    val result = downloads.rename(item, typed)
                    renameText(context, result, asked = renamedFileName(typed, item.fileName))?.let(context::toast)
                    result
                }
            },
        )
    }
}

/** What did not go as asked in deleting downloads, and nothing about those that are simply gone. */
internal fun deletionTexts(
    context: Context,
    result: DeletionResult,
): List<String> {
    fun text(
        items: List<DownloadItem>,
        one: Int,
        many: Int,
    ): String? =
        when (items.size) {
            0 -> null
            1 -> context.getString(one, items.single().fileName)
            else -> context.resources.getQuantityString(many, items.size, items.size)
        }
    return listOfNotNull(
        text(result.kept, R.string.downloads_delete_failed_one, R.plurals.downloads_delete_failed),
        text(result.missing, R.string.downloads_delete_missing_one, R.plurals.downloads_delete_missing),
    )
}

/** Anything about [result] that the list and the dialog do not show. */
private fun renameText(
    context: Context,
    result: RenameResult,
    asked: String?,
): String? =
    when (result) {
        is RenameResult.Renamed -> {
            result.fileName.takeIf { it != asked }?.let { context.getString(R.string.downloads_renamed_as, it) }
        }

        // The dialog stays open for another, and says so.
        RenameResult.NameTaken -> {
            null
        }

        RenameResult.Missing -> {
            context.getString(R.string.downloads_file_missing)
        }

        RenameResult.Failed -> {
            context.getString(R.string.downloads_rename_failed)
        }
    }

/** Hands the [files] that are left of the [asked] downloads to Android's share sheet. */
private fun Context.share(
    asked: Int,
    files: List<SharedFile>,
) {
    if (files.isEmpty()) {
        toast(resources.getQuantityString(R.plurals.downloads_share_missing, asked, asked))
        return
    }
    try {
        startActivity(shareDownloadsIntent(this, files))
    } catch (_: ActivityNotFoundException) {
        toast(getString(R.string.downloads_share_none))
        return
    } catch (_: SecurityException) {
        toast(getString(R.string.downloads_share_none))
        return
    }
    val missing = minOf(asked, MAX_SHARED) - files.size
    when {
        asked > MAX_SHARED -> toast(getString(R.string.downloads_share_limit, MAX_SHARED))
        missing > 0 -> toast(resources.getQuantityString(R.plurals.downloads_share_missing, missing, missing))
    }
}

/** Offers [files] to other apps; only the one the user picks may read them. */
internal fun shareDownloadsIntent(
    context: Context,
    files: List<SharedFile>,
): Intent {
    val addresses = files.map { it.uri }
    val send =
        if (addresses.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, addresses.single())
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(addresses))
        }
    send.type = commonType(files.map { it.mimeType })
    // Grants go by the clip, and the share sheet draws its preview from it.
    send.clipData = clipOf(context, addresses, send.type)
    send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    return shareSheet(context, send, R.string.downloads_share_chooser)
}

private fun clipOf(
    context: Context,
    addresses: List<Uri>,
    type: String?,
): ClipData {
    val label = context.getString(R.string.downloads_title)
    val clip = ClipData(label, arrayOf(type), ClipData.Item(addresses.first()))
    addresses.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
    return clip
}

/** The one type of [types], what they have in common ("image" of several kinds), or any. */
internal fun commonType(types: List<String>): String {
    types.distinct().singleOrNull()?.let { return it }
    val family = types.map { it.substringBefore('/') }.distinct().singleOrNull() ?: return "*/*"
    return "$family/*"
}

private fun Context.toast(text: String) = Toast.makeText(applicationContext, text, Toast.LENGTH_LONG).show()

/** Every file is an address in one message to the share sheet, and Android has a limit to those. */
internal const val MAX_SHARED = 500
