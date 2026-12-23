package org.iloni.fetch.ui.browser

import android.text.format.Formatter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.iloni.fetch.R
import org.iloni.fetch.core.data.downloads.DownloadStatus
import org.iloni.fetch.downloads.DownloadItem
import org.iloni.fetch.downloads.DownloadNotice
import org.iloni.fetch.downloads.FetchDownloadManager
import org.iloni.fetch.ui.bar.AddressStandIn
import org.iloni.fetch.ui.bar.DownloadProgress
import org.iloni.fetch.ui.downloads.DownloadNotices
import org.iloni.fetch.ui.downloads.isNamed
import org.iloni.fetch.ui.downloads.rememberDownloadOpener
import org.iloni.fetch.ui.downloads.text

/** How far the downloads being saved are, for the bar's ring; null while there are none. */
@Composable
internal fun rememberDownloadProgress(downloads: FetchDownloadManager?): DownloadProgress? {
    val isSaving by (downloads?.isSaving ?: NothingSaved).collectAsStateWithLifecycle()
    if (downloads == null || !isSaving) return null
    val progress = remember(downloads) { DownloadProgress() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(downloads, progress, lifecycle) {
        val batch = mutableSetOf<Long>()
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // Not collected in composition: only the ring's drawing follows it.
            downloads.items.collect { items ->
                // One that finished still counts while others go on, so the ring never runs backwards for it.
                batch +=
                    items.filter { it.status == DownloadStatus.Running && it.systemDownloadId == null }.map { it.id }
                progress.fraction = downloadFraction(items.filter { it.id in batch })
            }
        }
    }
    return progress
}

/** How much of [items] has arrived, from 0 to 1, or null when a site did not say how much is coming. */
internal fun downloadFraction(items: List<DownloadItem>): Float? {
    val counted = items.filter { it.status == DownloadStatus.Running || it.status == DownloadStatus.Completed }
    if (counted.isEmpty() || counted.any { it.totalBytes <= 0 && it.status == DownloadStatus.Running }) return null
    val total = counted.sumOf { it.totalBytes.coerceAtLeast(0) }
    if (total == 0L) return null
    val arrived =
        counted.sumOf { if (it.status == DownloadStatus.Completed) it.totalBytes else it.bytesSoFar.coerceAtLeast(0) }
    return (arrived.toFloat() / total).coerceIn(0f, 1f)
}

/**
 * The notice [notices] has on the bar: what happened to which file, and what a tap does about it, which is
 * opening the file once it is whole and the list before that. Outside private browsing a private tab's
 * file is not named, nor opened from here.
 */
@Composable
internal fun downloadStandIn(
    notices: DownloadNotices?,
    downloads: FetchDownloadManager?,
    showsPrivate: Boolean,
    onOpenList: () -> Unit,
): AddressStandIn.Download? {
    if (notices == null || downloads == null) return null
    val open = rememberDownloadOpener(downloads)
    val (number, notice) = notices.shown ?: return null
    val context = LocalContext.current
    val named = notice.isNamed(showsPrivate)
    val finished = (notice as? DownloadNotice.Completed)?.item?.takeIf { named }
    return AddressStandIn.Download(
        number = number,
        stage =
            when (notice) {
                is DownloadNotice.Started -> AddressStandIn.Download.Stage.Started
                is DownloadNotice.Completed -> AddressStandIn.Download.Stage.Completed
                is DownloadNotice.Failed -> AddressStandIn.Download.Stage.Failed
            },
        title = if (named) notice.fileName else stringResource(R.string.downloads_notification_private),
        detail =
            when (notice) {
                is DownloadNotice.Started -> {
                    stringResource(R.string.downloads_status_running)
                }

                is DownloadNotice.Completed -> {
                    val size = Formatter.formatShortFileSize(context, notice.item.totalBytes)
                    stringResource(R.string.downloads_notification_done, size)
                }

                is DownloadNotice.Failed -> {
                    stringResource(R.string.downloads_notification_failed)
                }
            },
        said = notice.text(context, showsPrivate),
        opensFile = finished != null,
        onClick = {
            notices.dismiss()
            if (finished != null) open(finished) else onOpenList()
        },
        onDismiss = notices::dismiss,
    )
}

private val NothingSaved: StateFlow<Boolean> = MutableStateFlow(false)
