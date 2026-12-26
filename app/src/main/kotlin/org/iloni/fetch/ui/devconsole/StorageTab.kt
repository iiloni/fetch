package org.iloni.fetch.ui.devconsole

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.StorageArea
import org.iloni.fetch.core.engine.StorageRead
import org.iloni.fetch.core.engine.StoredCookie
import org.iloni.fetch.core.engine.StoredEntry
import org.iloni.fetch.core.engine.StoredItem
import org.iloni.fetch.ui.GlassGroupItemShape
import org.iloni.fetch.ui.browser.MenuItem
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.library.LibraryIconButton
import org.iloni.fetch.ui.library.StartsAtTop
import org.iloni.fetch.ui.prompts.ActionEmphasis
import org.iloni.fetch.ui.prompts.PromptAction
import org.iloni.fetch.ui.prompts.PromptDialog

/** What the [page] has stored, or one entry of it to change in its place. In a low window the areas give their room to the list. */
@Composable
internal fun StorageTab(
    state: DevConsoleState,
    page: DevConsolePage,
    modifier: Modifier = Modifier,
) {
    val storage = state.storage
    // Pages don't say what they store: it is read as this comes into sight, and once a page has loaded.
    LaunchedEffect(storage.turn, storage.refreshes, state.status, state.isInFront, page.isLoading) {
        if (state.isInFront && state.status == DevConsoleStatus.Attached) state.readStorage()
    }
    BoxWithConstraints(modifier) {
        val room = maxHeight
        DevConsolePlaces<Any, StorageEditor?>(
            state = state,
            // Each is a place of its own, as two of them can have the same name.
            key = storage.editor ?: LIST,
            value = storage.editor,
            modifier = Modifier.fillMaxSize(),
            depth = { if (it == LIST) 0 else 1 },
        ) { _, editor ->
            Column(Modifier.fillMaxSize()) {
                if (editor != null) {
                    StorageEntry(state, editor, page)
                    StorageEntryFoot(state, editor)
                } else {
                    StoredEntries(state, page, hasRoom = room >= ROOM_FOR_FILTERS)
                }
            }
        }
    }
    storage.clearing?.let {
        ClearDialog(
            storage.area,
            it,
            onCancel = storage::endClearing,
            onClear = state::clearStorage,
        )
    }
}

/** All that the list or what stands in for it shows, which it keeps while it is on its way out. */
private data class ShownStorage(
    val area: StorageArea,
    val read: StorageRead?,
    val entries: List<StoredEntry>,
    val isPartlySearched: Boolean,
    val list: LazyListState,
)

@Composable
private fun ColumnScope.StoredEntries(
    state: DevConsoleState,
    page: DevConsolePage,
    hasRoom: Boolean,
) {
    val storage = state.storage
    if (hasRoom || storage.isSearching || storage.area != StorageArea.Cookies) StorageAreas(storage)
    storage.clearProblem?.let {
        DevConsoleNote(
            storageProblem(it, storage.kept?.host.orEmpty()),
            Modifier.padding(horizontal = FetchTheme.spacing.sm),
        )
    }
    StartsAtTop(storage.query) { storage.list.requestScrollToItem(0) }
    val shown =
        ShownStorage(storage.area, storage.read, storage.shown(), storage.isPartlySearched, storage.list)
    DevConsolePlaces(
        state = state,
        key = shown.area to shown.entries.isEmpty(),
        value = shown,
        modifier = Modifier.weight(1f),
    ) { (_, isEmpty), its ->
        if (isEmpty) StorageEmpty(state, page, its) else StorageList(state, its)
    }
    StorageFoot(storage, shown.entries.size)
}

/** What the Storage tab adds to the window's menu: it deletes the area that is showing, once the user has confirmed it. */
@Composable
internal fun storageMenuItems(storage: StorageState): List<MenuItem> =
    listOf(
        MenuItem(
            stringResource(R.string.devconsole_clear),
            FetchIcons.Delete,
            storage::askToClear,
            enabled = storage.editor == null && storage.kept.count > 0,
        ),
    )

@get:StringRes
private val StorageArea.label: Int
    get() =
        when (this) {
            StorageArea.Cookies -> R.string.devconsole_storage_cookies
            StorageArea.Local -> R.string.devconsole_storage_local
            StorageArea.Session -> R.string.devconsole_storage_session
        }

/** How many there are, with those that are not shown. */
private val StorageRead.Kept?.count: Int get() = this?.let { entries.size + omitted } ?: 0

@Composable
private fun StorageAreas(storage: StorageState) {
    DevConsoleFilterRow(storage, hint = R.string.devconsole_storage_search) {
        for (area in StorageArea.entries) {
            DevConsoleChip(stringResource(area.label), storage.area == area, { storage.select(area) })
        }
    }
}

@Composable
private fun StorageList(
    state: DevConsoleState,
    shown: ShownStorage,
) {
    val omitted = (shown.read as? StorageRead.Kept)?.omitted ?: 0
    val keys = remember(shown.entries) { shown.entries.rowKeys() }
    DisposableEffect(shown.entries) {
        // It would stay with the row that was first, over which a new one could not be seen.
        if (!shown.list.canScrollBackward) shown.list.requestScrollToItem(0)
        onDispose {}
    }
    Box(Modifier.fillMaxSize()) {
        DevConsoleGroup(shown.list, DEV_CONSOLE_STORAGE_TAG) {
            itemsIndexed(shown.entries, key = { index, _ -> keys[index] }) { index, entry ->
                DevConsoleListRow(isFirst = index == 0) {
                    StoredRow(entry, onClick = { state.storage.open(entry) })
                }
            }
            if (omitted > 0) {
                item(key = OMITTED) {
                    DevConsoleListRow(isFirst = false) {
                        DevConsoleNote(pluralStringResource(R.plurals.devconsole_storage_omitted, omitted, omitted))
                    }
                }
            }
            if (state.status == DevConsoleStatus.Ended) {
                item(key = ENDED) { DevConsoleListRow(isFirst = false) { DevConsoleEnded(onRetry = state::retry) } }
            }
        }
    }
}

/** What each is known by while its value changes. A page can have cookies that nothing it tells sets apart, which are then told by their order. */
internal fun List<StoredEntry>.rowKeys(): List<String> {
    val seen = HashMap<List<Any>, Int>()
    return map { entry ->
        val same =
            when (entry) {
                is StoredCookie -> listOf(entry.name, entry.domain, entry.isHostOnly, entry.path, entry.isPartitioned)
                is StoredItem -> listOf(entry.name)
            }
        "${seen.merge(same, 1, Int::plus)} $same"
    }
}

/** Its name and what sets it apart, over its value. */
@Composable
private fun StoredRow(
    entry: StoredEntry,
    onClick: () -> Unit,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val code = FetchTheme.typography.code.copy(textDirection = TextDirection.Ltr)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(GlassGroupItemShape)
            .clickable(onClick = onClick)
            .testTag(DEV_CONSOLE_STORED_TAG)
            .heightIn(min = spacing.touchTarget)
            .padding(horizontal = spacing.sm, vertical = 6.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm), verticalAlignment = Alignment.CenterVertically) {
            Text(
                visibleText(entry.name),
                style = code,
                color = colors.content,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (entry is StoredCookie) {
                if (entry.isHttpOnly) StoredMark(R.string.devconsole_storage_http_only)
                if (entry.isPartitioned) StoredMark(R.string.devconsole_storage_partitioned)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
            Text(
                // On one line, however many it has, and no more of it than could be seen.
                visibleText(entry.value.take(MAX_SEEN)).replace('\n', ' '),
                style = code,
                color = colors.contentMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (entry is StoredCookie) {
                Text(
                    visibleText("${if (entry.isHostOnly) "" else "."}${entry.domain}${entry.path}").take(MAX_PLACE),
                    style = FetchTheme.typography.caption.copy(textDirection = TextDirection.Ltr),
                    color = colors.contentMuted,
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                )
            }
        }
    }
}

@Composable
private fun StoredMark(
    @StringRes name: Int,
) = Text(
    stringResource(name),
    style = FetchTheme.typography.caption,
    color = FetchTheme.colors.contentMuted,
    maxLines = 1,
)

/** How many there are, and what can be done beside opening one. */
@Composable
private fun StorageFoot(
    storage: StorageState,
    shown: Int,
) {
    val isCookies = storage.area == StorageArea.Cookies
    val kept = storage.kept
    Row(
        Modifier.fillMaxWidth().padding(start = FetchTheme.spacing.lg, end = FetchTheme.spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val all = kept.count
        val counted =
            pluralStringResource(if (isCookies) R.plurals.devconsole_cookies else R.plurals.devconsole_items, all, all)
        Text(
            text =
                when {
                    kept == null -> ""
                    shown == all -> counted
                    else -> stringResource(R.string.devconsole_storage_shown, shown, counted)
                },
            style = FetchTheme.typography.caption,
            color = FetchTheme.colors.contentMuted,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        LibraryIconButton(FetchIcons.Refresh, stringResource(R.string.devconsole_storage_refresh), storage::refresh)
        // What is added goes to the page that has been read.
        if (kept != null) {
            val add = if (isCookies) R.string.devconsole_storage_add_cookie else R.string.devconsole_storage_add_item
            LibraryIconButton(FetchIcons.Plus, stringResource(add), storage::add, tint = FetchTheme.colors.accent)
        }
    }
}

@Composable
private fun StorageEmpty(
    state: DevConsoleState,
    page: DevConsolePage,
    shown: ShownStorage,
) {
    val storage = state.storage
    val again = stringResource(R.string.devconsole_retry) to storage::refresh
    val read = shown.read
    when {
        page.host == null -> {
            DevConsoleSays(R.string.devconsole_no_page, R.string.devconsole_storage_no_page)
        }

        state.status == DevConsoleStatus.Ended -> {
            DevConsoleSays(
                R.string.devconsole_ended,
                R.string.devconsole_storage_ended,
                stringResource(R.string.devconsole_retry) to state::retry,
            )
        }

        read is StorageRead.Kept -> {
            when {
                read.entries.isNotEmpty() -> {
                    DevConsoleSays(
                        R.string.devconsole_no_match,
                        if (shown.isPartlySearched) {
                            R.string.devconsole_storage_no_match_in_part
                        } else {
                            R.string.devconsole_storage_no_match
                        },
                    )
                }

                read.omitted > 0 -> {
                    DevConsoleSays(
                        R.string.devconsole_storage_all_omitted,
                        R.string.devconsole_storage_all_omitted_detail,
                    )
                }

                else -> {
                    StorageHasNone(shown.area, storage::add)
                }
            }
        }

        read == StorageRead.Blocked -> {
            DevConsoleSays(R.string.devconsole_storage_blocked, null, again)
        }

        read == StorageRead.TimedOut -> {
            DevConsoleSays(R.string.devconsole_storage_busy, null, again)
        }

        read == StorageRead.Unavailable -> {
            DevConsoleSays(
                R.string.devconsole_storage_unavailable,
                R.string.devconsole_storage_unavailable_detail,
                again,
            )
        }

        else -> {
            // Mostly over before it could be read.
            var isSlow by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                delay(SLOW_MS)
                isSlow = true
            }
            if (isSlow) DevConsoleSays(R.string.devconsole_connecting, null)
        }
    }
}

@Composable
private fun StorageHasNone(
    area: StorageArea,
    onAdd: () -> Unit,
) {
    val isCookies = area == StorageArea.Cookies
    DevConsoleSays(
        when (area) {
            StorageArea.Cookies -> R.string.devconsole_storage_no_cookies
            StorageArea.Local -> R.string.devconsole_storage_no_local
            StorageArea.Session -> R.string.devconsole_storage_no_session
        },
        null,
        stringResource(
            if (isCookies) R.string.devconsole_storage_add_cookie else R.string.devconsole_storage_add_item,
        ) to onAdd,
    )
}

/** Asks before all of the [area] goes that [kept] is of, shown or not. */
@Composable
private fun ClearDialog(
    area: StorageArea,
    kept: StorageRead.Kept,
    onCancel: () -> Unit,
    onClear: () -> Unit,
) {
    val title =
        when (area) {
            StorageArea.Cookies -> R.string.devconsole_storage_clear_cookies_title
            StorageArea.Local -> R.string.devconsole_storage_clear_local_title
            StorageArea.Session -> R.string.devconsole_storage_clear_session_title
        }
    val detail =
        if (area == StorageArea.Cookies) {
            R.plurals.devconsole_storage_clear_cookies_detail
        } else {
            R.plurals.devconsole_storage_clear_detail
        }
    PromptDialog(
        title = stringResource(title, visibleText(kept.host)),
        body = pluralStringResource(detail, kept.count, kept.count),
        onDismissRequest = onCancel,
        actions = {
            PromptAction(text = stringResource(R.string.devconsole_storage_cancel), onClick = onCancel)
            PromptAction(
                text = stringResource(R.string.devconsole_storage_delete),
                onClick = onClear,
                emphasis = ActionEmphasis.Destructive,
                modifier = Modifier.testTag(DEV_CONSOLE_CLEAR_TAG),
            )
        },
    )
}

private const val OMITTED = "omitted"
private const val ENDED = "ended"
private const val SLOW_MS = 400L
private const val MAX_SEEN = 200
private const val MAX_PLACE = 40
private const val LIST = ""

const val DEV_CONSOLE_STORAGE_TAG = "dev_console_storage"
const val DEV_CONSOLE_STORED_TAG = "dev_console_stored"
const val DEV_CONSOLE_CLEAR_TAG = "dev_console_clear"
