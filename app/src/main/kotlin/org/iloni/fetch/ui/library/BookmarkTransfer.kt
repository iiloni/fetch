package org.iloni.fetch.ui.library

import android.content.ActivityNotFoundException
import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import org.iloni.fetch.R
import org.iloni.fetch.core.data.bookmarks.BookmarkFileException
import org.iloni.fetch.core.data.bookmarks.BookmarkFileFormat
import org.iloni.fetch.core.data.bookmarks.BookmarkFiles
import org.iloni.fetch.core.data.bookmarks.BookmarkImportSummary
import org.iloni.fetch.core.data.bookmarks.BookmarkRepository
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.prompts.ActionEmphasis
import org.iloni.fetch.ui.prompts.PromptAction
import org.iloni.fetch.ui.prompts.PromptDialog
import java.io.FileNotFoundException
import java.time.LocalDate

/** How far an import or export has come, which a dialog over the sheet shows from its start to its result. */
internal sealed interface TransferState {
    data object Importing : TransferState

    data object Exporting : TransferState

    data class Imported(
        val summary: BookmarkImportSummary,
    ) : TransferState

    data class Exported(
        val bookmarks: Int,
    ) : TransferState

    data class ImportFailed(
        val reason: BookmarkFileException.Reason?,
    ) : TransferState

    data object ExportFailed : TransferState

    /** The device has no app to choose a file with. */
    data object NoPicker : TransferState
}

/**
 * Reads bookmarks from the document the user picked, or writes them to one. Off the main thread, one at a
 * time, and all or nothing: leaving or cancelling an import adds nothing, and an export cut short
 * leaves no half a file behind.
 */
@Stable
internal class BookmarkTransfer(
    private val scope: CoroutineScope,
    private val bookmarks: BookmarkRepository,
    private val resolver: ContentResolver,
) {
    var state by mutableStateOf<TransferState?>(null)
        private set
    private var job: Job? = null

    fun import(document: Uri) =
        run(TransferState.Importing, failed = { TransferState.ImportFailed((it as? BookmarkFileException)?.reason) }) {
            val imported =
                runInterruptible(Dispatchers.IO) {
                    val input = resolver.openInputStream(document) ?: throw FileNotFoundException()
                    input.use { BookmarkFiles.read(it, ::isBookmarkableAddress) }
                }
            TransferState.Imported(bookmarks.import(imported))
        }

    fun export(
        document: Uri,
        format: BookmarkFileFormat,
    ) = run(TransferState.Exporting, failed = { TransferState.ExportFailed }) {
        var isStarted = false
        try {
            val tree = bookmarks.tree().first()
            runInterruptible(Dispatchers.IO) {
                // Truncated: the user may have picked a longer file to write over.
                val output = resolver.openOutputStream(document, "wt") ?: throw FileNotFoundException()
                isStarted = true
                output.use { BookmarkFiles.write(tree, format, it) }
            }
            TransferState.Exported(tree.bookmarks.size)
        } catch (error: Exception) {
            withContext(NonCancellable + Dispatchers.IO) {
                // The picker has made a new file already; one with something in it is the user's own.
                if (isStarted || isEmpty(document)) discard(document)
            }
            throw error
        }
    }

    fun failToPick() {
        state = TransferState.NoPicker
    }

    /** Stops what is under way, or puts its result away. */
    fun dismiss() {
        job?.cancel()
        state = null
    }

    private fun run(
        started: TransferState,
        failed: (Exception) -> TransferState,
        block: suspend () -> TransferState,
    ) {
        job?.cancel()
        state = started
        job =
            scope.launch {
                val result =
                    try {
                        block()
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        // A document's provider is another app, and may throw anything.
                        Log.w(LOG_TAG, "Bookmark transfer failed", error)
                        failed(error)
                    }
                // Dismissed as it ended: the dialog is gone, or stands for the next one by now.
                ensureActive()
                state = result
            }
    }

    private fun isEmpty(document: Uri): Boolean =
        try {
            resolver.query(document, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
                it.moveToFirst() && !it.isNull(0) && it.getLong(0) == 0L
            } ?: false
        } catch (error: Exception) {
            Log.w(LOG_TAG, "Could not tell whether a file is empty", error)
            false
        }

    private fun discard(document: Uri) {
        try {
            DocumentsContract.deleteDocument(resolver, document)
        } catch (error: Exception) {
            Log.w(LOG_TAG, "Could not delete a file cut short", error)
        }
    }
}

/** What opens Android's document picker for a [BookmarkTransfer]. */
internal class BookmarkPickers(
    val onImport: () -> Unit,
    val onExport: (BookmarkFileFormat) -> Unit,
)

@Composable
internal fun rememberBookmarkTransfer(bookmarks: BookmarkRepository): BookmarkTransfer {
    val scope = rememberCoroutineScope()
    val resolver = LocalContext.current.contentResolver
    return remember(scope, bookmarks, resolver) { BookmarkTransfer(scope, bookmarks, resolver) }
}

@Composable
internal fun rememberBookmarkPickers(transfer: BookmarkTransfer): BookmarkPickers {
    // Without a document the picker was closed, and nothing changes.
    val import =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { document ->
            if (document != null) transfer.import(document)
        }
    val exports = BookmarkFileFormat.entries.associateWith { rememberExportLauncher(transfer, it) }
    return BookmarkPickers(
        onImport = { transfer.pick { import.launch(IMPORT_TYPES) } },
        onExport = { format ->
            transfer.pick { exports.getValue(format).launch("fetch-bookmarks-${LocalDate.now()}.${format.extension}") }
        },
    )
}

@Composable
private fun rememberExportLauncher(
    transfer: BookmarkTransfer,
    format: BookmarkFileFormat,
): ManagedActivityResultLauncher<String, Uri?> =
    rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(format.mimeType)) { document ->
        if (document != null) transfer.export(document, format)
    }

private fun BookmarkTransfer.pick(launch: () -> Unit) {
    try {
        launch()
    } catch (_: ActivityNotFoundException) {
        failToPick()
    }
}

/** Follows [transfer] from its start to its result, which stays until it is read. */
@Composable
internal fun BookmarkTransferDialog(transfer: BookmarkTransfer) {
    val state = transfer.state ?: return
    val working = state == TransferState.Importing || state == TransferState.Exporting
    PromptDialog(
        title = stringResource(state.title),
        body = if (working) null else state.message(),
        // Only its button stops one that is under way, not a stray tap or Back.
        onDismissRequest = { if (!working) transfer.dismiss() },
        modifier = Modifier.testTag(BOOKMARK_TRANSFER_TAG),
        actions = {
            PromptAction(
                text = stringResource(if (working) R.string.library_cancel else R.string.bookmarks_transfer_done),
                onClick = transfer::dismiss,
                emphasis = if (working) ActionEmphasis.Quiet else ActionEmphasis.Primary,
            )
        },
    ) {
        if (working) {
            Spacer(Modifier.height(FetchTheme.spacing.lg))
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
                color = FetchTheme.colors.accent,
                trackColor = FetchTheme.colors.accentSubtle,
            )
        }
    }
}

private val TransferState.title: Int
    get() =
        when (this) {
            TransferState.Importing -> R.string.bookmarks_importing
            TransferState.Exporting -> R.string.bookmarks_exporting
            is TransferState.Imported -> R.string.bookmarks_imported
            is TransferState.Exported -> R.string.bookmarks_exported
            is TransferState.ImportFailed -> R.string.bookmarks_import_failed
            TransferState.ExportFailed -> R.string.bookmarks_export_failed
            TransferState.NoPicker -> R.string.bookmarks_no_picker
        }

@Composable
private fun TransferState.message(): String =
    when (this) {
        TransferState.Importing, TransferState.Exporting -> {
            ""
        }

        is TransferState.Imported -> {
            summaryText(summary)
        }

        is TransferState.Exported -> {
            pluralStringResource(R.plurals.bookmarks_exported_body, bookmarks, bookmarks)
        }

        is TransferState.ImportFailed -> {
            stringResource(
                when (reason) {
                    BookmarkFileException.Reason.Unrecognized -> R.string.bookmarks_import_unrecognized
                    BookmarkFileException.Reason.TooLarge -> R.string.bookmarks_import_too_large
                    BookmarkFileException.Reason.NewerVersion -> R.string.bookmarks_import_newer
                    BookmarkFileException.Reason.Unreadable, null -> R.string.bookmarks_import_unreadable
                },
            )
        }

        TransferState.ExportFailed -> {
            stringResource(R.string.bookmarks_export_failed_body)
        }

        TransferState.NoPicker -> {
            stringResource(R.string.bookmarks_no_picker_body)
        }
    }

/** What was added, then what was not and why, a line each. */
@Composable
private fun summaryText(summary: BookmarkImportSummary): String =
    with(summary) {
        listOfNotNull(
            pluralStringResource(R.plurals.bookmarks_import_added, added, added),
            foldersAdded.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.bookmarks_import_folders, it, it) },
            alreadySaved.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.bookmarks_import_known, it, it) },
            unsupported.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.bookmarks_import_unsupported, it, it) },
        ).joinToString("\n")
    }

/**
 * What the picker offers: providers disagree on what a bookmark file is, and some do not know at all.
 * Whatever is picked is told by what is in it.
 */
private val IMPORT_TYPES = arrayOf("text/*", "application/json", "application/xhtml+xml", "application/octet-stream")

private const val LOG_TAG = "FetchBookmarkTransfer"

internal const val BOOKMARK_TRANSFER_TAG = "bookmark_transfer"
