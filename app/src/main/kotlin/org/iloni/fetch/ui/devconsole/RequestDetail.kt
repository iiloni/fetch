package org.iloni.fetch.ui.devconsole

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.CapturedText
import org.iloni.fetch.core.engine.HttpHeader
import org.iloni.fetch.core.engine.NetworkStatus
import org.iloni.fetch.ui.GLASS_GROUP_INSET
import org.iloni.fetch.ui.GlassGroupLine
import org.iloni.fetch.ui.browser.MenuItem
import org.iloni.fetch.ui.glassGroup
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.library.LibraryIconButton
import org.iloni.fetch.ui.library.LibraryMenuButton
import org.iloni.fetch.ui.library.LibrarySectionHeader
import org.iloni.fetch.ui.library.dissolvingEdges
import org.iloni.fetch.ui.window.keepsSidewaysDrags

/** A request with what came back for it, as far as that is known, which it keeps while it is on its way out. */
internal data class OpenedRequest(
    val request: NetworkItem.Request,
    val body: ResponseBody?,
)

/** All that is known of the one that is [opened], in the place of the list. Whatever it says is text, and nothing in it can be followed. */
@Composable
internal fun ColumnScope.RequestDetail(
    state: DevConsoleState,
    opened: OpenedRequest,
    page: DevConsolePage,
    hasTitle: Boolean,
) {
    val log = state.network
    val (request, body) = opened
    val entry = request.entry
    LaunchedEffect(entry.id, entry.hasResponseBody) {
        if (entry.hasResponseBody && body == null) state.readBody(entry.id)
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = FetchTheme.spacing.xs).keepsSidewaysDrags(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LibraryIconButton(
            FetchIcons.ArrowBack,
            stringResource(R.string.devconsole_request_back),
            log::closeOpened,
            points = true,
        )
        DevConsoleChips(Modifier.weight(1f)) {
            for (section in NetworkSection.entries) {
                if (section == NetworkSection.Payload && entry.payload == null) continue
                DevConsoleChip(stringResource(section.label), log.section == section, { log.section = section })
            }
        }
        LibraryMenuButton(
            copyItems(opened, page.isPrivate),
            contentDescription = stringResource(R.string.devconsole_copy),
            icon = FetchIcons.Copy,
        )
    }
    if (hasTitle) {
        Text(
            text = "${visibleText(entry.method)} ${request.address.path}",
            style = FetchTheme.typography.code.copy(textDirection = TextDirection.Ltr),
            color = FetchTheme.colors.contentMuted,
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = FetchTheme.spacing.lg)
                    .padding(bottom = FetchTheme.spacing.xs)
                    .semantics { heading() },
        )
    }
    // Each begins at its top.
    DevConsolePlaces(state, log.section, opened, Modifier.weight(1f)) { section, (request, body) ->
        when (section) {
            NetworkSection.Summary -> {
                RequestSummary(request)
            }

            NetworkSection.Headers -> {
                RequestHeaders(request)
            }

            NetworkSection.Payload -> {
                request.entry.payload?.let { CapturedLines(log, it, R.string.devconsole_payload_cut) }
            }

            NetworkSection.Response -> {
                RequestResponse(log, request, body)
            }
        }
    }
}

@get:StringRes
private val NetworkSection.label: Int
    get() =
        when (this) {
            NetworkSection.Summary -> R.string.devconsole_section_summary
            NetworkSection.Headers -> R.string.devconsole_section_headers
            NetworkSection.Payload -> R.string.devconsole_section_payload
            NetworkSection.Response -> R.string.devconsole_section_response
        }

@Composable
private fun copyItems(
    opened: OpenedRequest,
    isPrivate: Boolean,
): List<MenuItem> {
    val context = LocalContext.current
    val haptics = FetchTheme.haptics
    val entry = opened.request.entry
    val body = (opened.body as? ResponseBody.Kept)?.body

    fun copy(text: String) {
        haptics.confirm()
        copyConsoleText(context, text, isPrivate)
    }
    val signsIn = SIGN_IN_HEADERS.any { entry.requestHeaders.valueOf(it) != null }
    return listOf(
        MenuItem(stringResource(R.string.devconsole_copy_url), null, { copy(visibleText(entry.url)) }),
        MenuItem(
            label = stringResource(R.string.devconsole_copy_curl),
            icon = null,
            onClick = { copy(curlCommand(entry)) },
            detail =
                when {
                    entry.payload?.isCut == true -> stringResource(R.string.devconsole_copy_curl_cut)
                    signsIn -> stringResource(R.string.devconsole_copy_curl_signs_in)
                    else -> null
                },
        ),
        MenuItem(
            label = stringResource(R.string.devconsole_copy_response),
            icon = null,
            onClick = { body?.let { copy(visibleText(it.text)) } },
            enabled = body != null,
        ),
    )
}

@Composable
private fun RequestSummary(request: NetworkItem.Request) {
    val context = LocalContext.current
    val entry = request.entry
    val status = entry.status
    val facts =
        listOfNotNull(
            R.string.devconsole_fact_url to visibleText(entry.url),
            R.string.devconsole_fact_method to visibleText(entry.method),
            R.string.devconsole_fact_status to request.fullStatus(),
            (status as? NetworkStatus.Redirected)?.let { R.string.devconsole_fact_redirect to visibleText(it.url) },
            R.string.devconsole_fact_type to
                listOfNotNull(
                    stringResource(entry.type.label),
                    entry.mimeType?.takeIf { it.isNotEmpty() }?.let(::visibleText),
                    stringResource(R.string.devconsole_in_frame).takeIf { entry.isFromFrame },
                ).joinToString(" · "),
            R.string.devconsole_fact_began to clockTime(entry.startedAt),
            entry.waitedMs?.let { R.string.devconsole_fact_waited to durationOf(it) },
            entry.durationMs?.let { R.string.devconsole_fact_duration to durationOf(it) },
            entry.requestSize?.let { R.string.devconsole_fact_sent to sizeOf(context, it) },
            entry.responseSize?.let { R.string.devconsole_fact_received to sizeOf(context, it) },
            (R.string.devconsole_fact_source to stringResource(R.string.devconsole_from_cache))
                .takeIf { entry.isFromCache },
        )
    DetailLines {
        itemsIndexed(facts) { index, (name, value) ->
            DevConsoleListRow(isFirst = index == 0) {
                Column(Modifier.semantics(mergeDescendants = true) {}.padding(DETAIL_ROOM)) {
                    Text(
                        stringResource(name),
                        style = FetchTheme.typography.caption,
                        color = FetchTheme.colors.contentMuted,
                    )
                    DetailText(value, color = if (name == R.string.devconsole_fact_status) request.color() else null)
                }
            }
        }
    }
}

@Composable
private fun NetworkItem.Request.fullStatus(): String =
    when (val status = entry.status) {
        NetworkStatus.BlockedAsTracker -> {
            stringResource(R.string.devconsole_status_blocked_detail)
        }

        NetworkStatus.Cancelled -> {
            stringResource(R.string.devconsole_status_cancelled_detail)
        }

        is NetworkStatus.Failed -> {
            stringResource(R.string.devconsole_status_failed_detail, visibleText(status.error))
        }

        else -> {
            val answer =
                entry.statusLine?.takeIf { it.isNotBlank() }?.let(::visibleText) ?: entry.statusCode?.toString()
            val open =
                when {
                    isPending -> stringResource(R.string.devconsole_status_pending_detail)
                    isLost -> stringResource(R.string.devconsole_status_lost_detail)
                    else -> null
                }
            listOfNotNull(answer, open).joinToString(" · ")
        }
    }

@Composable
private fun RequestHeaders(request: NetworkItem.Request) {
    val entry = request.entry
    val scroll = rememberScrollState()
    Column(
        Modifier
            .fillMaxSize()
            .dissolvingEdges(scroll)
            .verticalScroll(scroll)
            .padding(horizontal = FetchTheme.spacing.sm)
            .testTag(DEV_CONSOLE_DETAIL_TAG),
    ) {
        LibrarySectionHeader(stringResource(R.string.devconsole_headers_response), top = FetchTheme.spacing.xs)
        HeaderGroup(entry.responseHeaders)
        LibrarySectionHeader(stringResource(R.string.devconsole_headers_request))
        HeaderGroup(entry.requestHeaders)
    }
}

@Composable
private fun HeaderGroup(headers: List<HttpHeader>) {
    val muted = SpanStyle(color = FetchTheme.colors.contentMuted)
    Column(Modifier.fillMaxWidth().glassGroup().padding(GLASS_GROUP_INSET)) {
        if (headers.isEmpty()) {
            Text(
                stringResource(R.string.devconsole_headers_none),
                style = FetchTheme.typography.caption,
                color = FetchTheme.colors.contentMuted,
                modifier = Modifier.padding(DETAIL_ROOM),
            )
        }
        headers.forEachIndexed { index, (name, value) ->
            if (index > 0) GlassGroupLine()
            Text(
                text =
                    buildAnnotatedString {
                        withStyle(muted) { append("${visibleText(name)}: ") }
                        append(visibleText(value))
                    },
                style = FetchTheme.typography.code.copy(textDirection = TextDirection.Ltr),
                color = FetchTheme.colors.content,
                modifier = Modifier.padding(DETAIL_ROOM),
            )
        }
    }
}

@Composable
private fun RequestResponse(
    log: NetworkLog,
    request: NetworkItem.Request,
    body: ResponseBody?,
) {
    when {
        body is ResponseBody.Kept && body.body.text.isEmpty() -> {
            DevConsoleSays(R.string.devconsole_response_empty, null)
        }

        body is ResponseBody.Kept -> {
            CapturedLines(log, body.body, R.string.devconsole_response_cut)
        }

        body == ResponseBody.Gone -> {
            DevConsoleSays(R.string.devconsole_response_gone, R.string.devconsole_response_gone_detail)
        }

        request.isPending || request.entry.hasResponseBody -> {
            DevConsoleSays(R.string.devconsole_response_pending, null)
        }

        else -> {
            DevConsoleSays(R.string.devconsole_response_none, R.string.devconsole_response_none_detail)
        }
    }
}

/** What was sent or came back, with JSON laid out unless the user would rather have it as it was. */
@Composable
private fun CapturedLines(
    log: NetworkLog,
    captured: CapturedText,
    @StringRes cut: Int,
) {
    val pretty = remember(captured) { prettyJson(captured.text) }
    val lines =
        remember(captured, log.isFormatted) { textLines(pretty?.takeIf { log.isFormatted } ?: captured.text) }
    DetailLines {
        if (captured.isCut) {
            item {
                Text(
                    stringResource(cut),
                    style = FetchTheme.typography.caption,
                    color = FetchTheme.colors.contentMuted,
                    modifier = Modifier.padding(DETAIL_ROOM),
                )
            }
        }
        if (pretty != null) {
            item {
                DevConsoleTextButton(
                    stringResource(if (log.isFormatted) R.string.devconsole_as_sent else R.string.devconsole_format),
                ) { log.isFormatted = !log.isFormatted }
            }
        }
        items(lines) { DetailText(it, modifier = Modifier.padding(horizontal = FetchTheme.spacing.sm)) }
    }
}

@Composable
private fun DetailText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color? = null,
) = Text(
    text = text,
    style = FetchTheme.typography.code.copy(textDirection = TextDirection.Ltr),
    color = color ?: FetchTheme.colors.content,
    modifier = modifier,
)

@Composable
private fun DetailLines(rows: LazyListScope.() -> Unit) {
    Box(Modifier.fillMaxSize()) {
        DevConsoleGroup(rememberLazyListState(), DEV_CONSOLE_DETAIL_TAG, rows)
    }
}

/** Around a line in a group, as a row that can be tapped has it. */
private val DETAIL_ROOM = PaddingValues(horizontal = 8.dp, vertical = 4.dp)

private val SIGN_IN_HEADERS = listOf("cookie", "authorization")

const val DEV_CONSOLE_DETAIL_TAG = "dev_console_detail"
