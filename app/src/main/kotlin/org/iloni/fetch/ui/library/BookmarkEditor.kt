package org.iloni.fetch.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.flowOf
import org.iloni.fetch.R
import org.iloni.fetch.core.data.bookmarks.Bookmark
import org.iloni.fetch.core.data.bookmarks.BookmarkOrder
import org.iloni.fetch.core.data.bookmarks.BookmarkRepository
import org.iloni.fetch.core.data.bookmarks.BookmarkTree
import org.iloni.fetch.core.data.shortcuts.ShortcutRepository
import org.iloni.fetch.core.design.FetchTheme

/**
 * The editor for the bookmark [id] that a page was just given, or nothing while that is null. Putting it away, in
 * whatever way but Remove, leaves the bookmark there. Folders to choose from are in [order].
 */
@Composable
internal fun AddedBookmarkEditor(
    id: Long?,
    bookmarks: BookmarkRepository,
    shortcuts: ShortcutRepository,
    order: BookmarkOrder,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Here, as it outlasts the dialog.
    val write = rememberLibraryWriter()
    val haptics = FetchTheme.haptics
    val isOpen = id != null
    val tree by remember(bookmarks, isOpen) { if (isOpen) bookmarks.tree() else flowOf(null) }
        .collectAsStateWithLifecycle(initialValue = null)
    val pinnedUrls by remember(shortcuts, isOpen) { if (isOpen) shortcuts.pinnedUrls() else flowOf(null) }
        .collectAsStateWithLifecycle(initialValue = null)
    val shown = remember(tree, order) { tree?.sorted(order) }
    val pins = pinnedUrls
    if (id == null || shown == null || pins == null) return

    val bookmark = shown.bookmarks.firstOrNull { it.id == id }
    val close by rememberUpdatedState(onClose)
    LaunchedEffect(bookmark == null) { if (bookmark == null) close() }
    if (bookmark == null) return
    val isPinned = bookmark.url in pins
    BookmarkEditorDialog(
        tree = shown,
        initial = bookmark,
        initiallyPinned = isPinned,
        defaultFolderId = null,
        onAddFolder = { name, parentId, onAdded -> write { onAdded(bookmarks.addFolder(name, parentId)) } },
        onDismiss = onClose,
        onSave = { draft ->
            val asItWas = BookmarkDraft(bookmark.id, bookmark.title, bookmark.url, bookmark.folderId, isPinned)
            if (draft != asItWas) {
                haptics.confirm()
                write { saveBookmark(bookmarks, shortcuts, bookmark, isPinned, draft) }
            }
            onClose()
        },
        onDelete = {
            haptics.reject()
            write { bookmarks.delete(bookmark.id) }
            onClose()
        },
        modifier = modifier.testTag(BOOKMARK_ADDED_TAG),
        justAdded = true,
    )
}

/**
 * A bookmark's name, address, folder and pin. [initial] is null for a new one, which starts out in
 * [defaultFolderId]. One that was [justAdded] is there whatever becomes of the dialog, which says so and offers to
 * take it away again.
 */
@Composable
internal fun BookmarkEditorDialog(
    tree: BookmarkTree,
    initial: Bookmark?,
    initiallyPinned: Boolean,
    defaultFolderId: Long?,
    onAddFolder: AddFolder,
    onDismiss: () -> Unit,
    onSave: (BookmarkDraft) -> Unit,
    onDelete: (() -> Unit)?,
    modifier: Modifier = Modifier,
    justAdded: Boolean = false,
) {
    val colors = FetchTheme.colors
    var title by rememberSaveable(initial?.id) { mutableStateOf(initial?.title.orEmpty()) }
    var url by rememberSaveable(initial?.id) { mutableStateOf(initial?.url.orEmpty()) }
    var folderId by
        rememberSaveable(initial?.id) { mutableStateOf(if (initial != null) initial.folderId else defaultFolderId) }
    var pickingFolder by rememberSaveable { mutableStateOf(false) }
    var pinned by rememberSaveable(initial?.id) { mutableStateOf(initiallyPinned) }

    AlertDialog(
        onDismissRequest = onDismiss,
        // The app's own gutter, as its other dialogs have. Nor does Robolectric come to rest at a phone's size with a text
        // field in a dialog of the platform's width.
        modifier = modifier.padding(horizontal = FetchTheme.spacing.gutter),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        shape = FetchTheme.shapes.dialog,
        containerColor = colors.surfaceElevated,
        title = {
            Text(
                text =
                    stringResource(
                        when {
                            justAdded -> R.string.bookmarks_added
                            initial == null -> R.string.bookmarks_add
                            else -> R.string.bookmarks_edit
                        },
                    ),
                style = FetchTheme.typography.title,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(FetchTheme.spacing.sm)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text(stringResource(R.string.bookmarks_field_title)) },
                    singleLine = true,
                    shape = FetchTheme.shapes.control,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth().testTag(BOOKMARK_TITLE_FIELD_TAG),
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text(stringResource(R.string.bookmarks_field_url)) },
                    singleLine = true,
                    shape = FetchTheme.shapes.control,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth().testTag(BOOKMARK_URL_FIELD_TAG),
                )
                FolderField(
                    tree = tree,
                    folderId = folderId,
                    onClick = { pickingFolder = true },
                    modifier = Modifier.padding(top = FetchTheme.spacing.sm),
                )
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = FetchTheme.spacing.touchTarget)
                            .toggleable(value = pinned, role = Role.Switch, onValueChange = { pinned = it }),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.bookmarks_pin_to_new_tab),
                        style = FetchTheme.typography.body,
                        color = colors.content,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(checked = pinned, onCheckedChange = null)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = url.isNotBlank(),
                modifier = Modifier.testTag(BOOKMARK_SAVE_TAG),
                onClick = {
                    val normalizedUrl = normalizeUrlInput(url)
                    onSave(
                        BookmarkDraft(
                            id = initial?.id,
                            title = title.trim().ifEmpty { displayUrl(normalizedUrl) },
                            url = normalizedUrl,
                            folderId = folderId,
                            pinned = pinned,
                        ),
                    )
                },
            ) {
                Text(stringResource(if (justAdded) R.string.bookmarks_done else R.string.bookmarks_save))
            }
        },
        dismissButton = {
            Row {
                if (onDelete != null) {
                    TextButton(onClick = onDelete, modifier = Modifier.testTag(BOOKMARK_DELETE_TAG)) {
                        Text(
                            text =
                                stringResource(if (justAdded) R.string.bookmarks_remove else R.string.bookmarks_delete),
                            color = colors.destructive,
                        )
                    }
                }
                // It would sound as if the bookmark went too.
                if (!justAdded) {
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.library_cancel))
                    }
                }
            }
        },
    )
    if (pickingFolder) {
        FolderPickerDialog(
            tree = tree,
            selected = folderId,
            onPick = {
                folderId = it
                pickingFolder = false
            },
            onAddFolder = onAddFolder,
            onDismiss = { pickingFolder = false },
        )
    }
}

internal const val BOOKMARK_ADDED_TAG = "bookmark_added"
internal const val BOOKMARK_TITLE_FIELD_TAG = "bookmark_title_field"
internal const val BOOKMARK_URL_FIELD_TAG = "bookmark_url_field"
internal const val BOOKMARK_SAVE_TAG = "bookmark_save"
internal const val BOOKMARK_DELETE_TAG = "bookmark_delete"
