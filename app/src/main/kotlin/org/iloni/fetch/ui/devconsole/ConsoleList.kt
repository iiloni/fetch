package org.iloni.fetch.ui.devconsole

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.ConsoleAction
import org.iloni.fetch.core.engine.ConsoleLevel
import org.iloni.fetch.ui.GlassGroupItemShape
import org.iloni.fetch.ui.library.foldUp
import org.iloni.fetch.ui.library.unfoldBelow

/** The [shown] rows of a [filter], the newest last. */
@Composable
internal fun ConsoleList(
    state: DevConsoleState,
    filter: ConsoleFilter,
    shown: List<ConsoleItem>,
    page: DevConsolePage,
) {
    val log = state.console
    DevConsoleList(
        state = state,
        place = log.places.of(filter),
        shown = shown,
        key = { it.id },
        newest = stringResource(R.string.devconsole_newest),
        tag = DEV_CONSOLE_LIST_TAG,
        contentType = { it is ConsoleItem.Note },
    ) { item ->
        if (item is ConsoleItem.Note) {
            ConsoleNote(item)
        } else {
            ConsoleRow(item, log.isOpen(item), page.isPrivate, onClick = { log.toggle(item) })
        }
    }
}

/** How a row stands out: its color, a sign beside it for those who cannot tell colors apart, and what it is read out as. */
private data class RowLook(
    val sign: String,
    val name: String,
    val color: Color,
)

@Composable
private fun ConsoleItem.look(): RowLook {
    val colors = FetchTheme.colors
    return when (this) {
        is ConsoleItem.Message -> {
            when (entry.level) {
                ConsoleLevel.Error -> {
                    RowLook("×", stringResource(R.string.devconsole_level_error), colors.destructive)
                }

                ConsoleLevel.Warning -> {
                    RowLook(
                        "!",
                        stringResource(R.string.devconsole_level_warning),
                        colors.groups.amber,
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
    val motion = FetchTheme.motion
    val look = item.look()
    val message = item as? ConsoleItem.Message
    val style = FetchTheme.typography.code.copy(textDirection = TextDirection.Ltr)
    val isGroup = message?.entry?.action == ConsoleAction.Group
    Column(
        Modifier
            .fillMaxWidth()
            .clip(GlassGroupItemShape)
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
                modifier =
                    Modifier
                        .weight(1f)
                        .then(if (motion.reducedMotion) Modifier else Modifier.animateContentSize(motion.pane())),
            )
            if (message != null && message.count > 1) RowCount(message.count)
        }
        AnimatedVisibility(isOpen, enter = motion.unfoldBelow(), exit = motion.foldUp()) {
            ConsoleRowFoot(item, isPrivate)
        }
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
        DevConsoleTextButton(stringResource(R.string.devconsole_copy)) {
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
    DevConsoleNote(text)
}

private const val CLOSED_LINES = 3
private const val DEEPEST_INDENT = 6
private val GROUP_INDENT = 12.dp
private val SIGN_WIDTH = 10.dp
private val ROW_LEAST = 30.dp

const val DEV_CONSOLE_LIST_TAG = "dev_console_list"
const val DEV_CONSOLE_ROW_TAG = "dev_console_row"
