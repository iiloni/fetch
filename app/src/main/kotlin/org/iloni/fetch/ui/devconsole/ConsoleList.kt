package org.iloni.fetch.ui.devconsole

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.ConsoleAction
import org.iloni.fetch.core.engine.ConsoleLevel
import org.iloni.fetch.ui.icons.FetchIcons

/** The [shown] rows, the newest last. It stays with the newest as they come, unless the user has scrolled away from it. */
@Composable
internal fun ConsoleList(
    state: DevConsoleState,
    shown: List<ConsoleItem>,
    page: DevConsolePage,
    modifier: Modifier = Modifier,
) {
    val log = state.console
    val list = rememberLazyListState(initialFirstVisibleItemIndex = shown.lastIndex)
    var follows by remember { mutableStateOf(true) }
    LaunchedEffect(list) {
        snapshotFlow { list.isScrollInProgress }.collect { if (!it) follows = !list.canScrollForward }
    }
    LaunchedEffect(shown) {
        if (follows && !list.isScrollInProgress) list.requestScrollToItem(shown.lastIndex)
    }
    Box(modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().testTag(DEV_CONSOLE_LIST_TAG),
            state = list,
            contentPadding = PaddingValues(vertical = FetchTheme.spacing.xs),
        ) {
            items(shown, key = { it.id }, contentType = { it is ConsoleItem.Note }) { item ->
                if (item is ConsoleItem.Note) {
                    ConsoleNote(item)
                } else {
                    ConsoleRow(item, log.isOpen(item), page.isPrivate, onClick = { log.toggle(item) })
                }
                HorizontalDivider(color = FetchTheme.colors.border.copy(alpha = LINE_ALPHA))
            }
            if (state.status == DevConsoleStatus.Ended) {
                item(key = "ended") { ConsoleEnded(onRetry = state::retry) }
            }
        }
        val isBehind by remember(list) { derivedStateOf { !follows && list.canScrollForward } }
        if (isBehind) {
            val label = stringResource(R.string.devconsole_newest)
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .size(FetchTheme.spacing.touchTarget)
                    .clip(CircleShape)
                    .clickable(role = Role.Button) {
                        follows = true
                        list.requestScrollToItem(shown.lastIndex)
                    }.semantics { contentDescription = label },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    FetchIcons.ChevronDown,
                    contentDescription = null,
                    tint = FetchTheme.colors.content,
                    modifier =
                        Modifier
                            .background(FetchTheme.colors.secondary, CircleShape)
                            .padding(FetchTheme.spacing.sm)
                            .size(20.dp),
                )
            }
        }
    }
}

/** How a row stands out: its color, a sign beside it for those who cannot tell colors apart, and what it is read out as. */
private data class RowLook(
    val sign: String,
    val name: String,
    val color: Color,
    val isWashed: Boolean = false,
)

@Composable
private fun ConsoleItem.look(): RowLook {
    val colors = FetchTheme.colors
    return when (this) {
        is ConsoleItem.Message -> {
            when (entry.level) {
                ConsoleLevel.Error -> {
                    RowLook("×", stringResource(R.string.devconsole_level_error), colors.destructive, isWashed = true)
                }

                ConsoleLevel.Warning -> {
                    RowLook(
                        "!",
                        stringResource(R.string.devconsole_level_warning),
                        colors.groups.amber,
                        isWashed = true,
                    )
                }

                ConsoleLevel.Info -> {
                    RowLook("i", stringResource(R.string.devconsole_level_info), colors.content)
                }

                ConsoleLevel.Log -> {
                    RowLook("", stringResource(R.string.devconsole_level_log), colors.content)
                }

                ConsoleLevel.Debug -> {
                    RowLook("", stringResource(R.string.devconsole_level_debug), colors.contentMuted)
                }
            }
        }

        is ConsoleItem.Typed -> {
            RowLook(PROMPT, stringResource(R.string.devconsole_typed), colors.contentMuted)
        }

        is ConsoleItem.Answer -> {
            RowLook(
                sign = "<",
                name = stringResource(if (isThrown) R.string.devconsole_level_error else R.string.devconsole_answer),
                color = if (isThrown) colors.destructive else colors.content,
                isWashed = isThrown,
            )
        }

        is ConsoleItem.Note -> {
            RowLook("", "", colors.contentMuted)
        }
    }
}

/** A row of a few lines, which a tap opens for all of it. Whatever it says is text, and nothing in it can be followed. */
@Composable
private fun ConsoleRow(
    item: ConsoleItem,
    isOpen: Boolean,
    isPrivate: Boolean,
    onClick: () -> Unit,
) {
    val spacing = FetchTheme.spacing
    val look = item.look()
    val message = item as? ConsoleItem.Message
    val style = FetchTheme.typography.code.copy(textDirection = TextDirection.Ltr)
    val isGroup = message?.entry?.action == ConsoleAction.Group
    Column(
        Modifier
            .fillMaxWidth()
            .background(if (look.isWashed) look.color.copy(alpha = WASH) else Color.Transparent)
            .clickable(onClick = onClick)
            .semantics { stateDescription = look.name }
            .testTag(DEV_CONSOLE_ROW_TAG)
            .heightIn(min = ROW_LEAST)
            .padding(horizontal = spacing.sm, vertical = 6.dp)
            .padding(start = GROUP_INDENT * (message?.depth ?: 0).coerceAtMost(DEEPEST_INDENT)),
        verticalArrangement = Arrangement.Center,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(look.sign, style = style, color = look.color, modifier = Modifier.width(SIGN_WIDTH), maxLines = 1)
            Text(
                text = if (isOpen) remember(item) { item.openText() } else item.text,
                style = if (isGroup) style.copy(fontWeight = FontWeight.SemiBold) else style,
                color = look.color,
                maxLines = if (isOpen) Int.MAX_VALUE else CLOSED_LINES,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (message != null && message.count > 1) RowCount(message.count)
        }
        if (isOpen) ConsoleRowFoot(item, isPrivate)
    }
}

@Composable
private fun RowCount(count: Int) {
    val spoken = pluralStringResource(R.plurals.devconsole_times, count, count)
    Text(
        text = count.toString(),
        style = FetchTheme.typography.caption,
        color = FetchTheme.colors.content,
        maxLines = 1,
        modifier =
            Modifier
                .background(FetchTheme.colors.secondary, CircleShape)
                .padding(horizontal = 6.dp)
                .semantics { contentDescription = spoken },
    )
}

/** When and where an open row was logged, and what copies it. */
@Composable
private fun ConsoleRowFoot(
    item: ConsoleItem,
    isPrivate: Boolean,
) {
    val context = LocalContext.current
    val haptics = FetchTheme.haptics
    val colors = FetchTheme.colors
    val entry = (item as? ConsoleItem.Message)?.entry
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text =
                listOfNotNull(
                    entry?.time?.let(::clockTime),
                    entry?.source?.let(::visibleText),
                    entry?.frame?.let { stringResource(R.string.devconsole_from_frame, visibleText(it)) },
                ).joinToString(" · "),
            style = FetchTheme.typography.caption.copy(textDirection = TextDirection.Ltr),
            color = colors.contentMuted,
            modifier = Modifier.weight(1f).padding(start = SIGN_WIDTH + 6.dp),
        )
        TextButton(stringResource(R.string.devconsole_copy)) {
            haptics.confirm()
            copyConsoleText(context, item.openText(), isPrivate)
        }
    }
}

private fun ConsoleItem.openText(): String =
    when (this) {
        is ConsoleItem.Message -> wholeText(entry.values)
        is ConsoleItem.Answer -> wholeText(listOf(value))
        is ConsoleItem.Typed, is ConsoleItem.Note -> text
    }

@Composable
private fun ConsoleNote(note: ConsoleItem.Note) {
    val text =
        when (note.kind) {
            ConsoleItem.Note.Kind.Navigated -> {
                stringResource(R.string.devconsole_note_navigated, note.detail)
            }

            ConsoleItem.Note.Kind.Dropped -> {
                pluralStringResource(R.plurals.devconsole_note_dropped, note.count, note.count)
            }

            ConsoleItem.Note.Kind.ProcessEnded -> {
                stringResource(R.string.devconsole_note_process)
            }

            ConsoleItem.Note.Kind.ClearKept -> {
                stringResource(R.string.devconsole_note_clear)
            }

            ConsoleItem.Note.Kind.StillRunning -> {
                stringResource(R.string.devconsole_note_running)
            }

            ConsoleItem.Note.Kind.CannotRun -> {
                stringResource(R.string.devconsole_note_unavailable)
            }
        }
    Text(
        text = text,
        style = FetchTheme.typography.caption,
        color = FetchTheme.colors.contentMuted,
        modifier = Modifier.fillMaxWidth().padding(horizontal = FetchTheme.spacing.md, vertical = 6.dp),
    )
}

@Composable
private fun ConsoleEnded(onRetry: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = FetchTheme.spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.devconsole_ended),
            style = FetchTheme.typography.caption,
            color = FetchTheme.colors.content,
            modifier = Modifier.weight(1f),
        )
        TextButton(stringResource(R.string.devconsole_retry), onRetry)
    }
}

/** What stands in for a list with nothing in it, and what can be done about that. */
@Composable
internal fun ConsoleEmpty(
    state: DevConsoleState,
    page: DevConsolePage,
) {
    val log = state.console
    val reload = stringResource(R.string.devconsole_reload) to page.onReload
    when {
        page.host == null -> {
            ConsoleSays(R.string.devconsole_no_page, R.string.devconsole_no_page_detail)
        }

        state.status == DevConsoleStatus.Ended -> {
            ConsoleSays(
                R.string.devconsole_ended,
                R.string.devconsole_ended_detail,
                stringResource(R.string.devconsole_retry) to state::retry,
            )
        }

        log.items.isNotEmpty() -> {
            ConsoleSays(R.string.devconsole_no_match, R.string.devconsole_no_match_detail)
        }

        state.status == DevConsoleStatus.Attached -> {
            ConsoleSays(R.string.devconsole_empty, R.string.devconsole_empty_detail, reload)
        }

        else -> {
            // Mostly over before it could be read.
            var isSlow by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                delay(SLOW_MS)
                isSlow = true
            }
            if (isSlow) ConsoleSays(R.string.devconsole_connecting, null)
        }
    }
}

@Composable
private fun ConsoleSays(
    title: Int,
    detail: Int?,
    action: Pair<String, () -> Unit>? = null,
) {
    val colors = FetchTheme.colors
    val type = FetchTheme.typography
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            // Large text or a low window can leave it too little room.
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = FetchTheme.spacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(title), style = type.label, color = colors.content, textAlign = TextAlign.Center)
            detail?.let {
                Text(
                    stringResource(it),
                    style = type.caption,
                    color = colors.contentMuted,
                    textAlign = TextAlign.Center,
                )
            }
            action?.let { (label, onClick) -> TextButton(label, onClick) }
        }
    }
}

@Composable
private fun TextButton(
    label: String,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .heightIn(min = FetchTheme.spacing.touchTarget)
            .clip(FetchTheme.shapes.control)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = FetchTheme.spacing.md),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = FetchTheme.typography.label, color = FetchTheme.colors.accent)
    }
}

private const val CLOSED_LINES = 3
private const val WASH = 0.08f
private const val LINE_ALPHA = 0.5f
private const val DEEPEST_INDENT = 6
private const val SLOW_MS = 400L
private val GROUP_INDENT = 12.dp
private val SIGN_WIDTH = 10.dp
private val ROW_LEAST = 30.dp

const val DEV_CONSOLE_LIST_TAG = "dev_console_list"
const val DEV_CONSOLE_ROW_TAG = "dev_console_row"
