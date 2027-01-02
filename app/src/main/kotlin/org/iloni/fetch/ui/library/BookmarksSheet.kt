package org.iloni.fetch.ui.library

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.iloni.fetch.R
import org.iloni.fetch.core.data.bookmarks.Bookmark
import org.iloni.fetch.core.data.bookmarks.BookmarkFileFormat
import org.iloni.fetch.core.data.bookmarks.BookmarkFolder
import org.iloni.fetch.core.data.bookmarks.BookmarkOrder
import org.iloni.fetch.core.data.bookmarks.BookmarkRepository
import org.iloni.fetch.core.data.bookmarks.BookmarkTree
import org.iloni.fetch.core.data.shortcuts.ShortcutRepository
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.BackStep
import org.iloni.fetch.ui.BackStepHandler
import org.iloni.fetch.ui.ItemSelection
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
 * The Bookmarks sheet bound to its repositories: opens a page through [onOpen], several in tabs of their own
 * through [onOpenTabs], and pins bookmarks to the new tab page through [shortcuts]. Each folder is in [order]. It
 * takes Back while [takesBack], to end a selection and, in a folder, to go up to the one around it.
 */
@Composable
fun BookmarksSheet(
    bookmarks: BookmarkRepository,
    shortcuts: ShortcutRepository,
    onOpen: (url: String) -> Unit,
    modifier: Modifier = Modifier,
    onOpenTabs: (urls: List<String>) -> Unit = {},
    order: BookmarkOrder = BookmarkOrder.Own,
    onOrderChange: (BookmarkOrder) -> Unit = {},
    takesBack: Boolean = true,
    searchReady: Boolean = false,
) {
    val context = LocalContext.current
    val tree by remember(bookmarks) { bookmarks.tree() }.collectAsStateWithLifecycle(initialValue = null)
    val pinnedUrls by remember(shortcuts) { shortcuts.pinnedUrls() }.collectAsStateWithLifecycle(initialValue = null)
    val write = rememberLibraryWriter()
    val transfer = rememberBookmarkTransfer(bookmarks)
    val pickers = rememberBookmarkPickers(transfer)
    BookmarksSheetContent(
        tree = remember(tree, order) { tree?.sorted(order) },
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
                onOpenAll = onOpenTabs,
                onShare = { shareBookmarks(context, it) },
                onMoveAll = { folderIds, bookmarkIds, parentId ->
                    write { bookmarks.moveAll(folderIds, bookmarkIds, parentId) }
                },
                onDeleteAll = { folderIds, bookmarkIds -> write { bookmarks.deleteAll(folderIds, bookmarkIds) } },
                onReorderFolders = { parentId, ids -> write { bookmarks.reorderFolders(parentId, ids) } },
                onReorderBookmarks = { folderId, ids -> write { bookmarks.reorderBookmarks(folderId, ids) } },
                onOrderChange = onOrderChange,
                onImport = pickers.onImport,
                onExport = pickers.onExport,
            ),
        modifier = modifier,
        takesBack = takesBack,
        searchReady = searchReady,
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
    /** Opens each in a tab of its own. */
    val onOpenAll: (urls: List<String>) -> Unit = {},
    val onShare: (List<Bookmark>) -> Unit = {},
    val onMoveAll: (folderIds: List<Long>, bookmarkIds: List<Long>, parentId: Long?) -> Unit = { _, _, _ -> },
    /** Deletes them, folders with all that is in them. */
    val onDeleteAll: (folderIds: List<Long>, bookmarkIds: List<Long>) -> Unit = { _, _ -> },
    /** Puts what is directly in a folder in the order of its ids. */
    val onReorderFolders: (parentId: Long?, ids: List<Long>) -> Unit = { _, _ -> },
    val onReorderBookmarks: (folderId: Long?, ids: List<Long>) -> Unit = { _, _ -> },
    /** Chooses how every folder is sorted. */
    val onOrderChange: (BookmarkOrder) -> Unit = {},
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

    /** For what is being selected. */
    data object MoveChosen : SheetDialog

    data object OpenChosen : SheetDialog

    data object DeleteChosen : SheetDialog
}

/** What the sheet shows: a folder, with the top level as the one with no [Folder.id], or what a search finds. */
private sealed interface Place {
    data class Folder(
        val id: Long?,
    ) : Place

    data object Results : Place
}

/** All that a [Place] shows, so one on its way out can go on showing it. */
private class PlaceContent(
    val tree: BookmarkTree,
    val folder: BookmarkFolder?,
    val query: String,
) {
    val folders: List<BookmarkFolder> =
        if (query.isNotBlank()) tree.folders.filter { it.matches(query) } else tree.foldersIn(folder?.id)
    val bookmarks: List<Bookmark> =
        if (query.isNotBlank()) tree.bookmarks.filter { it.matches(query) } else tree.bookmarksIn(folder?.id)

    /** The rows' keys, in their order. */
    val keys: List<String> by lazy { folders.map { folderKey(it.id) } + bookmarks.map { bookmarkKey(it.id) } }

    fun chosen(selection: ItemSelection<String>) =
        ChosenBookmarks(
            tree = tree,
            folders = folders.filter { folderKey(it.id) in selection },
            bookmarks = bookmarks.filter { bookmarkKey(it.id) in selection },
        )
}

/**
 * The Bookmarks sheet's content: one folder at a time, its folders before its bookmarks, or what a
 * search finds in all of them, with dialogs to add, edit, move or delete either. Holding a row starts
 * selecting several, and what can be done with them takes the dock's place. Dragged on from the hold, it is
 * moved instead, if [tree] is in the user's own order ([RowDrag]). Stateless towards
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
    searchReady: Boolean = false,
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

    val focus = LocalFocusManager.current
    val haptics = FetchTheme.haptics
    val rowFocus = rememberRowFocus()
    val selection = remember { ItemSelection<String>() }

    /** Whatever was searched for is over then, and so is typing. */
    fun open(folderId: Long?) {
        focus.clearFocus()
        selection.end()
        query = ""
        openFolderId = folderId
    }

    /** Out of the results first, then of the folder. */
    fun back() {
        if (searching) open(openFolderId) else open(folder?.parentId)
    }
    val places = rememberSaveableStateHolder()
    // The next search starts at the top of what it finds.
    LaunchedEffect(searching) { if (!searching) places.removeState(RESULTS) }
    // A gesture has nothing to draw here: the sheet stays where it is.
    val preview = rememberBackPreview()
    BackStepHandler(
        BackStep(preview) { if (selection.isActive) selection.end() else back() }
            .takeIf { takesBack && (selection.isActive || folder != null) },
    )

    val place = if (searching) Place.Results else Place.Folder(folder?.id)
    val content = remember(shown, folder, query) { PlaceContent(shown, folder.takeUnless { searching }, query) }

    // Of what is here, and for as long as there is anything.
    LaunchedEffect(place, content.keys.isEmpty()) { selection.end() }
    val chosen = remember(content, selection.inOrder) { content.chosen(selection) }

    /** What was chosen has been seen to. */
    fun finish(action: () -> Unit) {
        dialog = null
        action()
        selection.end()
    }

    fun openChosen() =
        finish {
            haptics.confirm()
            actions.onOpenAll(chosen.reach.bookmarks.map { it.url })
        }

    fun deleteChosen() =
        finish {
            haptics.reject()
            rowFocus.leave(chosen.keys, content.keys)
            // Up from them first, rather than all the way once they are gone.
            val folderIds = chosen.folders.map { it.id }
            shown.path(openFolderId).firstOrNull { it.id in folderIds }?.let { openFolderId = it.parentId }
            actions.onDeleteAll(folderIds, chosen.bookmarks.map { it.id })
        }

    /** Further in is deeper. A folder that is gone was below wherever its going leads. */
    fun depth(place: Place): Int? =
        when (place) {
            is Place.Folder -> if (place.id == null) 0 else shown.path(place.id).size.takeIf { it > 0 } ?: Int.MAX_VALUE
            Place.Results -> null
        }

    LibraryListSheet(
        modifier = modifier,
        header = {
            LibrarySelectionHeader(
                selecting = selection.isActive,
                count = chosen.count,
                onEndSelection = selection::end,
                endTag = BOOKMARK_SELECT_END_TAG,
                below = { PathRow(content, ::open) },
            ) {
                LibraryHeader(
                    action = {
                        if (loaded && content.keys.isNotEmpty()) {
                            LibraryIconButton(
                                icon = FetchIcons.Select,
                                contentDescription = stringResource(R.string.bookmarks_select),
                                onClick = {
                                    focus.clearFocus()
                                    selection.start()
                                },
                                modifier = Modifier.testTag(BOOKMARK_SELECT_TAG),
                            )
                        }
                        BookmarksMenu(
                            folder = folder,
                            order = shown.order,
                            hasSomething = hasSomething,
                            actions = actions,
                            onDialog = { dialog = it },
                        )
                    },
                ) {
                    // Not before it is known where that is: a sheet restored in a folder is simply there.
                    if (loaded) {
                        LibraryPlaces(key = place, value = content, depth = ::depth) { _, at ->
                            PlaceHeader(at, ::open)
                        }
                    } else {
                        PlaceHeader(content, ::open)
                    }
                }
            }
        },
        dock = {
            // Only as the sheet opens, not again as the dock comes back after a selection.
            val opensSearch = remember(searchReady) { booleanArrayOf(searchReady) }
            SideEffect { if (selection.isActive) opensSearch[0] = false }
            LibraryPlaces(
                key = selection.isActive,
                value = Unit,
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.BottomCenter,
            ) { isSelecting, _ ->
                if (isSelecting) {
                    BookmarksBulkBar(
                        keys = content.keys,
                        chosen = chosen,
                        selection = selection,
                        onMove = { dialog = SheetDialog.MoveChosen },
                        onOpen = {
                            if (chosen.reach.bookmarks.size > MAX_TABS_UNASKED) {
                                dialog = SheetDialog.OpenChosen
                            } else {
                                openChosen()
                            }
                        },
                        onShare = { finish { actions.onShare(chosen.reach.bookmarks.toList()) } },
                        onDelete = {
                            // As from its dialog, one alone goes without asking.
                            val isOne = chosen.reach.counts.run { folders + bookmarks } == 1
                            if (isOne) deleteChosen() else dialog = SheetDialog.DeleteChosen
                        },
                    )
                } else {
                    LibraryDock(
                        query = query,
                        onQueryChange = { query = it },
                        onBack = if (folder != null) ::back else null,
                        searchReady = opensSearch[0],
                        action = {
                            LibraryAddButton(
                                label = stringResource(R.string.bookmarks_add),
                                onClick = { dialog = SheetDialog.EditBookmark(null) },
                            )
                        },
                    )
                }
            }
        },
    ) { padding ->
        if (loaded) {
            LibraryPlaces(key = place, value = content, modifier = Modifier.fillMaxSize(), depth = ::depth) { key, at ->
                // Each folder keeps its place in the list for the way back.
                places.SaveableStateProvider(if (key is Place.Folder) key.id ?: TOP else RESULTS) {
                    BookmarkPlace(
                        content = at,
                        pinnedUrls = pinnedUrls.orEmpty(),
                        isEmptyLibrary = !hasSomething,
                        contentPadding = padding,
                        rowFocus = rowFocus,
                        selection = selection,
                        onOpenFolder = { open(it.id) },
                        onEditFolder = { dialog = SheetDialog.EditFolder(it.id) },
                        onEdit = { dialog = SheetDialog.EditBookmark(it.id) },
                        actions = actions,
                    )
                }
            }
        }
    }

    if (loaded) {
        BookmarkDialogs(
            dialog = dialog,
            tree = shown,
            pinnedUrls = pinnedUrls.orEmpty(),
            folderId = folder?.id,
            chosen = chosen,
            actions = actions,
            onDialogChange = { dialog = it },
            onDelete = { deleted ->
                rowFocus.leaves(bookmarkKey(deleted.id), content.keys)
                actions.onDelete(deleted)
            },
            onDeleteFolder = { deleted ->
                rowFocus.leaves(folderKey(deleted.id), content.keys)
                // Up from it first, rather than all the way once it is gone.
                if (shown.path(folder?.id).any { it.id == deleted.id }) open(deleted.parentId)
                actions.onDeleteFolder(deleted)
            },
            onMoveAll = { parentId ->
                finish {
                    haptics.confirm()
                    rowFocus.leave(chosen.keys, content.keys)
                    actions.onMoveAll(chosen.folders.map { it.id }, chosen.bookmarks.map { it.id }, parentId)
                }
            },
            onOpenAll = ::openChosen,
            onDeleteAll = ::deleteChosen,
        )
    }
}

/** What there is to do with [folder], or at the top level, and with all bookmarks. */
@Composable
private fun BookmarksMenu(
    folder: BookmarkFolder?,
    order: BookmarkOrder,
    hasSomething: Boolean,
    actions: BookmarkActions,
    onDialog: (SheetDialog) -> Unit,
) {
    LibraryMenuButton(
        items =
            listOfNotNull(
                MenuItem(
                    label = stringResource(R.string.bookmarks_folder_new),
                    icon = FetchIcons.NewFolder,
                    onClick = { onDialog(SheetDialog.EditFolder(null)) },
                    tag = BOOKMARKS_NEW_FOLDER_TAG,
                ),
                folder?.let {
                    MenuItem(
                        label = stringResource(R.string.bookmarks_folder_edit),
                        icon = FetchIcons.Folder,
                        onClick = { onDialog(SheetDialog.EditFolder(it.id)) },
                        tag = BOOKMARKS_EDIT_FOLDER_TAG,
                    )
                },
                MenuItem(
                    label = stringResource(R.string.bookmarks_sort_by_name),
                    icon = FetchIcons.Sort,
                    onClick = {
                        actions.onOrderChange(
                            if (order == BookmarkOrder.Name) BookmarkOrder.Own else BookmarkOrder.Name,
                        )
                    },
                    tag = BOOKMARKS_SORT_TAG,
                    checked = order == BookmarkOrder.Name,
                ),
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

/** The place's name, over the way back to the folders around it. Results are from everywhere. */
@Composable
private fun PlaceHeader(
    content: PlaceContent,
    onSelect: (folderId: Long?) -> Unit,
) {
    val folder = content.folder
    Column {
        LibraryTitle(
            text = folder?.let { folderTitle(it) } ?: stringResource(R.string.bookmarks_title),
            modifier = Modifier.padding(start = SHEET_TEXT_INSET),
        )
        PathRow(content, onSelect)
    }
}

/** The way back to the folders around the open one, if there are any. */
@Composable
private fun PathRow(
    content: PlaceContent,
    onSelect: (folderId: Long?) -> Unit,
) {
    val folder = content.folder ?: return
    FolderPathRow(around = content.tree.path(folder.id).dropLast(1), onSelect = onSelect)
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
    chosen: ChosenBookmarks,
    actions: BookmarkActions,
    onDialogChange: (SheetDialog?) -> Unit,
    onDelete: (Bookmark) -> Unit,
    onDeleteFolder: (BookmarkFolder) -> Unit,
    onMoveAll: (parentId: Long?) -> Unit,
    onOpenAll: () -> Unit,
    onDeleteAll: () -> Unit,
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
            SheetDialog.MoveChosen, SheetDialog.OpenChosen, SheetDialog.DeleteChosen -> chosen.isEmpty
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
                            onDelete(it)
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

        SheetDialog.MoveChosen -> {
            FolderPickerDialog(
                tree = tree,
                selected = chosen.parentId,
                onPick = onMoveAll,
                onAddFolder = actions.onAddFolder,
                onDismiss = close,
                moving = chosen.folders.mapTo(mutableSetOf()) { it.id },
                marksSelected = chosen.areTogether,
            )
        }

        SheetDialog.OpenChosen -> {
            OpenManyDialog(count = chosen.reach.bookmarks.size, onOpen = onOpenAll, onDismiss = close)
        }

        SheetDialog.DeleteChosen -> {
            val only = chosen.folders.singleOrNull()?.takeIf { chosen.bookmarks.isEmpty() }
            if (only != null) {
                DeleteFolderDialog(only, tree.counts(only.id), onDelete = onDeleteAll, onDismiss = close)
            } else {
                DeleteBookmarksDialog(chosen, onDelete = onDeleteAll, onDismiss = close)
            }
        }

        null -> {
            Unit
        }
    }
}

/** The rows of a place, or what to say for want of any. */
@Composable
private fun BookmarkPlace(
    content: PlaceContent,
    pinnedUrls: Set<String>,
    isEmptyLibrary: Boolean,
    contentPadding: PaddingValues,
    rowFocus: RowFocus,
    selection: ItemSelection<String>,
    onOpenFolder: (BookmarkFolder) -> Unit,
    onEditFolder: (BookmarkFolder) -> Unit,
    onEdit: (Bookmark) -> Unit,
    actions: BookmarkActions,
) {
    val state = rememberLazyGridState()
    StartsAtTop(content.query) { state.requestScrollToItem(0) }
    LibraryPlaces(
        key = content.keys.isEmpty(),
        value = content,
        modifier = Modifier.fillMaxSize(),
    ) { isEmpty, at ->
        when {
            !isEmpty -> {
                BookmarkGrid(
                    content = at,
                    pinnedUrls = pinnedUrls,
                    state = state,
                    contentPadding = contentPadding,
                    rowFocus = rowFocus,
                    selection = selection,
                    onOpenFolder = onOpenFolder,
                    onEditFolder = onEditFolder,
                    onEdit = onEdit,
                    actions = actions,
                )
            }

            isEmptyLibrary || (at.query.isBlank() && at.folder == null) -> {
                LibraryEmptyState(
                    icon = FetchIcons.Bookmarks,
                    title = stringResource(R.string.bookmarks_empty),
                    detail = stringResource(R.string.bookmarks_empty_detail),
                    contentPadding = contentPadding,
                )
            }

            at.query.isNotBlank() -> {
                LibraryEmptyState(
                    icon = FetchIcons.Search,
                    title = stringResource(R.string.bookmarks_no_matches),
                    detail = stringResource(R.string.bookmarks_no_matches_detail),
                    contentPadding = contentPadding,
                )
            }

            else -> {
                LibraryEmptyState(
                    icon = FetchIcons.Folder,
                    title = stringResource(R.string.bookmarks_folder_empty),
                    detail = stringResource(R.string.bookmarks_folder_empty_detail),
                    contentPadding = contentPadding,
                )
            }
        }
    }
}

/**
 * The folders of [content], two beside each other where there is room, and then its bookmarks, each a
 * line to itself for its address. Results also say where they are.
 */
@Composable
private fun BookmarkGrid(
    content: PlaceContent,
    pinnedUrls: Set<String>,
    state: LazyGridState,
    contentPadding: PaddingValues,
    rowFocus: RowFocus,
    selection: ItemSelection<String>,
    onOpenFolder: (BookmarkFolder) -> Unit,
    onEditFolder: (BookmarkFolder) -> Unit,
    onEdit: (Bookmark) -> Unit,
    actions: BookmarkActions,
) {
    // Results come from everywhere, so they have no order to change.
    val canReorder = content.query.isBlank() && content.tree.order == BookmarkOrder.Own
    val drag =
        rememberRowDrag(
            grid = state,
            enabled = canReorder,
            foot = contentPadding.calculateBottomPadding(),
            inset = contentPadding.calculateLeftPadding(LocalLayoutDirection.current),
            onDragStart = selection::undoHold,
            onDrop = selection::drop,
        )
    val folders = drag.arrange(content.folders) { folderKey(it.id) }
    val bookmarks = drag.arrange(content.bookmarks) { bookmarkKey(it.id) }
    RowDragOrder(
        drag = drag,
        shown = rowGroups(folders, bookmarks),
        stored = rowGroups(content.folders, content.bookmarks),
        onReorder = { keys ->
            val folderIds = folders.associate { folderKey(it.id) to it.id }
            val bookmarkIds = bookmarks.associate { bookmarkKey(it.id) to it.id }
            if (keys.first() in folderIds) {
                actions.onReorderFolders(content.folder?.id, keys.mapNotNull(folderIds::get))
            } else {
                actions.onReorderBookmarks(content.folder?.id, keys.mapNotNull(bookmarkIds::get))
            }
        },
    )
    val haptics = FetchTheme.haptics
    val focus = LocalFocusManager.current

    fun choose(key: String) {
        haptics.tabSwitch()
        selection.toggle(listOf(key))
    }

    fun hold(key: String) {
        haptics.holdArm()
        // Typing a search is over.
        focus.clearFocus()
        selection.hold(listOf(key))
        if (!drag.onHold(key)) selection.drop()
    }

    @Composable
    fun subtitle(
        text: String,
        folderId: Long?,
    ) = if (content.query.isNotBlank() && folderId != null) {
        stringResource(R.string.bookmarks_found_in, folderPath(content.tree, folderId), text)
    } else {
        text
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val columns = if (maxWidth >= TWO_COLUMNS_FROM) 2 else 1
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            modifier =
                Modifier
                    .fillMaxSize()
                    .dissolvingEdges(state, hasDock = true)
                    .testTag(BOOKMARK_LIST_TAG)
                    .dragsRows(drag),
            state = state,
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(TILE_GAP),
            horizontalArrangement = Arrangement.spacedBy(TILE_GAP),
        ) {
            itemsIndexed(
                folders,
                key = { _, folder -> folderKey(folder.id) },
                // The last one fills its row, so the group ends in a line.
                span = { index, _ -> GridItemSpan(if (index == folders.lastIndex) columns - index % columns else 1) },
                contentType = { _, _ -> "folder" },
            ) { index, folder ->
                val key = folderKey(folder.id)
                val isRaised = drag.isRaised(key)
                FolderRow(
                    folder = folder,
                    subtitle = subtitle(countsText(content.tree.counts(folder.id)), folder.parentId),
                    onClick = { if (selection.isActive) choose(key) else onOpenFolder(folder) },
                    selected = if (selection.isActive) key in selection else null,
                    onHold = { hold(key) },
                    modifier =
                        rowMotion(moves = isRaised)
                            .draggedRow(drag, key, index, folders.size, movable = canReorder && !selection.isActive)
                            .libraryTile(
                                if (isRaised) TileCorners.All else TileCorners.of(index, folders.size, columns),
                            ).inheritsFocus(rowFocus, key),
                ) {
                    RowButtons(count = 1, shown = !selection.isActive) {
                        LibraryIconButton(
                            icon = FetchIcons.Edit,
                            contentDescription =
                                stringResource(
                                    R.string.bookmarks_folder_edit_one,
                                    folderTitle(folder),
                                ),
                            onClick = { onEditFolder(folder) },
                            tint = FetchTheme.colors.contentMuted,
                        )
                    }
                }
            }
            if (folders.isNotEmpty() && bookmarks.isNotEmpty()) {
                item(key = "gap", span = { GridItemSpan(maxLineSpan) }, contentType = "gap") {
                    Spacer(rowMotion().height(FetchTheme.spacing.sm))
                }
            }
            itemsIndexed(
                bookmarks,
                key = { _, bookmark -> bookmarkKey(bookmark.id) },
                span = { _, _ -> GridItemSpan(maxLineSpan) },
                contentType = { _, _ -> "bookmark" },
            ) { index, bookmark ->
                val key = bookmarkKey(bookmark.id)
                val isRaised = drag.isRaised(key)
                BookmarkRow(
                    bookmark = bookmark,
                    subtitle = subtitle(displayUrl(bookmark.url), bookmark.folderId),
                    onClick = { if (selection.isActive) choose(key) else actions.onOpen(bookmark.url) },
                    selected = if (selection.isActive) key in selection else null,
                    onHold = { hold(key) },
                    modifier =
                        rowMotion(moves = isRaised)
                            .draggedRow(drag, key, index, bookmarks.size, movable = canReorder && !selection.isActive)
                            .libraryTile(if (isRaised) TileCorners.All else TileCorners.of(index, bookmarks.size))
                            .inheritsFocus(rowFocus, key),
                ) {
                    RowButtons(count = 2, shown = !selection.isActive) {
                        PinButton(bookmark, bookmark.url in pinnedUrls, actions.onPinChange)
                        LibraryIconButton(
                            icon = FetchIcons.Edit,
                            contentDescription = stringResource(R.string.bookmarks_edit_one, bookmark.title),
                            onClick = { onEdit(bookmark) },
                            tint = FetchTheme.colors.contentMuted,
                        )
                    }
                }
            }
        }
    }
}

/** Folders and bookmarks each have an order of their own, with a gap between them if there are both. */
private fun rowGroups(
    folders: List<BookmarkFolder>,
    bookmarks: List<Bookmark>,
): List<RowGroup> =
    listOf(
        RowGroup(start = 0, keys = folders.map { folderKey(it.id) }),
        RowGroup(
            start = if (folders.isEmpty()) 0 else folders.size + 1,
            keys = bookmarks.map { bookmarkKey(it.id) },
        ),
    )

/** A row's [count] buttons. Their room stays while they are not [shown], so that the names keep their lines. */
@Composable
private fun RowButtons(
    count: Int,
    shown: Boolean,
    buttons: @Composable () -> Unit,
) {
    if (shown) {
        buttons()
    } else {
        Spacer(
            Modifier.size(FetchTheme.spacing.touchTarget * count, FetchTheme.spacing.touchTarget),
        )
    }
}

/** Pins [bookmark] to the new tab page or takes it off; the pin fills as it goes in. */
@Composable
private fun PinButton(
    bookmark: Bookmark,
    pinned: Boolean,
    onPinChange: (Bookmark, Boolean) -> Unit,
) {
    val colors = FetchTheme.colors
    val haptics = FetchTheme.haptics
    val motion = FetchTheme.motion
    val label = stringResource(if (pinned) R.string.bookmarks_unpin else R.string.bookmarks_pin, bookmark.title)
    IconButton(
        onClick = {
            haptics.confirm()
            onPinChange(bookmark, !pinned)
        },
        modifier = Modifier.size(FetchTheme.spacing.touchTarget).semantics { contentDescription = label },
    ) {
        AnimatedContent(
            targetState = pinned,
            transitionSpec = {
                val enter = fadeIn(motion.quick())
                val lands = if (motion.reducedMotion) enter else enter + scaleIn(motion.menu(), initialScale = 0.7f)
                lands togetherWith fadeOut(motion.quick())
            },
            label = "pin",
        ) { isPinned ->
            Icon(
                imageVector = if (isPinned) FetchIcons.PinFilled else FetchIcons.Pin,
                contentDescription = null,
                tint = if (isPinned) colors.accent else colors.contentMuted,
                modifier = Modifier.size(PIN_SIZE),
            )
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

/** What the results' and the top level's places in their lists are kept under, beside the folders' ids. */
private const val RESULTS = "search"
private const val TOP = "top"

/** The width from which two folders fit beside each other with room for their names. */
private val TWO_COLUMNS_FROM = 560.dp
private val PIN_SIZE = 22.dp

internal const val BOOKMARK_LIST_TAG = "bookmark_list"
internal const val BOOKMARK_TITLE_FIELD_TAG = "bookmark_title_field"
internal const val BOOKMARK_URL_FIELD_TAG = "bookmark_url_field"
internal const val BOOKMARKS_NEW_FOLDER_TAG = "bookmarks_new_folder"
internal const val BOOKMARKS_EDIT_FOLDER_TAG = "bookmarks_edit_folder"
internal const val BOOKMARKS_SORT_TAG = "bookmarks_sort"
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
