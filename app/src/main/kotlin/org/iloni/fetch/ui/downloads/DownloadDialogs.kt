package org.iloni.fetch.ui.downloads

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.launch
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.downloads.DownloadItem
import org.iloni.fetch.downloads.RenameResult
import org.iloni.fetch.downloads.baseLengthOf
import org.iloni.fetch.downloads.renamedFileName
import org.iloni.fetch.ui.KeyboardPrivacy
import org.iloni.fetch.ui.prompts.ActionEmphasis
import org.iloni.fetch.ui.prompts.PromptAction
import org.iloni.fetch.ui.prompts.PromptDialog
import org.iloni.fetch.ui.prompts.promptFieldColors

/** Before files go, which never come back: names the one, or says how many of [items] have one. */
@Composable
internal fun DeleteDownloadsDialog(
    items: List<DownloadItem>,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val files = items.filter { it.hasFile }
    val others = items.size - files.size
    val only = files.singleOrNull()
    val body = pluralStringResource(R.plurals.downloads_delete_body, files.size)
    PromptDialog(
        title =
            if (only != null) {
                stringResource(R.string.downloads_delete_title_one, only.fileName)
            } else {
                pluralStringResource(R.plurals.downloads_delete_title, files.size, files.size)
            },
        body =
            if (others == 0) {
                body
            } else {
                "$body\n\n" + pluralStringResource(R.plurals.downloads_delete_others, others, others)
            },
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(DOWNLOAD_DELETE_DIALOG_TAG),
        actions = {
            PromptAction(stringResource(R.string.library_cancel), onDismiss)
            PromptAction(
                text = stringResource(R.string.downloads_delete),
                onClick = onDelete,
                modifier = Modifier.testTag(DOWNLOAD_DELETE_CONFIRM_TAG),
                emphasis = ActionEmphasis.Destructive,
            )
        },
    )
}

/**
 * Asks for [item]'s new name, starting with all of the old one but its extension selected, and says what the file
 * will be called when that is not just what was typed. It stays open for another name when [onRename] finds this one taken.
 */
@Composable
internal fun RenameDownloadDialog(
    item: DownloadItem,
    onRename: suspend (typed: String) -> RenameResult,
    onDismiss: () -> Unit,
) {
    val haptics = FetchTheme.haptics
    val scope = rememberCoroutineScope()
    // Not kept beyond the process: a private file's name must not be.
    var field by remember(item.id) {
        mutableStateOf(TextFieldValue(item.fileName, TextRange(0, baseLengthOf(item.fileName))))
    }
    var isTaken by remember(item.id) { mutableStateOf(false) }
    var isBusy by remember(item.id) { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val name = renamedFileName(field.text, item.fileName)

    fun save() {
        if (name == null || isBusy) return
        if (name == item.fileName) return onDismiss()
        isBusy = true
        scope.launch {
            val result = onRename(field.text)
            isBusy = false
            if (result == RenameResult.NameTaken) {
                haptics.reject()
                isTaken = true
            } else {
                if (result is RenameResult.Renamed) haptics.confirm() else haptics.reject()
                onDismiss()
            }
        }
    }
    val hint =
        when {
            isTaken -> stringResource(R.string.downloads_rename_taken)
            name != null && name != field.text.trim() -> stringResource(R.string.downloads_rename_result, name)
            else -> null
        }
    KeyboardPrivacy(item.isPrivate) {
        PromptDialog(
            title = stringResource(R.string.downloads_rename_title),
            onDismissRequest = onDismiss,
            modifier = Modifier.testTag(DOWNLOAD_RENAME_DIALOG_TAG),
            actions = {
                PromptAction(stringResource(R.string.library_cancel), onDismiss)
                PromptAction(
                    text = stringResource(R.string.downloads_rename),
                    onClick = ::save,
                    modifier = Modifier.testTag(DOWNLOAD_RENAME_CONFIRM_TAG),
                    emphasis = ActionEmphasis.Primary,
                    enabled = name != null && !isBusy,
                )
            },
        ) {
            // Not before: the menu this was opened from keeps the focus until it has closed.
            val hasWindow = LocalWindowInfo.current.isWindowFocused
            LaunchedEffect(hasWindow) { if (hasWindow) focus.requestFocus() }
            Spacer(Modifier.height(FetchTheme.spacing.md))
            OutlinedTextField(
                value = field,
                onValueChange = {
                    if (it.text != field.text) isTaken = false
                    field = it
                },
                label = { Text(stringResource(R.string.bookmarks_field_title)) },
                supportingText =
                    hint?.let {
                        { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
                    },
                isError = isTaken,
                singleLine = true,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { save() }),
                colors = promptFieldColors(),
                shape = FetchTheme.shapes.control,
                modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag(DOWNLOAD_NAME_TAG),
            )
        }
    }
}

internal const val DOWNLOAD_DELETE_DIALOG_TAG = "download_delete_dialog"
internal const val DOWNLOAD_DELETE_CONFIRM_TAG = "download_delete_confirm"
internal const val DOWNLOAD_RENAME_DIALOG_TAG = "download_rename_dialog"
internal const val DOWNLOAD_RENAME_CONFIRM_TAG = "download_rename_confirm"
internal const val DOWNLOAD_NAME_TAG = "download_name"
