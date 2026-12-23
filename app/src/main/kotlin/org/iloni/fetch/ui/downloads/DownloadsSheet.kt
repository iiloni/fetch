package org.iloni.fetch.ui.downloads

import android.content.ActivityNotFoundException
import android.content.Context
import android.text.format.Formatter
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.iloni.fetch.R
import org.iloni.fetch.core.data.downloads.DownloadStatus
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.downloads.DownloadItem
import org.iloni.fetch.downloads.FetchDownloadManager
import org.iloni.fetch.downloads.extensionOf
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.library.LibraryEmptyState
import org.iloni.fetch.ui.library.LibraryHeader
import org.iloni.fetch.ui.library.LibraryIconButton
import org.iloni.fetch.ui.library.LibraryListSheet
import org.iloni.fetch.ui.library.LibraryPlaces
import org.iloni.fetch.ui.library.RowFocus
import org.iloni.fetch.ui.library.SHEET_TEXT_INSET
import org.iloni.fetch.ui.library.TILE_GAP
import org.iloni.fetch.ui.library.TileCorners
import org.iloni.fetch.ui.library.dissolvingEdges
import org.iloni.fetch.ui.library.foldUp
import org.iloni.fetch.ui.library.inheritsFocus
import org.iloni.fetch.ui.library.libraryTile
import org.iloni.fetch.ui.library.rememberRowFocus
import org.iloni.fetch.ui.library.rowMotion
import org.iloni.fetch.ui.library.tileTitleLines
import org.iloni.fetch.ui.library.unfoldBelow
import java.util.Locale

/**
 * The Downloads sheet bound to [downloads]: it follows the list, keeping any download an earlier
 * version left to the system in step while it is shown, and opens a finished file in the app the
 * user picks for its type. The host decides how the sheet is presented, as with the library sheets.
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
 *
 * It comes anew several times a second while files arrive. The list is only composed again when more
 * than their bytes have changed; those are read by the one row they are for.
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
    val latest = rememberUpdatedState(items)
    val rows by remember { derivedStateOf { latest.value?.map { it.copy(bytesSoFar = -1) } } }
    val byId = remember { derivedStateOf { latest.value.orEmpty().associateBy { it.id } } }
    val open by rememberUpdatedState(onOpen)
    val cancel by rememberUpdatedState(onCancel)
    val remove by rememberUpdatedState(onRemove)
    val rowFocus = rememberRowFocus()
    val actions =
        remember(haptics, rowFocus) {
            DownloadRowActions(
                live = { row -> byId.value[row.id] ?: row },
                onOpen = { open(it) },
                onCancel = {
                    haptics.reject()
                    cancel(it)
                },
                onRemove = { item ->
                    haptics.reject()
                    rowFocus.leaves(item.id, latest.value.orEmpty().map { it.id })
                    remove(item)
                },
            )
        }
    LibraryListSheet(
        modifier = modifier,
        header = { LibraryHeader(title = stringResource(R.string.downloads_title), start = SHEET_TEXT_INSET) {} },
    ) { padding ->
        rows?.let { all ->
            LibraryPlaces(key = all.isEmpty(), value = all, modifier = Modifier.fillMaxSize()) { isEmpty, shown ->
                if (isEmpty) {
                    LibraryEmptyState(
                        icon = FetchIcons.Download,
                        title = stringResource(R.string.downloads_empty_title),
                        detail = stringResource(R.string.downloads_empty),
                        contentPadding = padding,
                    )
                } else {
                    DownloadList(shown, actions, rowFocus, padding)
                }
            }
        }
    }
}

/** What a row can do. Each takes the row as it was composed; [live] is that download as it is now. */
@Immutable
private class DownloadRowActions(
    val live: (DownloadItem) -> DownloadItem,
    val onOpen: (DownloadItem) -> Unit,
    val onCancel: (DownloadItem) -> Unit,
    val onRemove: (DownloadItem) -> Unit,
)

@Composable
private fun DownloadList(
    items: List<DownloadItem>,
    actions: DownloadRowActions,
    rowFocus: RowFocus,
    contentPadding: PaddingValues,
) {
    val state = rememberLazyListState()
    LazyColumn(
        modifier = Modifier.fillMaxSize().dissolvingEdges(state, hasDock = false).testTag(DOWNLOADS_LIST_TAG),
        state = state,
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(TILE_GAP),
    ) {
        itemsIndexed(items, key = { _, item -> item.id }) { index, item ->
            DownloadRow(
                item = item,
                actions = actions,
                modifier =
                    rowMotion()
                        .libraryTile(TileCorners.of(index, items.size))
                        .inheritsFocus(rowFocus, item.id),
            )
        }
    }
}

@Composable
private fun DownloadRow(
    item: DownloadItem,
    actions: DownloadRowActions,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val type = FetchTheme.typography
    val motion = FetchTheme.motion
    val finished = item.status.isFinished
    val arriving = item.status == DownloadStatus.Running || item.status == DownloadStatus.Pending
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = ROW_HEIGHT)
                .then(
                    if (item.status == DownloadStatus.Completed) {
                        Modifier.clickable { actions.onOpen(actions.live(item)) }
                    } else {
                        // Read as one, with how far it is, as the rows that open are.
                        Modifier.semantics(mergeDescendants = true) {
                            if (arriving) progressBarRangeInfo = actions.live(item).rangeInfo
                        }
                    },
                ).padding(start = FetchTheme.spacing.md, end = FetchTheme.spacing.xs)
                .testTag(DOWNLOAD_ROW_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FileBadge(item)
        Spacer(Modifier.width(FetchTheme.spacing.md))
        Column(modifier = Modifier.weight(1f).padding(vertical = FetchTheme.spacing.sm)) {
            Text(
                text = item.fileName,
                style = type.body,
                color = colors.content,
                maxLines = tileTitleLines(),
                // The end tells what kind of file it is.
                overflow = if (tileTitleLines() == 1) TextOverflow.MiddleEllipsis else TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(FetchTheme.spacing.xxs))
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
                StatusText(item, actions.live, Modifier.weight(1f))
            }
            AnimatedVisibility(visible = arriving, enter = motion.unfoldBelow(), exit = motion.foldUp()) {
                DownloadProgress(
                    // It fills up on its way out, unless the download came to nothing.
                    fraction = {
                        if (item.status == DownloadStatus.Completed) 1f else actions.live(item).fraction
                    },
                    modifier = Modifier.padding(top = FetchTheme.spacing.sm, bottom = FetchTheme.spacing.xs),
                )
            }
        }
        LibraryIconButton(
            icon = FetchIcons.Close,
            contentDescription =
                stringResource(
                    if (finished) R.string.downloads_remove_one else R.string.downloads_cancel_one,
                    item.fileName,
                ),
            onClick = {
                val now = actions.live(item)
                if (finished) actions.onRemove(now) else actions.onCancel(now)
            },
            tint = colors.contentMuted,
        )
    }
}

/** A download's size and status. Only this is composed again as its bytes come in. */
@Composable
private fun StatusText(
    item: DownloadItem,
    live: (DownloadItem) -> DownloadItem,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val text by remember(item, context, live) { derivedStateOf { subtitle(context, live(item)) } }
    // The new words at once: they begin as the old ones do, and would only blur over them.
    Text(
        text = text,
        modifier = modifier,
        style = FetchTheme.typography.bodySmall,
        color =
            if (item.status ==
                DownloadStatus.Failed
            ) {
                FetchTheme.colors.destructive
            } else {
                FetchTheme.colors.contentMuted
            },
        maxLines = tileTitleLines(),
        overflow = TextOverflow.Ellipsis,
    )
}

/**
 * How much has arrived, as a bar that follows [fraction] without a new composition. While that is null, as
 * the site did not say how much is coming, a piece of it runs along the bar, or with reduced motion a
 * paler one fills it.
 */
@Composable
private fun DownloadProgress(
    fraction: () -> Float?,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val motion = FetchTheme.motion
    val latest by rememberUpdatedState(fraction)
    val filled = remember { Animatable(latest() ?: 0f) }
    LaunchedEffect(motion) {
        snapshotFlow { latest() }.collectLatest { if (it != null) filled.animateTo(it, motion.quick()) }
    }
    val unknown by remember { derivedStateOf { latest() == null } }
    val run =
        if (unknown && !motion.reducedMotion) {
            rememberInfiniteTransition(label = "unknownSize").animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(RUN_MILLIS, easing = LinearEasing)),
                label = "run",
            )
        } else {
            null
        }
    Box(
        modifier
            .fillMaxWidth()
            .height(BAR_HEIGHT)
            .clip(CircleShape)
            .drawBehind {
                drawRect(colors.border)

                fun part(
                    from: Float,
                    to: Float,
                    color: Color = colors.accent,
                ) {
                    val start = from.coerceAtLeast(0f) * size.width
                    val width = (to.coerceAtMost(1f) * size.width - start).coerceAtLeast(0f)
                    val left = if (layoutDirection == LayoutDirection.Rtl) size.width - start - width else start
                    drawRoundRect(color, Offset(left, 0f), Size(width, size.height), CornerRadius(size.height / 2))
                }
                when {
                    !unknown -> part(0f, filled.value)
                    run != null -> (run.value * (1f + RUN_SHARE) - RUN_SHARE).let { part(it, it + RUN_SHARE) }
                    else -> part(0f, 1f, colors.accent.copy(alpha = STILL_ALPHA))
                }
            },
    )
}

/**
 * The file's extension in a small tile, so types tell apart at a glance; a check for a moment as the
 * download finishes in sight. One that came to nothing is pale.
 */
@Composable
private fun FileBadge(
    item: DownloadItem,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val motion = FetchTheme.motion
    var justFinished by remember { mutableStateOf(false) }
    val seen = remember { arrayOf(item.status) }
    LaunchedEffect(item.status) {
        val before = seen[0]
        seen[0] = item.status
        justFinished = item.status == DownloadStatus.Completed && !before.isFinished
        if (justFinished) {
            delay(CHECK_MILLIS)
            justFinished = false
        }
    }
    val failed = item.status == DownloadStatus.Failed || item.status == DownloadStatus.Cancelled
    val extension =
        remember(item.fileName) { extensionOf(item.fileName)?.take(MAX_BADGE_CHARS)?.uppercase(Locale.ROOT) }
    val tint = if (failed) colors.contentMuted else colors.accent
    AnimatedContent(
        targetState = justFinished,
        transitionSpec = {
            val enter = fadeIn(motion.quick())
            val lands = if (motion.reducedMotion) enter else enter + scaleIn(motion.menu(), initialScale = 0.5f)
            lands togetherWith fadeOut(motion.quick())
        },
        modifier =
            modifier
                .size(BADGE_SIZE)
                .background(if (failed) colors.secondary else colors.accentSubtle, FetchTheme.shapes.control),
        contentAlignment = Alignment.Center,
        label = "badge",
    ) { checked ->
        Box(Modifier.size(BADGE_SIZE), contentAlignment = Alignment.Center) {
            when {
                checked -> BadgeIcon(FetchIcons.Check, tint)
                extension.isNullOrEmpty() -> BadgeIcon(FetchIcons.Download, tint)
                else -> Text(text = extension, style = badgeText(), color = tint, maxLines = 1, softWrap = false)
            }
        }
    }
}

/** The size of a caption at the usual text size at most: the badge does not grow, and the file's name says it too. */
@Composable
private fun badgeText(): TextStyle {
    val caption = FetchTheme.typography.caption
    return caption.copy(fontSize = caption.fontSize / LocalDensity.current.fontScale.coerceAtLeast(1f))
}

@Composable
private fun BadgeIcon(
    icon: ImageVector,
    tint: Color,
) = Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(BADGE_ICON_SIZE))

private val DownloadItem.rangeInfo: ProgressBarRangeInfo
    get() = fraction?.let { ProgressBarRangeInfo(it, 0f..1f) } ?: ProgressBarRangeInfo.Indeterminate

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
private val BADGE_ICON_SIZE = 20.dp
private const val MAX_BADGE_CHARS = 4

/** Long enough to be seen by someone looking elsewhere in the list. */
private const val CHECK_MILLIS = 1_600L
private val BAR_HEIGHT = 4.dp

/** One run along the bar, and how much of it runs. */
private const val RUN_MILLIS = 1_400
private const val RUN_SHARE = 0.35f
private const val STILL_ALPHA = 0.5f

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
