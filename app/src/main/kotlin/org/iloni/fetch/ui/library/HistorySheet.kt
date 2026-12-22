package org.iloni.fetch.ui.library

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flatMapLatest
import org.iloni.fetch.R
import org.iloni.fetch.core.data.downloads.DownloadRepository
import org.iloni.fetch.core.data.history.HistoryEntry
import org.iloni.fetch.core.data.history.HistoryRepository
import org.iloni.fetch.core.data.sites.SiteOverrideRepository
import org.iloni.fetch.core.design.FetchTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.TimeZone

/** What "Clear browsing data" removes. */
enum class ClearBrowsingDataScope {
    /** Visited pages only. */
    History,

    /** History, the engine's cookies, site data and cache, site settings and finished downloads. */
    Everything,
}

/**
 * Clears browsing data across the data layer and the engine. [clearEngineData] removes the
 * engine's cookies, site storage and cache; it lives behind a callback because only
 * `:core:engine` may touch GeckoView. Open tabs and pinned shortcuts are never cleared.
 */
class BrowsingDataCleaner(
    private val history: HistoryRepository,
    private val siteOverrides: SiteOverrideRepository,
    private val downloads: DownloadRepository,
    /** Removes the sites' icons, which tell where the user has been as history does. */
    private val clearFavicons: suspend () -> Unit = {},
    /** Tells whoever lists what is stored to look again. */
    private val onCleared: () -> Unit = {},
    private val clearEngineData: suspend () -> Unit,
) {
    /**
     * Clears [scope]. Every store is attempted even if one fails, so a failure never leaves
     * cookies behind because history could not be cleared; the first failure is rethrown.
     */
    suspend fun clear(scope: ClearBrowsingDataScope) {
        val steps: List<suspend () -> Unit> =
            if (scope == ClearBrowsingDataScope.Everything) {
                listOf(
                    history::clearAll,
                    clearFavicons,
                    siteOverrides::clearAll,
                    downloads::clearFinished,
                    clearEngineData,
                )
            } else {
                listOf(history::clearAll, clearFavicons)
            }
        var failure: Exception? = null
        for (step in steps) {
            try {
                step()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                failure?.addSuppressed(error) ?: run { failure = error }
            }
        }
        onCleared()
        failure?.let { throw it }
    }
}

/** The History sheet bound to its repository; searches as the query changes. */
@OptIn(ExperimentalCoroutinesApi::class)
@Composable
fun HistorySheet(
    history: HistoryRepository,
    cleaner: BrowsingDataCleaner,
    onOpen: (url: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val query = rememberSaveable { mutableStateOf("") }
    // One flow for the sheet's life, so a new query keeps showing the last results until
    // its own arrive instead of flashing the empty state.
    val entries by remember(history) {
        snapshotFlow { query.value }.flatMapLatest { history.entries(it) }
    }.collectAsStateWithLifecycle(initialValue = null)
    val write = rememberLibraryWriter()
    // "Today" is worked out again whenever the entries change or the app comes back, so a
    // sheet left open overnight regroups on return.
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumes++
        onPauseOrDispose {}
    }
    val now = remember(entries, resumes) { System.currentTimeMillis() }
    HistorySheetContent(
        entries = entries,
        query = query.value,
        onQueryChange = { query.value = it },
        onOpen = onOpen,
        onDelete = { entry -> write { history.delete(entry.id) } },
        onClear = { clearScope -> write { cleaner.clear(clearScope) } },
        nowEpochMs = now,
        modifier = modifier,
    )
}

/**
 * The History sheet's content: search, entries grouped into Today, Yesterday and Earlier,
 * per-entry delete (a button, or a swipe towards the start), and "Clear browsing data".
 * [entries] is null while the first results load.
 */
@Composable
fun HistorySheetContent(
    entries: List<HistoryEntry>?,
    query: String,
    onQueryChange: (String) -> Unit,
    onOpen: (url: String) -> Unit,
    onDelete: (HistoryEntry) -> Unit,
    onClear: (ClearBrowsingDataScope) -> Unit,
    nowEpochMs: Long,
    modifier: Modifier = Modifier,
    zone: ZoneId = ZoneId.systemDefault(),
) {
    var clearDialogOpen by rememberSaveable { mutableStateOf(false) }
    val haptics = FetchTheme.haptics

    LibrarySheetSurface(modifier = modifier) {
        LibraryHeader(title = stringResource(R.string.history_title)) {
            LibraryIconButton(
                icon = R.drawable.ic_library_delete,
                contentDescription = stringResource(R.string.history_clear),
                onClick = { clearDialogOpen = true },
            )
        }
        LibrarySearchField(query = query, onQueryChange = onQueryChange)
        if (entries != null && entries.isEmpty()) {
            val empty = if (query.isBlank()) R.string.history_empty else R.string.history_no_matches
            LibraryEmptyState(text = stringResource(empty))
        } else if (entries != null) {
            HistoryList(
                groups = remember(entries, nowEpochMs, zone) { groupHistory(entries, nowEpochMs, zone) },
                zone = zone,
                onOpen = onOpen,
                onDelete = { entry ->
                    haptics.reject()
                    onDelete(entry)
                },
            )
        }
    }

    if (clearDialogOpen) {
        ClearBrowsingDataDialog(
            onDismiss = { clearDialogOpen = false },
            onConfirm = { clearScope ->
                haptics.confirm()
                clearDialogOpen = false
                onClear(clearScope)
            },
        )
    }
}

/** Which day group a history entry falls in, relative to now. */
enum class HistoryDay { Today, Yesterday, Earlier }

/**
 * Splits [entries] into day groups, most recent first. Visits stamped in the future (a clock
 * that moved back) count as today.
 */
internal fun groupHistory(
    entries: List<HistoryEntry>,
    nowEpochMs: Long,
    zone: ZoneId,
): List<Pair<HistoryDay, List<HistoryEntry>>> {
    val today = Instant.ofEpochMilli(nowEpochMs).atZone(zone).toLocalDate()
    val yesterday = today.minusDays(1)
    return entries
        .sortedWith(compareByDescending<HistoryEntry> { it.visitedAtEpochMs }.thenByDescending { it.id })
        .groupBy { entry ->
            val day: LocalDate = Instant.ofEpochMilli(entry.visitedAtEpochMs).atZone(zone).toLocalDate()
            when {
                !day.isBefore(today) -> HistoryDay.Today
                day == yesterday -> HistoryDay.Yesterday
                else -> HistoryDay.Earlier
            }
        }.toList()
}

@Composable
private fun HistoryList(
    groups: List<Pair<HistoryDay, List<HistoryEntry>>>,
    zone: ZoneId,
    onOpen: (String) -> Unit,
    onDelete: (HistoryEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val timeFormat =
        remember(context, zone) {
            DateFormat.getTimeFormat(context).apply {
                timeZone =
                    TimeZone.getTimeZone(zone)
            }
        }
    val dateFormat =
        remember(
            context,
            zone,
        ) { DateFormat.getMediumDateFormat(context).apply { timeZone = TimeZone.getTimeZone(zone) } }
    val motion = FetchTheme.motion
    LazyColumn(
        modifier = modifier.fillMaxWidth().testTag(HISTORY_LIST_TAG),
        contentPadding = PaddingValues(bottom = FetchTheme.spacing.sm),
    ) {
        groups.forEach { (day, entries) ->
            item(key = "day:$day", contentType = "header") {
                LibrarySectionHeader(
                    text = stringResource(day.label),
                    modifier =
                        Modifier.animateItem(
                            fadeInSpec = motion.quick(),
                            placementSpec = motion.sheet(),
                            fadeOutSpec = motion.quick(),
                        ),
                )
            }
            items(entries, key = { "entry:${it.id}" }, contentType = { "entry" }) { entry ->
                val visited = Date(entry.visitedAtEpochMs)
                val time = if (day == HistoryDay.Earlier) dateFormat.format(visited) else timeFormat.format(visited)
                HistoryRow(
                    entry = entry,
                    time = time,
                    onOpen = onOpen,
                    onDelete = onDelete,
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

@Composable
private fun HistoryRow(
    entry: HistoryEntry,
    time: String,
    onOpen: (String) -> Unit,
    onDelete: (HistoryEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val state = rememberSwipeToDismissBoxState()
    val title = entry.title.ifBlank { displayUrl(entry.url) }
    SwipeToDismissBox(
        state = state,
        enableDismissFromStartToEnd = false,
        onDismiss = { onDelete(entry) },
        modifier = modifier,
        backgroundContent = {
            if (state.dismissDirection == SwipeToDismissBoxValue.EndToStart) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .background(
                                colors.destructive,
                            ).padding(end = FetchTheme.spacing.xl),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_library_delete),
                        contentDescription = null,
                        tint = colors.onDestructive,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        },
    ) {
        // The row is see-through glass at rest; while it slides it needs a body to cover
        // the red behind it.
        val swiping = state.dismissDirection != SwipeToDismissBoxValue.Settled
        LibraryRow(
            title = title,
            subtitle = stringResource(R.string.history_entry_subtitle, displayUrl(entry.url), time),
            url = entry.url,
            onClick = { onOpen(entry.url) },
            modifier = if (swiping) Modifier.background(colors.surfaceElevated) else Modifier,
        ) {
            LibraryIconButton(
                icon = R.drawable.ic_library_close,
                contentDescription = stringResource(R.string.history_delete_one, title),
                onClick = { onDelete(entry) },
                tint = colors.contentMuted,
            )
        }
    }
}

/** Asks what to clear (history alone, or everything); History and Settings both show it. */
@Composable
internal fun ClearBrowsingDataDialog(
    onDismiss: () -> Unit,
    onConfirm: (ClearBrowsingDataScope) -> Unit,
) {
    val colors = FetchTheme.colors
    var selected by rememberSaveable { mutableStateOf(ClearBrowsingDataScope.History) }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = FetchTheme.shapes.dialog,
        containerColor = colors.surfaceElevated,
        title = { Text(stringResource(R.string.history_clear), style = FetchTheme.typography.title) },
        text = {
            Column(modifier = Modifier.selectableGroup()) {
                ClearOption(
                    title = stringResource(R.string.history_clear_history),
                    detail = stringResource(R.string.history_clear_history_detail),
                    selected = selected == ClearBrowsingDataScope.History,
                    onSelect = { selected = ClearBrowsingDataScope.History },
                )
                ClearOption(
                    title = stringResource(R.string.history_clear_everything),
                    detail = stringResource(R.string.history_clear_everything_detail),
                    selected = selected == ClearBrowsingDataScope.Everything,
                    onSelect = { selected = ClearBrowsingDataScope.Everything },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(selected) }) {
                Text(stringResource(R.string.history_clear_confirm), color = colors.destructive)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.library_cancel))
            }
        },
    )
}

/** One of the scopes a clear can have, as a radio button with what it covers. */
@Composable
internal fun ClearOption(
    title: String,
    detail: String,
    selected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = FetchTheme.spacing.touchTarget)
                .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
                .padding(vertical = FetchTheme.spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(FetchTheme.spacing.md))
        Column(verticalArrangement = Arrangement.spacedBy(FetchTheme.spacing.xxs)) {
            Text(text = title, style = FetchTheme.typography.body, color = FetchTheme.colors.content)
            Text(text = detail, style = FetchTheme.typography.bodySmall, color = FetchTheme.colors.contentMuted)
        }
    }
}

private val HistoryDay.label: Int
    get() =
        when (this) {
            HistoryDay.Today -> R.string.history_today
            HistoryDay.Yesterday -> R.string.history_yesterday
            HistoryDay.Earlier -> R.string.history_earlier
        }

internal const val HISTORY_LIST_TAG = "history_list"

@Preview
@Composable
private fun HistorySheetPreview() {
    val now = System.currentTimeMillis()
    FetchTheme {
        HistorySheetContent(
            entries =
                listOf(
                    HistoryEntry(1, "https://www.mozilla.org/", "Mozilla", now - 60_000, 3),
                    HistoryEntry(2, "https://kotlinlang.org/", "Kotlin", now - 86_400_000, 1),
                    HistoryEntry(3, "https://example.com/", "Example Domain", now - 5 * 86_400_000L, 1),
                ),
            query = "",
            onQueryChange = {},
            onOpen = {},
            onDelete = {},
            onClear = {},
            nowEpochMs = now,
        )
    }
}
