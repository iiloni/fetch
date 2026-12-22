package org.iloni.fetch.ui.downloads

import android.content.ActivityNotFoundException
import android.content.Context
import android.text.format.Formatter
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import org.iloni.fetch.R
import org.iloni.fetch.core.data.downloads.DownloadStatus
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.downloads.DownloadItem
import org.iloni.fetch.downloads.FetchDownloadManager
import org.iloni.fetch.downloads.extensionOf
import org.iloni.fetch.ui.library.LibraryEmptyState
import org.iloni.fetch.ui.library.LibraryHeader
import org.iloni.fetch.ui.library.LibraryIconButton
import org.iloni.fetch.ui.library.LibrarySheetSurface
import java.util.Locale

/**
 * The Downloads sheet bound to [downloads]: it follows the list, keeping any download an earlier
 * version left to the system in step while it is shown, and opens a finished file in the app the user picks for its type. The host
 * decides how the sheet is presented, as with the library sheets.
 */
@Composable
fun DownloadsSheet(
    downloads: FetchDownloadManager,
    modifier: Modifier = Modifier,
) {
    val items by downloads.items.collectAsStateWithLifecycle(initialValue = null)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(downloads) { downloads.track() }
    DownloadsSheetContent(
        items = items,
        onOpen = { item ->
            scope.launch {
                val intent = downloads.openIntent(item)
                if (intent == null) {
                    Toast.makeText(context, R.string.downloads_file_missing, Toast.LENGTH_SHORT).show()
                } else {
                    context.startViewer(intent)
                }
            }
        },
        onCancel = downloads::cancel,
        onRemove = downloads::remove,
        modifier = modifier,
    )
}

/**
 * The Downloads sheet's content: each download with its name, size and status, a finished one
 * opening on a tap, and a control to cancel an unfinished download or remove a finished one
 * from the list. [items] is null while the list loads.
 */
@Composable
fun DownloadsSheetContent(
    items: List<DownloadItem>?,
    onOpen: (DownloadItem) -> Unit,
    onCancel: (DownloadItem) -> Unit,
    onRemove: (DownloadItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = FetchTheme.haptics
    LibrarySheetSurface(modifier = modifier) {
        LibraryHeader(title = stringResource(R.string.downloads_title)) {}
        when {
            items == null -> {
                Unit
            }

            items.isEmpty() -> {
                LibraryEmptyState(text = stringResource(R.string.downloads_empty))
            }

            else -> {
                val motion = FetchTheme.motion
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().testTag(DOWNLOADS_LIST_TAG),
                    contentPadding = PaddingValues(bottom = FetchTheme.spacing.sm),
                ) {
                    items(items, key = { it.id }) { item ->
                        DownloadRow(
                            item = item,
                            onOpen = onOpen,
                            onCancel = {
                                haptics.reject()
                                onCancel(item)
                            },
                            onRemove = {
                                haptics.reject()
                                onRemove(item)
                            },
                            modifier =
                                Modifier.animateItem(
                                    fadeInSpec = motion.quick(),
                                    placementSpec = motion.sheet(),
                                    fadeOutSpec = motion.quick(),
                                ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadRow(
    item: DownloadItem,
    onOpen: (DownloadItem) -> Unit,
    onCancel: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val type = FetchTheme.typography
    val context = LocalContext.current
    val unfinished = !item.status.isFinished
    val completed = item.status == DownloadStatus.Completed
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = ROW_HEIGHT)
                .then(if (completed) Modifier.clickable { onOpen(item) } else Modifier)
                .padding(start = FetchTheme.spacing.gutter, end = FetchTheme.spacing.xs)
                .testTag(DOWNLOAD_ROW_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FileBadge(item.fileName)
        Spacer(Modifier.width(FetchTheme.spacing.md))
        Column(
            modifier = Modifier.weight(1f).padding(vertical = FetchTheme.spacing.sm),
            verticalArrangement = Arrangement.spacedBy(FetchTheme.spacing.xxs),
        ) {
            Text(
                text = item.fileName,
                style = type.body,
                color = colors.content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (item.isPrivate) {
                    Text(
                        text = stringResource(R.string.downloads_private),
                        style = type.caption,
                        color = colors.onPrivateAccent,
                        modifier =
                            Modifier
                                .background(colors.privateAccent, FetchTheme.shapes.control)
                                .padding(horizontal = FetchTheme.spacing.sm, vertical = FetchTheme.spacing.xxs),
                    )
                    Spacer(Modifier.width(FetchTheme.spacing.sm))
                }
                Text(
                    text = subtitle(context, item),
                    style = type.bodySmall,
                    color =
                        when (item.status) {
                            DownloadStatus.Completed -> colors.accent
                            DownloadStatus.Failed -> colors.destructive
                            else -> colors.contentMuted
                        },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (item.status == DownloadStatus.Running || item.status == DownloadStatus.Pending) {
                val fraction = item.fraction
                val progressModifier = Modifier.fillMaxWidth().padding(top = FetchTheme.spacing.xxs)
                if (fraction != null) {
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = progressModifier,
                        color = colors.accent,
                        trackColor = colors.secondary,
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = progressModifier,
                        color = colors.accent,
                        trackColor = colors.secondary,
                    )
                }
            }
        }
        if (unfinished) {
            LibraryIconButton(
                icon = R.drawable.ic_library_close,
                contentDescription = stringResource(R.string.downloads_cancel_one, item.fileName),
                onClick = onCancel,
                tint = colors.contentMuted,
            )
        } else {
            LibraryIconButton(
                icon = R.drawable.ic_library_delete,
                contentDescription = stringResource(R.string.downloads_remove_one, item.fileName),
                onClick = onRemove,
                tint = colors.contentMuted,
            )
        }
    }
}

/** The file's extension in a small tile, so types tell apart at a glance. */
@Composable
private fun FileBadge(
    fileName: String,
    modifier: Modifier = Modifier,
) {
    val extension =
        extensionOf(fileName)
            ?.take(MAX_BADGE_CHARS)
            ?.uppercase(Locale.ROOT)
            .orEmpty()
    Box(
        modifier =
            modifier
                .size(BADGE_SIZE)
                .background(FetchTheme.colors.accentSubtle, FetchTheme.shapes.control),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = extension, style = FetchTheme.typography.caption, color = FetchTheme.colors.accent, maxLines = 1)
    }
}

private val DownloadItem.fraction: Float?
    get() = if (totalBytes > 0 && bytesSoFar >= 0) (bytesSoFar.toFloat() / totalBytes).coerceIn(0f, 1f) else null

/**
 * "1.2 MB of 4.0 MB · Downloading", or "1.2 MB · Downloading" when the site did not say how much
 * is coming; "4.0 MB · Done"; or the status alone.
 */
private fun subtitle(
    context: Context,
    item: DownloadItem,
): String {
    val status = context.getString(item.status.label)
    val size =
        when {
            item.status == DownloadStatus.Running && item.bytesSoFar >= 0 && item.totalBytes > 0 -> {
                context.getString(
                    R.string.downloads_progress,
                    Formatter.formatShortFileSize(context, item.bytesSoFar),
                    Formatter.formatShortFileSize(context, item.totalBytes),
                )
            }

            item.totalBytes > 0 -> {
                Formatter.formatShortFileSize(context, item.totalBytes)
            }

            item.status == DownloadStatus.Running && item.bytesSoFar > 0 -> {
                Formatter.formatShortFileSize(context, item.bytesSoFar)
            }

            else -> {
                null
            }
        }
    return if (size == null) status else context.getString(R.string.downloads_subtitle, size, status)
}

@get:StringRes
private val DownloadStatus.label: Int
    get() =
        when (this) {
            DownloadStatus.Pending -> R.string.downloads_status_pending
            DownloadStatus.Running -> R.string.downloads_status_running
            DownloadStatus.Paused -> R.string.downloads_status_paused
            DownloadStatus.Completed -> R.string.downloads_status_completed
            DownloadStatus.Failed -> R.string.downloads_status_failed
            DownloadStatus.Cancelled -> R.string.downloads_status_cancelled
        }

private fun Context.startViewer(intent: android.content.Intent) {
    try {
        startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, R.string.downloads_open_failed, Toast.LENGTH_SHORT).show()
    } catch (_: SecurityException) {
        Toast.makeText(this, R.string.downloads_open_failed, Toast.LENGTH_SHORT).show()
    }
}

const val DOWNLOADS_LIST_TAG = "downloads_list"
const val DOWNLOAD_ROW_TAG = "download_row"

private val ROW_HEIGHT = 64.dp
private val BADGE_SIZE = 40.dp
private const val MAX_BADGE_CHARS = 4

@Preview
@Composable
private fun DownloadsSheetPreview() {
    FetchTheme {
        DownloadsSheetContent(
            items =
                listOf(
                    DownloadItem(3, "slides.pdf", "application/pdf", DownloadStatus.Running, 4_000_000, 1_200_000),
                    DownloadItem(2, "photo.jpg", "image/jpeg", DownloadStatus.Completed, 2_400_000),
                    DownloadItem(1, "archive.zip", "application/zip", DownloadStatus.Failed, -1),
                ),
            onOpen = {},
            onCancel = {},
            onRemove = {},
        )
    }
}
