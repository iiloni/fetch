package org.iloni.fetch.ui.devconsole

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.browser.MenuItem
import org.iloni.fetch.ui.copyText
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.library.LibraryIconButton
import org.iloni.fetch.ui.library.SearchField
import org.iloni.fetch.ui.window.EdgeWindowGrip
import org.iloni.fetch.ui.window.EdgeWindowState
import org.iloni.fetch.ui.window.draggedBy
import org.iloni.fetch.ui.window.keepsSidewaysDrags

/** What the [page] logs, and a line to run code in it. In a [window] too low for more, the filters give their room to the list. */
@Composable
internal fun ConsoleTab(
    state: DevConsoleState,
    window: EdgeWindowState,
    page: DevConsolePage,
    modifier: Modifier = Modifier,
) {
    val log = state.console
    BoxWithConstraints(modifier) {
        val isFiltered = log.isSearching || log.filter != ConsoleFilter.All
        val hasFilters = isFiltered || maxHeight >= ROOM_FOR_FILTERS
        Column(Modifier.fillMaxSize()) {
            if (hasFilters) ConsoleFilters(log)
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = FetchTheme.spacing.sm)
                    .clip(FetchTheme.shapes.pillInnerSmall)
                    .background(FetchTheme.colors.background),
            ) {
                val shown = log.shown()
                if (shown.isEmpty()) {
                    ConsoleEmpty(state, page)
                } else {
                    ConsoleList(state, shown, page)
                }
            }
            val isAtTop = !window.edge.isSide
            ConsoleInput(
                log = log,
                canRun = page.host != null && state.status == DevConsoleStatus.Attached,
                onRun = state::run,
                // The whole foot is taken hold of, as the grip alone would be hard to hit.
                modifier = if (isAtTop) Modifier.draggedBy(window.resizing) else Modifier,
            )
            if (isAtTop) EdgeWindowGrip(window) else Spacer(Modifier.size(FetchTheme.spacing.sm))
        }
    }
}

/** What the Console adds to the window's menu. */
@Composable
internal fun consoleMenuItems(
    log: ConsoleLog,
    page: DevConsolePage,
): List<MenuItem> {
    val context = LocalContext.current
    val haptics = FetchTheme.haptics
    val hasText = log.items.isNotEmpty()
    return listOf(
        MenuItem(stringResource(R.string.devconsole_clear), FetchIcons.Delete, log::clear, enabled = hasText),
        MenuItem(
            label = stringResource(R.string.devconsole_copy_all),
            icon = FetchIcons.Copy,
            onClick = {
                haptics.confirm()
                copyConsoleText(context, log.copied(), page.isPrivate)
            },
            enabled = hasText,
        ),
        MenuItem(
            label = stringResource(R.string.devconsole_preserve),
            icon = FetchIcons.Pin,
            onClick = { log.isPreserved = !log.isPreserved },
            checked = log.isPreserved,
        ),
    )
}

internal fun copyConsoleText(
    context: Context,
    text: String,
    isPrivate: Boolean,
) = copyText(context, text, R.string.devconsole_clip_label, R.string.devconsole_copied, isPrivate)

@Composable
private fun ConsoleFilters(log: ConsoleLog) {
    val spacing = FetchTheme.spacing
    Row(
        Modifier.fillMaxWidth().padding(start = spacing.sm, end = spacing.xs).keepsSidewaysDrags(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (log.isSearching) {
            SearchField(
                query = log.query,
                onQueryChange = { log.query = it },
                hint = stringResource(R.string.devconsole_search),
                modifier = Modifier.weight(1f),
                ready = true,
            )
            // The field has a cross of its own while there is something in it.
            LibraryIconButton(
                FetchIcons.ChevronUp,
                stringResource(R.string.devconsole_search_close),
                log::endSearch,
            )
        } else {
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                for (filter in ConsoleFilter.entries) FilterChip(log, filter)
            }
            LibraryIconButton(FetchIcons.Search, stringResource(R.string.devconsole_search), log::startSearch)
        }
    }
}

@Composable
private fun FilterChip(
    log: ConsoleLog,
    filter: ConsoleFilter,
) {
    val colors = FetchTheme.colors
    val isSelected = log.filter == filter
    val (name, count) =
        when (filter) {
            ConsoleFilter.All -> R.string.devconsole_filter_all to 0
            ConsoleFilter.Errors -> R.string.devconsole_filter_errors to log.errors
            ConsoleFilter.Warnings -> R.string.devconsole_filter_warnings to log.warnings
            ConsoleFilter.Logs -> R.string.devconsole_filter_logs to 0
        }
    val label = stringResource(name)
    Box(
        Modifier
            .heightIn(min = FetchTheme.spacing.touchTarget)
            .clip(FetchTheme.shapes.control)
            .selectable(isSelected, role = Role.Tab, onClick = { log.filter = filter }),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (count > 0) stringResource(R.string.devconsole_filter_count, label, count) else label,
            style = FetchTheme.typography.caption,
            color = if (isSelected) colors.onAccent else colors.content,
            maxLines = 1,
            modifier =
                Modifier
                    .background(if (isSelected) colors.accent else colors.glassField, FetchTheme.shapes.control)
                    .padding(horizontal = 10.dp, vertical = 7.dp),
        )
    }
}

/** Where code is typed. Up and down have what was run before. */
@Composable
private fun ConsoleInput(
    log: ConsoleLog,
    canRun: Boolean,
    onRun: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val style = FetchTheme.typography.code.copy(textDirection = TextDirection.Ltr)
    val hint = stringResource(R.string.devconsole_input)
    val code = log.draft.text.trim()
    val runs = canRun && code.isNotEmpty()
    val run = { if (runs) onRun(code) }
    Row(
        modifier.fillMaxWidth().padding(start = spacing.lg, end = spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = log.draft,
            onValueChange = { log.draft = it },
            singleLine = true,
            textStyle = style.copy(color = colors.content),
            cursorBrush = SolidColor(colors.accent),
            keyboardOptions =
                KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Go,
                ),
            keyboardActions = KeyboardActions(onGo = { run() }),
            modifier =
                Modifier
                    .weight(1f)
                    .keepsSidewaysDrags()
                    .onPreviewKeyEvent { event ->
                        val older = event.key == Key.DirectionUp
                        val isHistory = older || event.key == Key.DirectionDown
                        if (isHistory && event.type == KeyEventType.KeyDown) log.recall(older)
                        isHistory
                    }.semantics { contentDescription = hint }
                    .testTag(DEV_CONSOLE_INPUT_TAG),
            decorationBox = { field ->
                Row(
                    Modifier.heightIn(min = spacing.touchTarget),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                ) {
                    Text(PROMPT, style = style, color = colors.accent)
                    Box(Modifier.weight(1f)) {
                        if (log.draft.text.isEmpty()) {
                            Text(
                                hint,
                                style = style,
                                color = colors.contentMuted,
                                maxLines = 1,
                            )
                        }
                        field()
                    }
                }
            },
        )
        if (log.canRecallOlder || log.canRecallNewer) {
            HistoryButton(
                FetchIcons.ChevronUp,
                R.string.devconsole_older,
                log.canRecallOlder,
            ) { log.recall(older = true) }
            HistoryButton(
                FetchIcons.ChevronDown,
                R.string.devconsole_newer,
                log.canRecallNewer,
            ) { log.recall(older = false) }
        }
        ConsoleIconButton(
            FetchIcons.Play,
            stringResource(R.string.devconsole_run),
            enabled = runs,
            tint = colors.accent,
            onClick = run,
            modifier = Modifier.testTag(DEV_CONSOLE_RUN_TAG),
        )
    }
}

@Composable
private fun HistoryButton(
    icon: ImageVector,
    label: Int,
    enabled: Boolean,
    onClick: () -> Unit,
) = ConsoleIconButton(icon, stringResource(label), enabled, FetchTheme.colors.content, onClick)

@Composable
private fun ConsoleIconButton(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    tint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .size(FetchTheme.spacing.touchTarget)
            .clip(FetchTheme.shapes.control)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (enabled) tint else FetchTheme.colors.contentMuted.copy(alpha = DISABLED_ALPHA),
            modifier = Modifier.size(20.dp),
        )
    }
}

internal const val PROMPT = ">"
private const val DISABLED_ALPHA = 0.5f

/** Of what is below the header: a list of a few lines with the filters, the input and the grip around it. */
private val ROOM_FOR_FILTERS = 200.dp

const val DEV_CONSOLE_INPUT_TAG = "dev_console_input"
const val DEV_CONSOLE_RUN_TAG = "dev_console_run"
