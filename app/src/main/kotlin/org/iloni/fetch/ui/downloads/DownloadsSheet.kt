package org.iloni.fetch.ui.downloads

import android.content.Context
import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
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
import org.iloni.fetch.ui.BackStep
import org.iloni.fetch.ui.BackStepHandler
import org.iloni.fetch.ui.ItemSelection
import org.iloni.fetch.ui.SelectionMark
import org.iloni.fetch.ui.browser.MenuItem
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.library.LibraryEmptyState
import org.iloni.fetch.ui.library.LibraryIconButton
import org.iloni.fetch.ui.library.LibraryListSheet
import org.iloni.fetch.ui.library.LibraryMenuButton
import org.iloni.fetch.ui.library.LibraryPeriod
import org.iloni.fetch.ui.library.LibraryPlaces
import org.iloni.fetch.ui.library.LibrarySectionHeader
import org.iloni.fetch.ui.library.RowFocus
import org.iloni.fetch.ui.library.SwipeAction
import org.iloni.fetch.ui.library.SwipeRow
import org.iloni.fetch.ui.library.TILE_GAP
import org.iloni.fetch.ui.library.TileCorners
import org.iloni.fetch.ui.library.dissolvingEdges
import org.iloni.fetch.ui.library.foldUp
import org.iloni.fetch.ui.library.groupByPeriod
import org.iloni.fetch.ui.library.inheritsFocus
import org.iloni.fetch.ui.library.libraryTile
import org.iloni.fetch.ui.library.rememberPeriodsNow
import org.iloni.fetch.ui.library.rememberRowFocus
import org.iloni.fetch.ui.library.riseIn
import org.iloni.fetch.ui.library.rowMotion
import org.iloni.fetch.ui.library.sinkOut
import org.iloni.fetch.ui.library.tileTitleLines
import org.iloni.fetch.ui.library.unfoldBelow
import org.iloni.fetch.ui.rememberBackPreview
import java.time.ZoneId
import java.util.Locale

/**
 * The Downloads sheet bound to [downloads]: it follows the list, keeping any download an earlier
 * version left to the system in step while it is shown, and opens a finished file in the app the
 * user picks for its type. While downloads are being selected it takes Back, to end that, if it
 * [takesBack]. The host decides how the sheet is presented, as with the library sheets.
 */
@Composable
fun DownloadsSheet(
    downloads: FetchDownloadManager,
    modifier: Modifier = Modifier,
    takesBack: Boolean = true,
) {
    val items by downloads.items.collectAsStateWithLifecycle(initialValue = null)
    LaunchedEffect(downloads) { downloads.track() }
    DownloadsSheetContent(
        items = items,
        actions = rememberDownloadActions(downloads),
        modifier = modifier,
        takesBack = takesBack,
    )
}

/** Which dialog the sheet has open, over what is in the list by then. */
private sealed interface DownloadDialog {
    data class Delete(
        val ids: Set<Long>,
    ) : DownloadDialog

    data class Rename(
        val id: Long,
    ) : DownloadDialog
}

/**
 * The Downloads sheet's content: each download with its name, size and status, grouped by how long ago it was. A
 * finished one opens on a tap, is shared with a swipe to the end and deleted with one to the start, or either from its
 * menu, where it can be renamed too. Holding one starts selecting several. One that came to nothing can only be taken
 * off the list, and an unfinished one only be cancelled. [items] is null while the list loads.
 *
 * It comes anew several times a second while files arrive. The list is only composed again when more
 * than their bytes have changed; those are read by the one row they are for.
 */
@Composable
fun DownloadsSheetContent(
    items: List<DownloadItem>?,
    actions: DownloadActions,
    modifier: Modifier = Modifier,
    takesBack: Boolean = true,
    zone: ZoneId = ZoneId.systemDefault(),
    clock: () -> Long = System::currentTimeMillis,
) {
    val haptics = FetchTheme.haptics
    val motion = FetchTheme.motion
    val scope = rememberCoroutineScope()
    val latest = rememberUpdatedState(items)
    val rows by remember { derivedStateOf { latest.value?.map { it.copy(bytesSoFar = -1) } } }
    val byId = remember { derivedStateOf { latest.value.orEmpty().associateBy { it.id } } }
    val latestActions by rememberUpdatedState(actions)
    val rowFocus = rememberRowFocus()
    val selection = remember { ItemSelection<Long>() }
    var dialog by remember { mutableStateOf<DownloadDialog?>(null) }

    /** Rows swiped away to be deleted: off to the side while the user is asked, and until they are gone. */
    var swipedOut by remember { mutableStateOf(emptySet<Long>()) }

    fun delete(items: List<DownloadItem>) {
        haptics.reject()
        val ids = items.mapTo(mutableSetOf()) { it.id }
        // To the row after them all, or before.
        val order = latest.value.orEmpty().map { it.id }
        order.lastOrNull { it in ids }?.let { last -> rowFocus.leaves(last, order.filter { it == last || it !in ids }) }
        selection.end()
        scope.launch {
            // Others may be swiped away meanwhile.
            val stay = latestActions.onDelete(items)
            swipedOut -= stay
        }
    }

    /** Only a file is asked about: an entry without one says nothing that is worth keeping. */
    fun askToDelete(items: List<DownloadItem>) {
        if (items.any { it.hasFile }) {
            dialog =
                DownloadDialog.Delete(
                    items.mapTo(mutableSetOf()) { it.id },
                )
        } else {
            delete(items)
        }
    }
    val rowActions =
        remember(haptics, rowFocus) {
            DownloadRowActions(
                live = { row -> byId.value[row.id] ?: row },
                isOut = { it.id in swipedOut },
                onOpen = { latestActions.onOpen(it) },
                onCancel = {
                    haptics.reject()
                    latestActions.onCancel(it)
                },
                onShare = { latestActions.onShare(listOf(it)) },
                onRename = { dialog = DownloadDialog.Rename(it.id) },
                onDelete = { askToDelete(listOf(it)) },
                onSwipeOut = {
                    swipedOut += it.id
                    askToDelete(listOf(it))
                },
                onHold = {
                    haptics.holdArm()
                    selection.hold(listOf(it.id))
                    selection.drop()
                },
                onChoose = {
                    haptics.tabSwitch()
                    selection.toggle(listOf(it.id))
                },
            )
        }

    // What is still arriving has nothing to share or delete yet.
    val choosable = rows.orEmpty().filter { it.status.isFinished }
    val chosenCount = choosable.count { it.id in selection }
    LaunchedEffect(rows, choosable.isEmpty()) {
        if (choosable.isEmpty()) selection.end()
        rows?.let { all -> swipedOut = swipedOut intersect all.mapTo(mutableSetOf()) { it.id } }
    }
    // A gesture has nothing to draw here: the sheet stays where it is.
    val back = rememberBackPreview()
    BackStepHandler(BackStep(back) { selection.end() }.takeIf { takesBack && selection.isActive })

    val bar = remember { MutableTransitionState(false) }
    bar.targetState = selection.isActive
    val hasBar = bar.currentState || bar.targetState
    LibraryListSheet(
        modifier = modifier,
        header = {
            DownloadsHeader(
                selecting = selection.isActive,
                count = chosenCount,
                canSelect = choosable.isNotEmpty(),
                onSelect = { selection.start() },
                onEndSelection = selection::end,
            )
        },
        dock =
            if (hasBar) {
                {
                    AnimatedVisibility(
                        visibleState = bar,
                        enter = motion.riseIn(),
                        exit = motion.sinkOut(),
                    ) {
                        DownloadsBulkBar(
                            items = choosable,
                            selection = selection,
                            onShare = {
                                latestActions.onShare(it)
                                selection.end()
                            },
                            onDelete = ::askToDelete,
                        )
                    }
                }
            } else {
                null
            },
    ) { padding ->
        rows?.let { all ->
            val now = rememberPeriodsNow(all, clock)
            val groups =
                remember(all, now, zone) {
                    groupByPeriod(all, LibraryPeriod.entries, now, zone) { it.createdAtEpochMs }
                }
            LibraryPlaces(key = all.isEmpty(), value = groups, modifier = Modifier.fillMaxSize()) { isEmpty, shown ->
                if (isEmpty) {
                    LibraryEmptyState(
                        icon = FetchIcons.Download,
                        title = stringResource(R.string.downloads_empty_title),
                        detail = stringResource(R.string.downloads_empty),
                        contentPadding = padding,
                    )
                } else {
                    DownloadList(shown, rowActions, selection, rowFocus, padding, hasDock = hasBar)
                }
            }
        }
    }
    DownloadDialogs(
        dialog = dialog,
        items = rows.orEmpty(),
        actions = actions,
        onDelete = ::delete,
        // One that was swiped away to be asked about comes back.
        onDismiss = {
            (dialog as? DownloadDialog.Delete)?.let { swipedOut -= it.ids }
            dialog = null
        },
        onClose = { dialog = null },
    )
}

/** The [dialog] that is open, for what is in the list now: it closes when that has gone some other way. */
@Composable
private fun DownloadDialogs(
    dialog: DownloadDialog?,
    items: List<DownloadItem>,
    actions: DownloadActions,
    onDelete: (List<DownloadItem>) -> Unit,
    onDismiss: () -> Unit,
    onClose: () -> Unit,
) {
    val latestOnDismiss by rememberUpdatedState(onDismiss)
    when (dialog) {
        is DownloadDialog.Delete -> {
            val asked = items.filter { it.id in dialog.ids }
            val gone = asked.none { it.hasFile }
            LaunchedEffect(gone) { if (gone) latestOnDismiss() }
            if (!gone) {
                DeleteDownloadsDialog(
                    items = asked,
                    onDelete = {
                        onClose()
                        onDelete(asked)
                    },
                    onDismiss = onDismiss,
                )
            }
        }

        is DownloadDialog.Rename -> {
            val item = items.firstOrNull { it.id == dialog.id && it.canBeRenamed }
            LaunchedEffect(item == null) { if (item == null) latestOnDismiss() }
            if (item != null) {
                RenameDownloadDialog(
                    item = item,
                    onRename = { typed -> actions.onRename(item, typed) },
                    onDismiss = onDismiss,
                )
            }
        }

        null -> {
            Unit
        }
    }
}

/** What a row can do. Each takes the row as it was composed; [live] is that download as it is now. */
@Immutable
private class DownloadRowActions(
    val live: (DownloadItem) -> DownloadItem,
    /** Swiped away, and not back yet. */
    val isOut: (DownloadItem) -> Boolean,
    val onOpen: (DownloadItem) -> Unit,
    val onCancel: (DownloadItem) -> Unit,
    val onShare: (DownloadItem) -> Unit,
    val onRename: (DownloadItem) -> Unit,
    val onDelete: (DownloadItem) -> Unit,
    val onSwipeOut: (DownloadItem) -> Unit,
    val onHold: (DownloadItem) -> Unit,
    val onChoose: (DownloadItem) -> Unit,
)

@Composable
private fun DownloadList(
    groups: List<Pair<LibraryPeriod, List<DownloadItem>>>,
    actions: DownloadRowActions,
    selection: ItemSelection<Long>,
    rowFocus: RowFocus,
    contentPadding: PaddingValues,
    hasDock: Boolean,
) {
    val state = rememberLazyListState()
    LazyColumn(
        modifier = Modifier.fillMaxSize().dissolvingEdges(state, hasDock).testTag(DOWNLOADS_LIST_TAG),
        state = state,
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(TILE_GAP),
    ) {
        groups.forEachIndexed { group, (period, items) ->
            item(key = "period:$period", contentType = "header") {
                LibrarySectionHeader(
                    text = stringResource(period.label),
                    // The first is close enough to the sheet's title.
                    top = if (group == 0) FetchTheme.spacing.xs else FetchTheme.spacing.lg,
                    modifier = rowMotion(),
                )
            }
            itemsIndexed(items, key = { _, item -> item.id }, contentType = { _, _ -> "download" }) { index, item ->
                SwipeableDownload(
                    item = item,
                    actions = actions,
                    selected = if (selection.isActive) item.id in selection else null,
                    corners = TileCorners.of(index, items.size),
                    rowFocus = rowFocus,
                    modifier = rowMotion(),
                )
            }
        }
    }
}

/** A download on its tile, which can be swiped to share it if it has a file, and to delete it if it has ended. */
@Composable
private fun SwipeableDownload(
    item: DownloadItem,
    actions: DownloadRowActions,
    /** Whether it is chosen, or null while none are being selected. */
    selected: Boolean?,
    corners: TileCorners,
    rowFocus: RowFocus,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val canSwipe = selected == null && item.status.isFinished
    SwipeRow(
        toEnd =
            SwipeAction(
                icon = FetchIcons.Share,
                color = if (item.isPrivate) colors.privateAccent else colors.accent,
                tint = if (item.isPrivate) colors.onPrivateAccent else colors.onAccent,
                onSwipe = { actions.onShare(item) },
            ).takeIf { canSwipe && item.hasFile },
        toStart =
            SwipeAction(
                icon = FetchIcons.Delete,
                color = colors.destructive,
                tint = colors.onDestructive,
                onSwipe = { actions.onSwipeOut(item) },
            ).takeIf { canSwipe },
        modifier = modifier,
        isOut = { actions.isOut(item) },
    ) {
        DownloadRow(
            item = item,
            actions = actions,
            selected = selected,
            modifier = Modifier.libraryTile(corners).inheritsFocus(rowFocus, item.id),
        )
    }
}

/**
 * What a tap and a hold on the row do, and the same for assistive technology, along with what else swipes and
 * the row's menu do.
 */
@Composable
private fun Modifier.downloadGestures(
    item: DownloadItem,
    actions: DownloadRowActions,
    selected: Boolean?,
): Modifier {
    // Read as one, with how far it is, as the rows that open are.
    if (!item.status.isFinished) {
        val arriving = item.status != DownloadStatus.Paused
        return semantics(mergeDescendants = true) {
            if (arriving) progressBarRangeInfo = actions.live(item).rangeInfo
        }
    }
    val share = stringResource(R.string.downloads_share)
    val rename = stringResource(R.string.downloads_rename)
    val delete = stringResource(if (item.hasFile) R.string.downloads_delete else R.string.downloads_remove)
    val select = stringResource(R.string.tab_select)
    val others =
        if (selected != null) {
            emptyList()
        } else {
            fun action(
                label: String,
                run: (DownloadItem) -> Unit,
            ) = CustomAccessibilityAction(label) {
                run(item)
                true
            }
            listOfNotNull(
                action(share, actions.onShare).takeIf { item.hasFile },
                action(rename, actions.onRename).takeIf { item.canBeRenamed },
                action(delete, actions.onDelete),
            )
        }
    val described =
        Modifier.semantics(mergeDescendants = true) {
            if (selected != null) toggleableState = ToggleableState(selected)
            if (others.isNotEmpty()) customActions = others
        }
    // One that came to nothing has nothing to open: it is only there to be held, until some are being selected.
    if (selected == null && !item.hasFile) {
        return then(described)
            .semantics {
                onLongClick(select) {
                    actions.onHold(item)
                    true
                }
            }.pointerInput(item.id) { detectTapGestures(onLongPress = { actions.onHold(item) }) }
    }
    return combinedClickable(
        role = if (selected != null) Role.Checkbox else null,
        onLongClickLabel = select,
        onLongClick = { actions.onHold(item) },
        // The hold has a haptic of its own.
        hapticFeedbackEnabled = false,
        onClick = { if (selected != null) actions.onChoose(item) else actions.onOpen(actions.live(item)) },
    ).then(described)
}

@Composable
private fun DownloadRow(
    item: DownloadItem,
    actions: DownloadRowActions,
    selected: Boolean?,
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
                .downloadGestures(item, actions, selected)
                .padding(start = FetchTheme.spacing.md, end = FetchTheme.spacing.xs)
                .testTag(DOWNLOAD_ROW_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FileBadge(item, selected.takeIf { finished })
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
        when {
            !finished -> {
                LibraryIconButton(
                    icon = FetchIcons.Close,
                    contentDescription = stringResource(R.string.downloads_cancel_one, item.fileName),
                    onClick = { actions.onCancel(actions.live(item)) },
                    tint = colors.contentMuted,
                )
            }

            // Its room stays, so that the names keep their lines.
            selected != null -> {
                Spacer(Modifier.size(FetchTheme.spacing.touchTarget))
            }

            item.hasFile -> {
                LibraryMenuButton(
                    items = downloadMenu(item, actions),
                    contentDescription = stringResource(R.string.downloads_more_one, item.fileName),
                    tint = colors.contentMuted,
                )
            }

            else -> {
                LibraryIconButton(
                    icon = FetchIcons.Close,
                    contentDescription = stringResource(R.string.downloads_remove_one, item.fileName),
                    onClick = { actions.onDelete(item) },
                    tint = colors.contentMuted,
                )
            }
        }
    }
}

/** What there is to do with a finished file. */
@Composable
private fun downloadMenu(
    item: DownloadItem,
    actions: DownloadRowActions,
): List<MenuItem> =
    listOfNotNull(
        MenuItem(
            label = stringResource(R.string.downloads_share),
            icon = FetchIcons.Share,
            onClick = { actions.onShare(item) },
            tag = DOWNLOAD_SHARE_TAG,
        ),
        MenuItem(
            label = stringResource(R.string.downloads_rename),
            icon = FetchIcons.Edit,
            onClick = { actions.onRename(item) },
            tag = DOWNLOAD_RENAME_TAG,
        ).takeIf { item.canBeRenamed },
        MenuItem(
            label = stringResource(R.string.downloads_delete),
            icon = FetchIcons.Delete,
            onClick = { actions.onDelete(item) },
            tag = DOWNLOAD_DELETE_TAG,
        ),
    )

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

/** What a [FileBadge] shows. */
private enum class BadgeFace { Type, Finished, Choice }

/**
 * The file's extension in a small tile, so types tell apart at a glance; a check for a moment as the
 * download finishes in sight; or while downloads are being [selected], whether it is chosen. One that came to
 * nothing is pale.
 */
@Composable
private fun FileBadge(
    item: DownloadItem,
    selected: Boolean?,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val motion = FetchTheme.motion
    var justFinished by remember { mutableStateOf(false) }
    val seen = remember { arrayOf(item.status) }
    val wasSelected = remember { booleanArrayOf(false) }
    if (selected != null) wasSelected[0] = selected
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
        targetState =
            when {
                selected != null -> BadgeFace.Choice
                justFinished -> BadgeFace.Finished
                else -> BadgeFace.Type
            },
        transitionSpec = {
            val enter = fadeIn(motion.quick())
            val lands = if (motion.reducedMotion) enter else enter + scaleIn(motion.menu(), initialScale = 0.5f)
            lands togetherWith fadeOut(motion.quick())
        },
        modifier = modifier.size(BADGE_SIZE),
        contentAlignment = Alignment.Center,
        label = "badge",
    ) { face ->
        val ground = if (failed) colors.secondary else colors.accentSubtle
        val isTile = face != BadgeFace.Choice
        Box(
            Modifier
                .size(BADGE_SIZE)
                .then(if (isTile) Modifier.background(ground, FetchTheme.shapes.control) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            when {
                // On its way out it no longer knows, and is not to change.
                face == BadgeFace.Choice -> SelectionMark(selected ?: wasSelected[0], item.isPrivate)

                face == BadgeFace.Finished -> BadgeIcon(FetchIcons.Check, tint)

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

const val DOWNLOADS_LIST_TAG = "downloads_list"
const val DOWNLOAD_ROW_TAG = "download_row"
const val DOWNLOAD_SHARE_TAG = "download_share"
const val DOWNLOAD_RENAME_TAG = "download_rename"
const val DOWNLOAD_DELETE_TAG = "download_delete"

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
            actions = DownloadActions(),
        )
    }
}
