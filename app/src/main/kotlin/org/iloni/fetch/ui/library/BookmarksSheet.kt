package org.iloni.fetch.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.iloni.fetch.R
import org.iloni.fetch.core.data.bookmarks.Bookmark
import org.iloni.fetch.core.data.bookmarks.BookmarkFileFormat
import org.iloni.fetch.core.data.bookmarks.BookmarkFolder
import org.iloni.fetch.core.data.bookmarks.BookmarkRepository
import org.iloni.fetch.core.data.bookmarks.BookmarkTree
import org.iloni.fetch.core.data.shortcuts.ShortcutRepository
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.BackStep
import org.iloni.fetch.ui.BackStepHandler
import org.iloni.fetch.ui.browser.MenuItem
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.rememberBackPreview
import java.io.Serializable

/** What the bookmark dialog saves. [id] is null for a new bookmark, [folderId] for one outside any folder. */
data class BookmarkDraft(
    val id: Long?,
    val title: String,
    val url: String,
    val folderId: Long?,
    val pinned: Boolean,
)

/**
 * The Bookmarks sheet bound to its repositories: opens a page through [onOpen], and pins
 * bookmarks to the new tab page through [shortcuts]. In a folder it takes Back, to go up to the
 * one around it, while [takesBack].
 */
@Composable
fun BookmarksSheet(
    bookmarks: BookmarkRepository,
    shortcuts: ShortcutRepository,
    onOpen: (url: String) -> Unit,
    modifier: Modifier = Modifier,
    takesBack: Boolean = true,
) {
    val tree by remember(bookmarks) { bookmarks.tree() }.collectAsStateWithLifecycle(initialValue = null)
    val pinnedUrls by remember(shortcuts) { shortcuts.pinnedUrls() }.collectAsStateWithLifecycle(initialValue = null)
    val write = rememberLibraryWriter()
    val transfer = rememberBookmarkTransfer(bookmarks)
    val pickers = rememberBookmarkPickers(transfer)
    BookmarksSheetContent(
        tree = tree,
        pinnedUrls = pinnedUrls,
        actions =
            BookmarkActions(
                onOpen = onOpen,
                onSave = { previous, draft ->
                    val previousPinned = previous != null && pinnedUrls.orEmpty().contains(previous.url)
                    write { saveBookmark(bookmarks, shortcuts, previous, previousPinned, draft) }
                },
                onDelete = { bookmark -> write { bookmarks.delete(bookmark.id) } },
                onPinChange = { bookmark, pinned ->
                    write { shortcuts.setPinned(bookmark.title, bookmark.url, pinned) }
                },
                onAddFolder = { name, parentId, onAdded -> write { onAdded(bookmarks.addFolder(name, parentId)) } },
                onSaveFolder = { folder, name, parentId ->
                    write { bookmarks.updateFolder(folder.id, name, parentId) }
                },
                onDeleteFolder = { folder -> write { bookmarks.deleteFolder(folder.id) } },
                onImport = pickers.onImport,
                onExport = pickers.onExport,
            ),
        modifier = modifier,
        takesBack = takesBack,
    )
    BookmarkTransferDialog(transfer)
}

/** What the Bookmarks sheet can do to what it shows. */
@Immutable
class BookmarkActions(
    val onOpen: (url: String) -> Unit = {},
    val onSave: (previous: Bookmark?, draft: BookmarkDraft) -> Unit = { _, _ -> },
    val onDelete: (Bookmark) -> Unit = {},
    val onPinChange: (bookmark: Bookmark, pinned: Boolean) -> Unit = { _, _ -> },
    /** Adds a folder, and says which it is once it is there. */
    val onAddFolder: (name: String, parentId: Long?, onAdded: (id: Long) -> Unit) -> Unit = { _, _, _ -> },
    val onSaveFolder: (folder: BookmarkFolder, name: String, parentId: Long?) -> Unit = { _, _, _ -> },
    /** Deletes a folder with all that is in it. */
    val onDeleteFolder: (BookmarkFolder) -> Unit = {},
    /** Picks a file to import, or one to export to. */
    val onImport: () -> Unit = {},
    val onExport: (BookmarkFileFormat) -> Unit = {},
)

/**
 * Adds or updates the bookmark, then applies its pin. A pinned bookmark whose address changes
 * takes its pin along; the new tab page shortcut stays when a bookmark is deleted, since it
 * was pinned as a page, not as the bookmark.
 */
internal suspend fun saveBookmark(
    bookmarks: BookmarkRepository,
    shortcuts: ShortcutRepository,
    previous: Bookmark?,
    previousPinned: Boolean,
    draft: BookmarkDraft,
) {
    if (draft.id == null) {
        bookmarks.add(draft.title, draft.url, draft.folderId)
    } else {
        bookmarks.update(draft.id, draft.title, draft.url, draft.folderId)
    }
    val pinMoves = previous != null && previousPinned && previous.url != draft.url
    if (pinMoves) shortcuts.setPinned(previous.title, previous.url, pinned = false)
    when {
        draft.pinned -> shortcuts.setPinned(draft.title, draft.url, pinned = true)

        // Turned off in the dialog. A new bookmark never unpins a page pinned on its own.
        previousPinned && !pinMoves -> shortcuts.setPinned(draft.title, draft.url, pinned = false)
    }
}

/** Which dialog the sheet has open. Ids rather than what they stand for, so it survives recreation. */
private sealed interface SheetDialog : Serializable {
    /** A bookmark's, or with no [id] a new one's. */
    data class EditBookmark(
        val id: Long?,
    ) : SheetDialog

    /** A folder's, or with no [id] a new one's. */
    data class EditFolder(
        val id: Long?,
    ) : SheetDialog

    data class DeleteFolder(
        val id: Long,
    ) : SheetDialog
}

/**
 * The Bookmarks sheet's content: one folder at a time, its folders before its bookmarks, or what a
 * search finds in all of them, with dialogs to add, edit, move or delete either. Stateless towards
 * data; it reports changes through [actions]. [tree] and [pinnedUrls] are null until they first load; the
 * list and the dialogs wait for both, so a dialog never starts from a pin state that has not loaded yet.
 */
@Composable
fun BookmarksSheetContent(
    tree: BookmarkTree?,
    pinnedUrls: Set<String>?,
    actions: BookmarkActions,
    modifier: Modifier = Modifier,
    takesBack: Boolean = true,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var openFolderId by rememberSaveable { mutableStateOf<Long?>(null) }
    var dialog by rememberSaveable { mutableStateOf<SheetDialog?>(null) }

    val loaded = tree != null && pinnedUrls != null
    val shown = tree ?: BookmarkTree.Empty
    val folder = shown.folder(openFolderId)
    // The open folder went some other way than by this sheet.
    LaunchedEffect(loaded, folder) { if (loaded && folder == null) openFolderId = null }
    val searching = query.isNotBlank()
    val hasSomething = shown.folders.isNotEmpty() || shown.bookmarks.isNotEmpty()

    fun open(folderId: Long?) {
        query = ""
        openFolderId = folderId
    }

    /** Out of the results first, then of the folder. */
    fun back() {
        if (searching) query = "" else open(folder?.parentId)
    }
    val places = rememberSaveableStateHolder()
    // The next search starts at the top of what it finds.
    LaunchedEffect(searching) { if (!searching) places.removeState(SEARCH_PLACE) }
    // A gesture has nothing to draw here: the sheet stays where it is.
    val preview = rememberBackPreview()
    BackStepHandler(BackStep(preview) { back() }.takeIf { takesBack && folder != null })

    LibrarySheetSurface(modifier = modifier) {
        LibraryHeader(
            title = folder?.let { folderTitle(it) } ?: stringResource(R.string.bookmarks_title),
            onBack = if (folder != null) ::back else null,
        ) {
            LibraryIconButton(
                icon = R.drawable.ic_library_add,
                contentDescription = stringResource(R.string.bookmarks_add),
                onClick = { dialog = SheetDialog.EditBookmark(null) },
            )
            LibraryMenuButton(
                items =
                    listOfNotNull(
                        MenuItem(
                            label = stringResource(R.string.bookmarks_folder_new),
                            icon = FetchIcons.NewFolder,
                            onClick = { dialog = SheetDialog.EditFolder(null) },
                            tag = BOOKMARKS_NEW_FOLDER_TAG,
                        ),
                        folder?.let {
                            MenuItem(
                                label = stringResource(R.string.bookmarks_folder_edit),
                                icon = FetchIcons.Folder,
                                onClick = { dialog = SheetDialog.EditFolder(it.id) },
                                tag = BOOKMARKS_EDIT_FOLDER_TAG,
                            )
                        },
                        MenuItem(
                            label = stringResource(R.string.bookmarks_import),
                            icon = FetchIcons.Import,
                            onClick = actions.onImport,
                            tag = BOOKMARKS_IMPORT_TAG,
                        ),
                        MenuItem(
                            label = stringResource(R.string.bookmarks_export_html),
                            icon = FetchIcons.Export,
                            onClick = { actions.onExport(BookmarkFileFormat.Html) },
                            enabled = hasSomething,
                            tag = BOOKMARKS_EXPORT_HTML_TAG,
                            detail = stringResource(R.string.bookmarks_export_html_detail),
                        ),
                        MenuItem(
                            label = stringResource(R.string.bookmarks_export_json),
                            icon = FetchIcons.Export,
                            onClick = { actions.onExport(BookmarkFileFormat.Json) },
                            enabled = hasSomething,
                            tag = BOOKMARKS_EXPORT_JSON_TAG,
                            detail = stringResource(R.string.bookmarks_export_json_detail),
                        ),
                    ),
            )
        }
        LibrarySearchField(query = query, onQueryChange = { query = it })
        if (folder != null && !searching) {
            FolderPathRow(path = shown.path(folder.id), onSelect = ::open)
        }
        if (loaded) {
            val folders =
                remember(shown, folder, query) {
                    if (searching) shown.folders.filter { it.matches(query) } else shown.foldersIn(folder?.id)
                }
            val bookmarks =
                remember(shown, folder, query) {
                    if (searching) shown.bookmarks.filter { it.matches(query) } else shown.bookmarksIn(folder?.id)
                }
            // Each folder keeps its place in the list for the way back.
            places.SaveableStateProvider(if (searching) SEARCH_PLACE else folder?.id ?: "top") {
                BookmarkList(
                    tree = shown,
                    folders = folders,
                    bookmarks = bookmarks,
                    showsPaths = searching,
                    pinnedUrls = pinnedUrls.orEmpty(),
                    listState =
                        if (searching) {
                            rememberSaveable(query, saver = LazyListState.Saver) { LazyListState() }
                        } else {
                            rememberLazyListState()
                        },
                    emptyText =
                        stringResource(
                            when {
                                shown.folders.isEmpty() && shown.bookmarks.isEmpty() -> R.string.bookmarks_empty
                                searching -> R.string.bookmarks_no_matches
                                folder != null -> R.string.bookmarks_folder_empty
                                else -> R.string.bookmarks_empty
                            },
                        ),
                    onOpenFolder = { open(it.id) },
                    onEditFolder = { dialog = SheetDialog.EditFolder(it.id) },
                    onEdit = { dialog = SheetDialog.EditBookmark(it.id) },
                    actions = actions,
                )
            }
        }
    }

    if (loaded) {
        BookmarkDialogs(
            dialog = dialog,
            tree = shown,
            pinnedUrls = pinnedUrls.orEmpty(),
            folderId = folder?.id,
            actions = actions,
            onDialogChange = { dialog = it },
            onDeleteFolder = { deleted ->
                // Up from it first, rather than all the way once it is gone.
                if (shown.path(folder?.id).any { it.id == deleted.id }) open(deleted.parentId)
                actions.onDeleteFolder(deleted)
            },
        )
    }
}

/**
 * The [dialog] that is open, for what is in [tree] now: one whose bookmark or folder has been deleted
 * elsewhere closes, rather than turning into one that would add a copy. New ones start out in [folderId].
 */
@Composable
private fun BookmarkDialogs(
    dialog: SheetDialog?,
    tree: BookmarkTree,
    pinnedUrls: Set<String>,
    folderId: Long?,
    actions: BookmarkActions,
    onDialogChange: (SheetDialog?) -> Unit,
    onDeleteFolder: (BookmarkFolder) -> Unit,
) {
    val haptics = FetchTheme.haptics
    val close = { onDialogChange(null) }
    val bookmark =
        (dialog as? SheetDialog.EditBookmark)?.let { open ->
            tree.bookmarks.firstOrNull { it.id == open.id }
        }
    val folder =
        when (dialog) {
            is SheetDialog.EditFolder -> tree.folder(dialog.id)
            is SheetDialog.DeleteFolder -> tree.folder(dialog.id)
            else -> null
        }
    val gone =
        when (dialog) {
            is SheetDialog.EditBookmark -> dialog.id != null && bookmark == null
            is SheetDialog.EditFolder -> dialog.id != null && folder == null
            is SheetDialog.DeleteFolder -> folder == null
            null -> false
        }
    LaunchedEffect(gone) { if (gone) close() }
    if (gone) return

    fun delete(deleted: BookmarkFolder) {
        haptics.reject()
        onDeleteFolder(deleted)
        close()
    }
    when (dialog) {
        is SheetDialog.EditBookmark -> {
            BookmarkEditorDialog(
                tree = tree,
                initial = bookmark,
                initiallyPinned = bookmark != null && bookmark.url in pinnedUrls,
                defaultFolderId = folderId,
                onAddFolder = actions.onAddFolder,
                onDismiss = close,
                onSave = { draft ->
                    haptics.confirm()
                    actions.onSave(bookmark, draft)
                    close()
                },
                onDelete =
                    bookmark?.let {
                        {
                            haptics.reject()
                            actions.onDelete(it)
                            close()
                        }
                    },
            )
        }

        is SheetDialog.EditFolder -> {
            FolderDialog(
                tree = tree,
                folder = folder,
                parentId = if (folder != null) folder.parentId else folderId,
                onSave = { name, parentId ->
                    haptics.confirm()
                    if (folder == null) {
                        actions.onAddFolder(name, parentId) {}
                    } else {
                        actions.onSaveFolder(folder, name, parentId)
                    }
                    close()
                },
                onAddFolder = actions.onAddFolder,
                onDismiss = close,
                onDelete = {
                    // An empty one takes nothing with it, so there is nothing to ask about.
                    if (folder != null && tree.counts(folder.id).isEmpty) {
                        delete(folder)
                    } else if (folder != null) {
                        onDialogChange(SheetDialog.DeleteFolder(folder.id))
                    }
                },
            )
        }

        is SheetDialog.DeleteFolder -> {
            folder?.let {
                DeleteFolderDialog(
                    folder = it,
                    counts = tree.counts(it.id),
                    onDelete = { delete(it) },
                    onDismiss = close,
                )
            }
        }

        null -> {
            Unit
        }
    }
}

/** [folders] and then [bookmarks], each with where in the [tree] it is when [showsPaths]. */
@Composable
private fun BookmarkList(
    tree: BookmarkTree,
    folders: List<BookmarkFolder>,
    bookmarks: List<Bookmark>,
    showsPaths: Boolean,
    pinnedUrls: Set<String>,
    listState: LazyListState,
    emptyText: String,
    onOpenFolder: (BookmarkFolder) -> Unit,
    onEditFolder: (BookmarkFolder) -> Unit,
    onEdit: (Bookmark) -> Unit,
    actions: BookmarkActions,
    modifier: Modifier = Modifier,
) {
    if (folders.isEmpty() && bookmarks.isEmpty()) {
        LibraryEmptyState(text = emptyText, modifier = modifier)
        return
    }
    val motion = FetchTheme.motion
    val haptics = FetchTheme.haptics

    @Composable
    fun subtitle(
        text: String,
        folderId: Long?,
    ) = if (showsPaths && folderId != null) {
        stringResource(R.string.bookmarks_found_in, folderPath(tree, folderId), text)
    } else {
        text
    }
    LazyColumn(
        modifier = modifier.fillMaxWidth().testTag(BOOKMARK_LIST_TAG),
        state = listState,
        contentPadding = PaddingValues(bottom = FetchTheme.spacing.sm),
    ) {
        items(folders, key = { "folder:${it.id}" }, contentType = { "folder" }) { folder ->
            FolderRow(
                folder = folder,
                subtitle = subtitle(countsText(tree.counts(folder.id)), folder.parentId),
                onClick = { onOpenFolder(folder) },
                modifier =
                    Modifier.animateItem(
                        fadeInSpec = motion.quick(),
                        placementSpec = motion.sheet(),
                        fadeOutSpec = motion.quick(),
                    ),
            ) {
                LibraryIconButton(
                    icon = R.drawable.ic_library_edit,
                    contentDescription = stringResource(R.string.bookmarks_folder_edit_one, folderTitle(folder)),
                    onClick = { onEditFolder(folder) },
                    tint = FetchTheme.colors.contentMuted,
                )
            }
        }
        items(bookmarks, key = { "bookmark:${it.id}" }, contentType = { "bookmark" }) { bookmark ->
            val pinned = bookmark.url in pinnedUrls
            LibraryRow(
                title = bookmark.title.ifBlank { displayUrl(bookmark.url) },
                subtitle = subtitle(displayUrl(bookmark.url), bookmark.folderId),
                url = bookmark.url,
                onClick = { actions.onOpen(bookmark.url) },
                modifier =
                    Modifier.animateItem(
                        fadeInSpec = motion.quick(),
                        placementSpec = motion.sheet(),
                        fadeOutSpec = motion.quick(),
                    ),
            ) {
                LibraryIconButton(
                    icon = if (pinned) R.drawable.ic_library_pin else R.drawable.ic_library_pin_outline,
                    contentDescription =
                        stringResource(
                            if (pinned) R.string.bookmarks_unpin else R.string.bookmarks_pin,
                            bookmark.title,
                        ),
                    onClick = {
                        haptics.confirm()
                        actions.onPinChange(bookmark, !pinned)
                    },
                    tint = if (pinned) FetchTheme.colors.accent else FetchTheme.colors.contentMuted,
                )
                LibraryIconButton(
                    icon = R.drawable.ic_library_edit,
                    contentDescription = stringResource(R.string.bookmarks_edit_one, bookmark.title),
                    onClick = { onEdit(bookmark) },
                    tint = FetchTheme.colors.contentMuted,
                )
            }
        }
    }
}

@Composable
private fun BookmarkEditorDialog(
    tree: BookmarkTree,
    initial: Bookmark?,
    initiallyPinned: Boolean,
    defaultFolderId: Long?,
    onAddFolder: AddFolder,
    onDismiss: () -> Unit,
    onSave: (BookmarkDraft) -> Unit,
    onDelete: (() -> Unit)?,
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
        shape = FetchTheme.shapes.dialog,
        containerColor = colors.surfaceElevated,
        title = {
            Text(
                text = stringResource(if (initial == null) R.string.bookmarks_add else R.string.bookmarks_edit),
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
                Text(stringResource(R.string.bookmarks_save))
            }
        },
        dismissButton = {
            Row {
                if (onDelete != null) {
                    TextButton(onClick = onDelete) {
                        Text(stringResource(R.string.bookmarks_delete), color = colors.destructive)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.library_cancel))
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

private fun BookmarkFolder.matches(query: String): Boolean = name.contains(query.trim(), ignoreCase = true)

private fun Bookmark.matches(query: String): Boolean {
    val needle = query.trim()
    return needle.isEmpty() || title.contains(needle, ignoreCase = true) || url.contains(needle, ignoreCase = true)
}

/**
 * Gives a typed address without a scheme `https://`, so `example.com` saves as a page.
 * Addresses with a hierarchical scheme (`http://…`) or a known opaque one (`about:`,
 * `mailto:`, …) are kept as typed; `localhost:8080` is a host and port, not a scheme.
 */
internal fun normalizeUrlInput(input: String): String {
    val trimmed = input.trim()
    val scheme = SCHEME.find(trimmed)
    val hasScheme =
        scheme != null &&
            (
                trimmed.startsWith("//", startIndex = scheme.range.last + 1) ||
                    scheme.groupValues[1].lowercase() in OPAQUE_SCHEMES
            )
    return if (hasScheme) trimmed else "https://$trimmed"
}

private val SCHEME = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*):")
private val OPAQUE_SCHEMES = setOf("about", "mailto", "tel", "sms", "data", "view-source")

/** What the search results' place in the list is kept under, beside the folders' ids. */
private const val SEARCH_PLACE = "search"

internal const val BOOKMARK_LIST_TAG = "bookmark_list"
internal const val BOOKMARK_TITLE_FIELD_TAG = "bookmark_title_field"
internal const val BOOKMARK_URL_FIELD_TAG = "bookmark_url_field"
internal const val BOOKMARKS_NEW_FOLDER_TAG = "bookmarks_new_folder"
internal const val BOOKMARKS_EDIT_FOLDER_TAG = "bookmarks_edit_folder"
internal const val BOOKMARKS_IMPORT_TAG = "bookmarks_import"
internal const val BOOKMARKS_EXPORT_HTML_TAG = "bookmarks_export_html"
internal const val BOOKMARKS_EXPORT_JSON_TAG = "bookmarks_export_json"

@Preview
@Composable
private fun BookmarksSheetPreview() {
    FetchTheme {
        BookmarksSheetContent(
            tree =
                BookmarkTree(
                    folders = listOf(BookmarkFolder(1, "Work", null, 0, 0), BookmarkFolder(2, "Docs", 1, 0, 0)),
                    bookmarks =
                        listOf(
                            Bookmark(1, "Mozilla", "https://www.mozilla.org/", null, 0, 0),
                            Bookmark(2, "Kotlin docs", "https://kotlinlang.org/docs/", 2, 0, 0),
                        ),
                ),
            pinnedUrls = setOf("https://www.mozilla.org/"),
            actions = BookmarkActions(),
        )
    }
}
