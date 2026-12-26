package org.iloni.fetch.ui.devconsole

import android.content.Context
import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.NetworkStatus
import org.iloni.fetch.core.engine.ResourceType
import org.iloni.fetch.ui.browser.MenuItem
import org.iloni.fetch.ui.icons.FetchIcons

/** What the [page] asks the network for, or one request of it in its place. In a low window the filters give their room to the list. */
@Composable
internal fun NetworkTab(
    state: DevConsoleState,
    page: DevConsolePage,
    modifier: Modifier = Modifier,
) {
    val log = state.network
    BoxWithConstraints(modifier) {
        val room = maxHeight
        DevConsolePlaces(
            state = state,
            key = log.opened?.id ?: LIST,
            value = log.opened?.let { OpenedRequest(it, log.body) },
            modifier = Modifier.fillMaxSize(),
            depth = { if (it == LIST) 0 else 1 },
        ) { _, opened ->
            Column(Modifier.fillMaxSize()) {
                if (opened != null) {
                    RequestDetail(state, opened, page, hasTitle = room >= ROOM_FOR_FILTERS)
                } else {
                    NetworkRequests(state, page, hasRoom = room >= ROOM_FOR_NETWORK_FILTERS)
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.NetworkRequests(
    state: DevConsoleState,
    page: DevConsolePage,
    hasRoom: Boolean,
) {
    val log = state.network
    if (hasRoom || log.isSearching || log.filter != NetworkFilter.All) NetworkFilters(log)
    val shown = log.shown()
    DevConsoleGround {
        DevConsolePlaces(state, shown.isEmpty(), shown, Modifier.fillMaxSize()) { isEmpty, requests ->
            if (isEmpty) {
                DevConsoleEmpty(state, page, hasItems = log.items.isNotEmpty(), EMPTY)
            } else {
                NetworkList(state, requests)
            }
        }
    }
    NetworkCount(log, shown)
}

/** What the Network tab adds to the window's menu. */
@Composable
internal fun networkMenuItems(log: NetworkLog): List<MenuItem> =
    listOf(
        MenuItem(
            stringResource(R.string.devconsole_clear),
            FetchIcons.Delete,
            log::clear,
            enabled = log.items.isNotEmpty(),
        ),
    )

@Composable
private fun NetworkFilters(log: NetworkLog) {
    DevConsoleFilterRow(log, hint = R.string.devconsole_network_search) {
        for (filter in NetworkFilter.entries) {
            val name =
                when (filter) {
                    NetworkFilter.All -> R.string.devconsole_filter_all
                    NetworkFilter.Fetch -> R.string.devconsole_filter_fetch
                    NetworkFilter.Documents -> R.string.devconsole_filter_documents
                    NetworkFilter.Code -> R.string.devconsole_filter_code
                    NetworkFilter.Media -> R.string.devconsole_filter_media
                    NetworkFilter.Errors -> R.string.devconsole_filter_errors
                }
            DevConsoleChip(
                label = stringResource(name),
                isSelected = log.filter == filter,
                onSelect = { log.filter = filter },
                count = if (filter == NetworkFilter.Errors) log.errors else 0,
            )
        }
    }
}

@Composable
private fun NetworkList(
    state: DevConsoleState,
    shown: List<NetworkItem>,
) {
    DevConsoleList(
        state = state,
        place = state.network.place,
        shown = shown,
        key = { it.id },
        newest = stringResource(R.string.devconsole_network_newest),
        tag = DEV_CONSOLE_REQUESTS_TAG,
        contentType = { it is NetworkItem.Navigated },
    ) { item ->
        when (item) {
            is NetworkItem.Navigated -> DevConsoleNote(stringResource(R.string.devconsole_note_navigated, item.url))
            is NetworkItem.Request -> RequestRow(item, onClick = { state.network.open(item) })
        }
    }
}

/** How it went, what was asked of whom, and what it took. */
@Composable
private fun RequestRow(
    request: NetworkItem.Request,
    onClick: () -> Unit,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val context = LocalContext.current
    val entry = request.entry
    val style = FetchTheme.typography.code.copy(textDirection = TextDirection.Ltr)
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (request.isError) colors.destructive.copy(alpha = WASH) else Color.Transparent)
            .clickable(onClick = onClick)
            .testTag(DEV_CONSOLE_REQUEST_TAG)
            .heightIn(min = spacing.touchTarget)
            .padding(horizontal = spacing.sm, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        val word = request.statusWord()
        Text(
            request.sign,
            style = style,
            color = request.color(),
            maxLines = 1,
            // A sign says nothing that the word does not.
            modifier =
                Modifier.widthIn(min = STATUS_WIDTH).then(
                    if (word !=
                        null
                    ) {
                        Modifier.clearAndSetSemantics {}
                    } else {
                        Modifier
                    },
                ),
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = "${visibleText(entry.method)} ${request.address.path}",
                style = style,
                color = if (request.isError) colors.destructive else colors.content,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
            Text(
                text =
                    listOfNotNull(
                        word,
                        request.address.host,
                        stringResource(entry.type.label),
                        stringResource(R.string.devconsole_cached).takeIf { entry.isFromCache },
                        entry.responseSize?.let { sizeOf(context, it) },
                        entry.durationMs?.let { durationOf(it) },
                    ).joinToString(" · "),
                style = FetchTheme.typography.caption.copy(textDirection = TextDirection.Ltr),
                color = colors.contentMuted,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
        }
    }
}

/** How many there are. Sizes are not added up, as many servers don't say them. */
@Composable
private fun NetworkCount(
    log: NetworkLog,
    shown: List<NetworkItem>,
) {
    val all = log.items.count { it is NetworkItem.Request }
    val some = shown.count { it is NetworkItem.Request }
    val requests = pluralStringResource(R.plurals.devconsole_requests, all, all)
    Text(
        text = if (some == all) requests else stringResource(R.string.devconsole_requests_shown, some, requests),
        style = FetchTheme.typography.caption,
        color = FetchTheme.colors.contentMuted,
        maxLines = 1,
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(start = FetchTheme.spacing.lg, end = FetchTheme.spacing.lg, top = FetchTheme.spacing.xs),
    )
}

/** The answer's status, or a sign in its place. */
private val NetworkItem.Request.sign: String
    get() =
        when (entry.status) {
            NetworkStatus.BlockedAsTracker, is NetworkStatus.Failed -> "×"
            NetworkStatus.Cancelled -> "–"
            else -> entry.statusCode?.toString() ?: if (isPending) "…" else "?"
        }

/** How it stands, where the answer's status does not say it. */
@Composable
@ReadOnlyComposable
private fun NetworkItem.Request.statusWord(): String? =
    when (entry.status) {
        NetworkStatus.BlockedAsTracker -> {
            R.string.devconsole_status_blocked
        }

        NetworkStatus.Cancelled -> {
            R.string.devconsole_status_cancelled
        }

        is NetworkStatus.Failed -> {
            R.string.devconsole_status_failed
        }

        else -> {
            when {
                entry.statusCode != null -> null
                isPending -> R.string.devconsole_status_pending
                else -> R.string.devconsole_status_none
            }
        }
    }?.let { stringResource(it) }

@Composable
@ReadOnlyComposable
internal fun NetworkItem.Request.color(): Color {
    val colors = FetchTheme.colors
    val code = entry.statusCode
    return when {
        isError -> colors.destructive
        entry.status == NetworkStatus.Cancelled || code == null -> colors.contentMuted
        code in REDIRECTS -> colors.groups.amber
        code in SUCCESSES -> colors.groups.green
        else -> colors.contentMuted
    }
}

@get:StringRes
internal val ResourceType.label: Int
    get() =
        when (this) {
            ResourceType.Document -> R.string.devconsole_type_document
            ResourceType.Frame -> R.string.devconsole_type_frame
            ResourceType.Script -> R.string.devconsole_type_script
            ResourceType.Stylesheet -> R.string.devconsole_type_stylesheet
            ResourceType.Fetch -> R.string.devconsole_type_fetch
            ResourceType.Image -> R.string.devconsole_type_image
            ResourceType.Media -> R.string.devconsole_type_media
            ResourceType.Font -> R.string.devconsole_type_font
            ResourceType.WebSocket -> R.string.devconsole_type_websocket
            ResourceType.Ping -> R.string.devconsole_type_ping
            ResourceType.Other -> R.string.devconsole_type_other
        }

internal fun sizeOf(
    context: Context,
    bytes: Long,
): String = Formatter.formatShortFileSize(context, bytes)

@Composable
@ReadOnlyComposable
internal fun durationOf(ms: Long): String =
    if (ms < SECOND) {
        stringResource(R.string.devconsole_ms, ms)
    } else {
        stringResource(
            R.string.devconsole_seconds,
            String.format(
                LocalLocale.current.platformLocale,
                "%.2f",
                ms / SECOND.toFloat(),
            ),
        )
    }

private val EMPTY =
    EmptyTexts(
        noPage = R.string.devconsole_network_no_page,
        ended = R.string.devconsole_network_ended,
        noMatch = R.string.devconsole_network_no_match,
        title = R.string.devconsole_network_empty,
        detail = R.string.devconsole_network_empty_detail,
    )

private const val SECOND = 1_000L
private val SUCCESSES = 200..299
private val REDIRECTS = 300..399
private val STATUS_WIDTH = 28.dp

/** Of what the tab has: two requests with the filters and the count around them. */
private val ROOM_FOR_NETWORK_FILTERS = 160.dp

/** The place of the list, among those of the requests by their id. */
private const val LIST = ""

const val DEV_CONSOLE_REQUESTS_TAG = "dev_console_requests"
const val DEV_CONSOLE_REQUEST_TAG = "dev_console_request"
