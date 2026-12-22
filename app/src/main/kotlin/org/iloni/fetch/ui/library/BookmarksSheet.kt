package org.iloni.fetch.ui.library

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import org.iloni.fetch.core.data.bookmarks.BookmarkRepository
import org.iloni.fetch.core.data.shortcuts.ShortcutRepository
import org.iloni.fetch.core.design.FetchTheme

/** What the bookmark dialog saves. [id] is null for a new bookmark. */
data class BookmarkDraft(
    val id: Long?,
    val title: String,
    val url: String,
    val folderName: String?,
    val pinned: Boolean,
)

/**
 * The Bookmarks sheet bound to its repositories: opens a page through [onOpen], and pins
 * bookmarks to the new tab page through [shortcuts].
 */
@Composable
fun BookmarksSheet(
    bookmarks: BookmarkRepository,
    shortcuts: ShortcutRepository,
    onOpen: (url: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val items by remember(bookmarks) { bookmarks.bookmarks() }.collectAsStateWithLifecycle(initialValue = null)
    val pinnedUrls by remember(shortcuts) { shortcuts.pinnedUrls() }.collectAsStateWithLifecycle(initialValue = null)
    val write = rememberLibraryWriter()
    BookmarksSheetContent(
        bookmarks = items,
        pinnedUrls = pinnedUrls,
        onOpen = onOpen,
        onSave = { previous, draft ->
            val previousPinned = previous != null && pinnedUrls.orEmpty().contains(previous.url)
            write { saveBookmark(bookmarks, shortcuts, previous, previousPinned, draft) }
        },
        onDelete = { bookmark -> write { bookmarks.delete(bookmark.id) } },
        onPinChange = { bookmark, pinned -> write { shortcuts.setPinned(bookmark.title, bookmark.url, pinned) } },
        modifier = modifier,
    )
}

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
        bookmarks.add(draft.title, draft.url, draft.folderName)
    } else {
        bookmarks.update(draft.id, draft.title, draft.url, draft.folderName)
    }
    val pinMoves = previous != null && previousPinned && previous.url != draft.url
    if (pinMoves) shortcuts.setPinned(previous.title, previous.url, pinned = false)
    when {
        draft.pinned -> shortcuts.setPinned(draft.title, draft.url, pinned = true)

        // Turned off in the dialog. A new bookmark never unpins a page pinned on its own.
        previousPinned && !pinMoves -> shortcuts.setPinned(draft.title, draft.url, pinned = false)
    }
}

/**
 * The Bookmarks sheet's content: folder filters, search, and the list, with a dialog to add,
 * edit or delete a bookmark. Stateless towards data; it reports changes through callbacks.
 * [bookmarks] and [pinnedUrls] are null until they first load; the list and the dialog wait
 * for both, so a dialog never starts from a pin state that has not loaded yet.
 */
@Composable
fun BookmarksSheetContent(
    bookmarks: List<Bookmark>?,
    pinnedUrls: Set<String>?,
    onOpen: (url: String) -> Unit,
    onSave: (previous: Bookmark?, draft: BookmarkDraft) -> Unit,
    onDelete: (Bookmark) -> Unit,
    onPinChange: (bookmark: Bookmark, pinned: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var selectedFolder by rememberSaveable { mutableStateOf<String?>(null) }
    var editorOpen by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<Long?>(null) }
    val haptics = FetchTheme.haptics

    val loaded = bookmarks != null && pinnedUrls != null
    val sorted = remember(bookmarks) { bookmarks.orEmpty().sortedWith(bookmarkOrder) }
    val folders = remember(sorted) { sorted.mapNotNull { it.folderName }.distinct() }
    val folder = selectedFolder?.takeIf { it in folders }
    val visible =
        remember(sorted, folder, query) {
            sorted.filter { (folder == null || it.folderName == folder) && it.matches(query) }
        }

    LibrarySheetSurface(modifier = modifier) {
        LibraryHeader(title = stringResource(R.string.bookmarks_title)) {
            LibraryIconButton(
                icon = R.drawable.ic_library_add,
                contentDescription = stringResource(R.string.bookmarks_add),
                onClick = {
                    editingId = null
                    editorOpen = true
                },
            )
        }
        LibrarySearchField(query = query, onQueryChange = { query = it })
        if (folders.isNotEmpty()) {
            FolderFilter(folders = folders, selected = folder, onSelect = { selectedFolder = it })
        }
        if (loaded) {
            BookmarkList(
                bookmarks = visible,
                showSections = folder == null && folders.isNotEmpty(),
                pinnedUrls = pinnedUrls.orEmpty(),
                emptyText =
                    stringResource(
                        if (sorted.isEmpty()) R.string.bookmarks_empty else R.string.bookmarks_no_matches,
                    ),
                onOpen = onOpen,
                onEdit = {
                    editingId = it.id
                    editorOpen = true
                },
                onPinChange = { bookmark, pinned ->
                    haptics.confirm()
                    onPinChange(bookmark, pinned)
                },
            )
        }
    }

    val editing = editingId?.let { id -> sorted.firstOrNull { it.id == id } }
    // A bookmark deleted elsewhere while its dialog is open closes the dialog, rather than
    // turning it into an Add dialog that would save a copy.
    val editingGone = loaded && editingId != null && editing == null
    LaunchedEffect(editingGone) {
        if (editingGone) {
            editorOpen = false
            editingId = null
        }
    }
    if (editorOpen && loaded && !editingGone) {
        val close = {
            editorOpen = false
            editingId = null
        }
        BookmarkEditorDialog(
            initial = editing,
            initiallyPinned = editing?.url?.let { pinnedUrls.orEmpty().contains(it) } ?: false,
            defaultFolder = folder,
            onDismiss = close,
            onSave = { draft ->
                haptics.confirm()
                onSave(editing, draft)
                close()
            },
            onDelete =
                editing?.let { bookmark ->
                    {
                        haptics.reject()
                        onDelete(bookmark)
                        close()
                    }
                },
        )
    }
}

@Composable
private fun FolderFilter(
    folders: List<String>,
    selected: String?,
    onSelect: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val chipColors =
        FilterChipDefaults.filterChipColors(
            labelColor = colors.contentMuted,
            selectedContainerColor = colors.accentSubtle,
            selectedLabelColor = colors.accent,
        )
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = FetchTheme.spacing.gutter),
        horizontalArrangement = Arrangement.spacedBy(FetchTheme.spacing.sm),
    ) {
        val all = listOf(null) + folders
        all.forEach { folder ->
            FilterChip(
                selected = folder == selected,
                onClick = { onSelect(folder) },
                label = {
                    Text(
                        folder ?: stringResource(R.string.bookmarks_folder_all),
                        style = FetchTheme.typography.label,
                    )
                },
                shape = FetchTheme.shapes.control,
                colors = chipColors,
            )
        }
    }
}

@Composable
private fun BookmarkList(
    bookmarks: List<Bookmark>,
    showSections: Boolean,
    pinnedUrls: Set<String>,
    emptyText: String,
    onOpen: (String) -> Unit,
    onEdit: (Bookmark) -> Unit,
    onPinChange: (Bookmark, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (bookmarks.isEmpty()) {
        LibraryEmptyState(text = emptyText, modifier = modifier)
        return
    }
    val motion = FetchTheme.motion
    val unfiled = stringResource(R.string.bookmarks_unfiled)
    LazyColumn(
        modifier = modifier.fillMaxWidth().testTag(BOOKMARK_LIST_TAG),
        contentPadding = PaddingValues(bottom = FetchTheme.spacing.sm),
    ) {
        val sections = if (showSections) bookmarks.groupBy { it.folderName } else mapOf(null to bookmarks)
        sections.forEach { (folderName, items) ->
            if (showSections) {
                item(key = "folder:${folderName.orEmpty()}:${folderName == null}", contentType = "header") {
                    LibrarySectionHeader(
                        text = folderName ?: unfiled,
                        modifier =
                            Modifier.animateItem(
                                fadeInSpec = motion.quick(),
                                placementSpec = motion.sheet(),
                                fadeOutSpec = motion.quick(),
                            ),
                    )
                }
            }
            items(items, key = { "bookmark:${it.id}" }, contentType = { "bookmark" }) { bookmark ->
                val pinned = bookmark.url in pinnedUrls
                LibraryRow(
                    title = bookmark.title.ifBlank { displayUrl(bookmark.url) },
                    subtitle = displayUrl(bookmark.url),
                    url = bookmark.url,
                    onClick = { onOpen(bookmark.url) },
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
                        onClick = { onPinChange(bookmark, !pinned) },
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
}

@Composable
private fun BookmarkEditorDialog(
    initial: Bookmark?,
    initiallyPinned: Boolean,
    defaultFolder: String?,
    onDismiss: () -> Unit,
    onSave: (BookmarkDraft) -> Unit,
    onDelete: (() -> Unit)?,
) {
    val colors = FetchTheme.colors
    var title by rememberSaveable(initial?.id) { mutableStateOf(initial?.title.orEmpty()) }
    var url by rememberSaveable(initial?.id) { mutableStateOf(initial?.url.orEmpty()) }
    var folder by rememberSaveable(initial?.id) { mutableStateOf(initial?.folderName ?: defaultFolder.orEmpty()) }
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
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth().testTag(BOOKMARK_URL_FIELD_TAG),
                )
                OutlinedTextField(
                    value = folder,
                    onValueChange = { folder = it },
                    label = { Text(stringResource(R.string.bookmarks_field_folder)) },
                    singleLine = true,
                    shape = FetchTheme.shapes.control,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth().testTag(BOOKMARK_FOLDER_FIELD_TAG),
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
                            folderName = folder.trim().ifEmpty { null },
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
}

/** Unfiled first, then folders and titles in alphabetical order, as the repository sorts. */
private val bookmarkOrder: Comparator<Bookmark> =
    compareBy<Bookmark, String?>(nullsFirst(String.CASE_INSENSITIVE_ORDER)) { it.folderName }
        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.title }
        .thenBy { it.id }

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

internal const val BOOKMARK_LIST_TAG = "bookmark_list"
internal const val BOOKMARK_TITLE_FIELD_TAG = "bookmark_title_field"
internal const val BOOKMARK_URL_FIELD_TAG = "bookmark_url_field"
internal const val BOOKMARK_FOLDER_FIELD_TAG = "bookmark_folder_field"

@Preview
@Composable
private fun BookmarksSheetPreview() {
    FetchTheme {
        BookmarksSheetContent(
            bookmarks =
                listOf(
                    Bookmark(1, "Mozilla", "https://www.mozilla.org/", null, 0, 0),
                    Bookmark(2, "Kotlin docs", "https://kotlinlang.org/docs/", "Work", 0, 0),
                    Bookmark(3, "GeckoView", "https://mozilla.github.io/geckoview/", "Work", 0, 0),
                ),
            pinnedUrls = setOf("https://www.mozilla.org/"),
            onOpen = {},
            onSave = { _, _ -> },
            onDelete = {},
            onPinChange = { _, _ -> },
        )
    }
}
