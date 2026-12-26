package org.iloni.fetch.ui.devconsole

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.SameSite
import org.iloni.fetch.ui.browser.MenuItem
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.library.LibraryIconButton
import org.iloni.fetch.ui.library.LibraryMenuButton
import org.iloni.fetch.ui.prompts.ActionEmphasis
import org.iloni.fetch.ui.prompts.PromptAction
import org.iloni.fetch.ui.window.keepsSidewaysDrags
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** One entry of the page's storage, all of it to be read, changed and saved, in the place of the list. */
@Composable
internal fun ColumnScope.StorageEntry(
    state: DevConsoleState,
    editor: StorageEditor,
    page: DevConsolePage,
) {
    LaunchedEffect(editor, editor.stored) { if (editor.stored == StoredValue.Loading) state.readStored(editor) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = FetchTheme.spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LibraryIconButton(
            FetchIcons.ArrowBack,
            stringResource(R.string.devconsole_storage_back),
            state.storage::closeEditor,
            points = true,
        )
        val new = if (editor.isCookie) R.string.devconsole_storage_new_cookie else R.string.devconsole_storage_new_item
        Text(
            text = editor.original?.let { visibleText(it.name) } ?: stringResource(new),
            style = FetchTheme.typography.label,
            color = FetchTheme.colors.content,
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        if (editor.original != null) {
            LibraryMenuButton(
                copyItems(editor, page.isPrivate),
                contentDescription = stringResource(R.string.devconsole_copy),
                icon = FetchIcons.Copy,
            )
            if (editor.canDelete) {
                LibraryIconButton(
                    FetchIcons.Delete,
                    stringResource(R.string.devconsole_storage_delete),
                    { state.deleteStored(editor) },
                    Modifier.testTag(DEV_CONSOLE_DELETE_TAG),
                    tint = FetchTheme.colors.destructive,
                )
            }
        }
    }
    DevConsoleGround {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = FetchTheme.spacing.md, vertical = FetchTheme.spacing.sm),
            verticalArrangement = Arrangement.spacedBy(FetchTheme.spacing.sm),
        ) {
            NameAndValue(editor)
            if (editor.isCookie) CookieAttributes(editor)
        }
    }
}

/** Saves what [StorageEntry] shows, or says why it can't be. */
@Composable
internal fun StorageEntryFoot(
    state: DevConsoleState,
    editor: StorageEditor,
    modifier: Modifier = Modifier,
) {
    val focusManager = LocalFocusManager.current
    Row(
        modifier
            .fillMaxWidth()
            .padding(start = FetchTheme.spacing.lg, top = FetchTheme.spacing.xs, end = FetchTheme.spacing.sm),
        horizontalArrangement = Arrangement.spacedBy(FetchTheme.spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            editor.problem?.let { storageProblem(it, editor.host) }.orEmpty(),
            style = FetchTheme.typography.caption,
            color = FetchTheme.colors.destructive,
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
        )
        PromptAction(
            text = stringResource(R.string.devconsole_storage_save),
            onClick = {
                focusManager.clearFocus()
                state.saveStored(editor)
            },
            emphasis = ActionEmphasis.Primary,
            enabled = editor.canSave,
            modifier = Modifier.testTag(DEV_CONSOLE_SAVE_TAG),
        )
    }
}

@Composable
private fun copyItems(
    editor: StorageEditor,
    isPrivate: Boolean,
): List<MenuItem> {
    val context = LocalContext.current
    val haptics = FetchTheme.haptics

    // As the page has it, to be used elsewhere as it is. What is hidden in it is written out below its field.
    fun copy(text: String) {
        haptics.confirm()
        copyConsoleText(context, text, isPrivate)
    }
    return listOf(
        MenuItem(
            stringResource(R.string.devconsole_copy_value),
            null,
            { copy(editor.value) },
            enabled = editor.canCopyValue,
        ),
        MenuItem(stringResource(R.string.devconsole_copy_name), null, { copy(editor.name) }),
    )
}

@Composable
private fun ColumnScope.NameAndValue(editor: StorageEditor) {
    StorageField(
        name = if (editor.isCookie) R.string.devconsole_storage_name else R.string.devconsole_storage_key,
        text = editor.name,
        onChange = { editor.edit { name = it } },
        isReadOnly = editor.isLocked,
        tag = DEV_CONSOLE_NAME_TAG,
    )
    if (editor.stored == StoredValue.Cut) StorageCaption(stringResource(R.string.devconsole_storage_value_cut))
    if (editor.stored == StoredValue.Unread) {
        StorageCaption(stringResource(R.string.devconsole_storage_value_unread))
        if (!editor.isStale) DevConsoleTextButton(stringResource(R.string.devconsole_retry), editor::readAgain)
    }
    StorageField(
        name = R.string.devconsole_storage_value,
        text = editor.value,
        // A cookie has no lines, and one pasted with its line's end is meant without.
        onChange = { editor.edit { value = if (isCookie) it.filterNot { char -> char in "\r\n" } else it } },
        isReadOnly = editor.isLocked || editor.stored != StoredValue.Whole,
        tag = DEV_CONSOLE_VALUE_TAG,
        isSingleLine = false,
    )
}

@Composable
private fun ColumnScope.CookieAttributes(editor: StorageEditor) {
    val isReadOnly = editor.isLocked
    StorageField(
        name = R.string.devconsole_storage_domain,
        text = editor.domain,
        onChange = { editor.edit { domain = it } },
        isReadOnly = isReadOnly,
        tag = DEV_CONSOLE_DOMAIN_TAG,
    )
    StorageCaption(stringResource(R.string.devconsole_storage_domain_detail))
    StorageField(
        name = R.string.devconsole_storage_path,
        text = editor.path,
        onChange = { editor.edit { path = it } },
        isReadOnly = isReadOnly,
        tag = DEV_CONSOLE_PATH_TAG,
    )
    StorageChoice(R.string.devconsole_storage_expires) {
        val choices = listOf(CookieExpiry.Session, editor.firstExpiry) + EXPIRY_DAYS.map(CookieExpiry::In)
        for (expiry in choices.distinct()) {
            DevConsoleChip(
                expiry.label(),
                editor.expiry == expiry,
                { editor.edit { this.expiry = expiry } },
                comesIntoView = false,
            )
        }
    }
    StorageChoice(R.string.devconsole_storage_same_site) {
        for (sameSite in SameSite.entries) {
            val name =
                when (sameSite) {
                    SameSite.Unset -> R.string.devconsole_storage_same_site_unset
                    SameSite.None -> R.string.devconsole_storage_same_site_none
                    SameSite.Lax -> R.string.devconsole_storage_same_site_lax
                    SameSite.Strict -> R.string.devconsole_storage_same_site_strict
                }
            DevConsoleChip(
                stringResource(name),
                editor.sameSite == sameSite,
                { editor.edit { this.sameSite = sameSite } },
                comesIntoView = false,
            )
        }
    }
    StorageSwitch(R.string.devconsole_storage_secure, editor.isSecure, !isReadOnly) { editor.edit { isSecure = it } }
    StorageSwitch(R.string.devconsole_storage_http_only, editor.isHttpOnly, !isReadOnly) {
        editor.edit { isHttpOnly = it }
    }
    if (editor.isPartitioned) StorageCaption(stringResource(R.string.devconsole_storage_partitioned_detail))
}

@Composable
private fun CookieExpiry.label(): String =
    when (this) {
        CookieExpiry.Session -> {
            stringResource(R.string.devconsole_storage_expires_session)
        }

        is CookieExpiry.At -> {
            DateTimeFormatter
                .ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
                .format(Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()))
        }

        is CookieExpiry.In -> {
            pluralStringResource(R.plurals.devconsole_storage_expires_days, days, days)
        }
    }

@Composable
private fun StorageCaption(text: String) =
    Text(text, style = FetchTheme.typography.caption, color = FetchTheme.colors.contentMuted)

/** The [text] as the page has it. What can't be seen in it is written out below. */
@Composable
private fun StorageField(
    @StringRes name: Int,
    text: String,
    onChange: (String) -> Unit,
    isReadOnly: Boolean,
    tag: String,
    isSingleLine: Boolean = true,
) {
    val colors = FetchTheme.colors
    val label = stringResource(name)
    Column {
        StorageCaption(label)
        BasicTextField(
            value = text,
            onValueChange = onChange,
            readOnly = isReadOnly,
            singleLine = isSingleLine,
            maxLines = if (isSingleLine) 1 else MAX_LINES,
            textStyle = FetchTheme.typography.code.copy(color = colors.content, textDirection = TextDirection.Ltr),
            cursorBrush = SolidColor(colors.accent),
            keyboardOptions =
                KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    imeAction = if (isSingleLine) ImeAction.Next else ImeAction.Default,
                ),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .keepsSidewaysDrags()
                    .semantics { contentDescription = label }
                    .testTag(tag),
            decorationBox = { field ->
                Row(
                    Modifier
                        .heightIn(min = FetchTheme.spacing.touchTarget)
                        .background(colors.glassField, FetchTheme.shapes.control)
                        .padding(horizontal = FetchTheme.spacing.md, vertical = FetchTheme.spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) { field() }
            },
        )
        if (text.any(::isHidden)) {
            StorageCaption(stringResource(R.string.devconsole_storage_hidden, visibleText(text).take(MAX_HIDDEN)))
        }
    }
}

@Composable
private fun StorageChoice(
    @StringRes name: Int,
    chips: @Composable RowScope.() -> Unit,
) {
    Column {
        StorageCaption(stringResource(name))
        DevConsoleChips(Modifier.keepsSidewaysDrags(), chips)
    }
}

@Composable
private fun StorageSwitch(
    @StringRes name: Int,
    isOn: Boolean,
    isEnabled: Boolean,
    onChange: (Boolean) -> Unit,
) {
    val colors = FetchTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = FetchTheme.spacing.touchTarget)
            .toggleable(value = isOn, enabled = isEnabled, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(name),
            style = FetchTheme.typography.label,
            color = colors.content,
            modifier = Modifier.weight(1f),
        )
        Switch(
            checked = isOn,
            // The row toggles; the switch only shows the state.
            onCheckedChange = null,
            colors =
                SwitchDefaults.colors(
                    checkedThumbColor = colors.onAccent,
                    checkedTrackColor = colors.accent,
                    checkedBorderColor = colors.accent,
                    uncheckedThumbColor = colors.contentMuted,
                    uncheckedTrackColor = colors.secondary,
                    uncheckedBorderColor = colors.border,
                ),
        )
    }
}

/** What [problem] is, for a page at [host]. */
@Composable
internal fun storageProblem(
    problem: StorageProblem,
    host: String,
): String =
    when (problem) {
        StorageProblem.NoName -> stringResource(R.string.devconsole_storage_problem_no_name)
        StorageProblem.BadName -> stringResource(R.string.devconsole_storage_problem_name)
        StorageProblem.BadValue -> stringResource(R.string.devconsole_storage_problem_value)
        StorageProblem.BadDomain -> stringResource(R.string.devconsole_storage_problem_domain, visibleText(host))
        StorageProblem.BadPath -> stringResource(R.string.devconsole_storage_problem_path)
        StorageProblem.NeedsSecure -> stringResource(R.string.devconsole_storage_problem_secure)
        StorageProblem.TooLong -> stringResource(R.string.devconsole_storage_problem_long)
        StorageProblem.Exists -> stringResource(R.string.devconsole_storage_problem_exists)
        StorageProblem.Refused -> stringResource(R.string.devconsole_storage_problem_refused)
        StorageProblem.Full -> stringResource(R.string.devconsole_storage_problem_full)
        StorageProblem.Gone -> stringResource(R.string.devconsole_storage_problem_gone)
        StorageProblem.Deleted -> stringResource(R.string.devconsole_storage_problem_deleted)
        StorageProblem.Unavailable -> stringResource(R.string.devconsole_storage_problem_unavailable)
        StorageProblem.TooBusy -> stringResource(R.string.devconsole_storage_problem_busy)
        StorageProblem.Unknown -> stringResource(R.string.devconsole_storage_problem_unknown)
    }

private val EXPIRY_DAYS = listOf(1, 30, 365)
private const val MAX_LINES = 8
private const val MAX_HIDDEN = 300

const val DEV_CONSOLE_NAME_TAG = "dev_console_name"
const val DEV_CONSOLE_VALUE_TAG = "dev_console_value"
const val DEV_CONSOLE_DOMAIN_TAG = "dev_console_domain"
const val DEV_CONSOLE_PATH_TAG = "dev_console_path"
const val DEV_CONSOLE_SAVE_TAG = "dev_console_save"
const val DEV_CONSOLE_DELETE_TAG = "dev_console_delete"
