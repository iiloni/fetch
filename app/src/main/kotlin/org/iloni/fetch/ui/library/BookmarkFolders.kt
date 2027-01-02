package org.iloni.fetch.ui.library

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.iloni.fetch.R
import org.iloni.fetch.core.data.bookmarks.Bookmark
import org.iloni.fetch.core.data.bookmarks.BookmarkCounts
import org.iloni.fetch.core.data.bookmarks.BookmarkFolder
import org.iloni.fetch.core.data.bookmarks.BookmarkTree
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.prompts.ActionEmphasis
import org.iloni.fetch.ui.prompts.PromptAction
import org.iloni.fetch.ui.prompts.PromptDialog
import org.iloni.fetch.ui.prompts.promptFieldColors

/** A folder's name to show; one kept from an old version or a file may have none. */
@Composable
internal fun folderTitle(folder: BookmarkFolder): String =
    folder.name.ifBlank { stringResource(R.string.bookmarks_folder_unnamed) }

/** Where [folderId] is, from the outermost folder on, or the top level's name. */
@Composable
internal fun folderPath(
    tree: BookmarkTree,
    folderId: Long?,
): String {
    val path = tree.path(folderId)
    if (path.isEmpty()) return stringResource(R.string.bookmarks_title)
    val unnamed = stringResource(R.string.bookmarks_folder_unnamed)
    return path.joinToString(PATH_SEPARATOR) { it.name.ifBlank { unnamed } }
}

/** "2 folders and 12 bookmarks", or whichever of them there are. */
@Composable
internal fun countsText(counts: BookmarkCounts): String {
    val folders = pluralStringResource(R.plurals.bookmarks_count_folders, counts.folders, counts.folders)
    val bookmarks = pluralStringResource(R.plurals.bookmarks_count, counts.bookmarks, counts.bookmarks)
    return when {
        counts.isEmpty -> stringResource(R.string.bookmarks_folder_empty_short)
        counts.folders == 0 -> bookmarks
        counts.bookmarks == 0 -> folders
        else -> stringResource(R.string.bookmarks_count_both, folders, bookmarks)
    }
}

/** The way to the open folder, from the top level through those [around] it: a tap goes back to any of them. */
@Composable
internal fun FolderPathRow(
    around: List<BookmarkFolder>,
    onSelect: (folderId: Long?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    // The nearest folder is at the end of the path, and in sight from the first frame.
    val scroll = rememberScrollState(Int.MAX_VALUE)
    Row(
        modifier =
            modifier
                .tuckedUnderTitle()
                .fillMaxWidth()
                .testTag(BOOKMARK_PATH_TAG)
                .horizontalScroll(scroll)
                .padding(start = SHEET_TEXT_INSET - spacing.sm, end = spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        (listOf(null) + around).forEach { folder ->
            Box(
                modifier =
                    Modifier
                        .heightIn(min = spacing.touchTarget)
                        .widthIn(min = spacing.touchTarget)
                        .clip(FetchTheme.shapes.control)
                        .clickable(role = Role.Button) { onSelect(folder?.id) }
                        .padding(horizontal = spacing.sm),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    text = folder?.let { folderTitle(it) } ?: stringResource(R.string.bookmarks_title),
                    style = FetchTheme.typography.label,
                    color = colors.accent,
                    maxLines = 1,
                )
            }
            Text(
                text = PATH_SEPARATOR.trim(),
                style = FetchTheme.typography.label,
                color = colors.contentMuted,
                modifier = Modifier.clearAndSetSemantics {},
            )
        }
    }
}

/** Closer to the title than two full touch targets on top of each other come; the title takes no touches. */
private fun Modifier.tuckedUnderTitle(): Modifier =
    layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        val overlap = PATH_OVERLAP.roundToPx()
        layout(placeable.width, placeable.height - overlap) { placeable.place(0, -overlap) }
    }

/** A dialog's folder choice: where [folderId] is, opening the picker. */
@Composable
internal fun FolderField(
    tree: BookmarkTree,
    folderId: Long?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(FetchTheme.shapes.control)
                .border(1.dp, colors.border, FetchTheme.shapes.control)
                .clickable(role = Role.DropdownList, onClick = onClick)
                .heightIn(min = spacing.pillHeight)
                .padding(horizontal = spacing.lg, vertical = spacing.sm)
                .testTag(BOOKMARK_FOLDER_FIELD_TAG),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.bookmarks_field_folder),
                style = FetchTheme.typography.caption,
                color = colors.contentMuted,
            )
            Text(
                text = folderPath(tree, folderId),
                style = FetchTheme.typography.body,
                color = colors.content,
                maxLines = 1,
                // The folder itself is at the end.
                overflow = TextOverflow.StartEllipsis,
            )
        }
        Icon(
            imageVector = FetchIcons.ChevronDown,
            contentDescription = null,
            tint = colors.contentMuted,
            modifier = Modifier.size(20.dp),
        )
    }
}

/**
 * Picks a folder, or the top level, out of all of them, or a new one in the folder [selected] now.
 * [moving] are folders looking for a new place: none can go into itself, so they are left out with all
 * that is in them. Without [marksSelected] what is moving comes from several places, and none is marked.
 */
@Composable
internal fun FolderPickerDialog(
    tree: BookmarkTree,
    selected: Long?,
    onPick: (folderId: Long?) -> Unit,
    onAddFolder: AddFolder,
    onDismiss: () -> Unit,
    moving: Set<Long> = emptySet(),
    marksSelected: Boolean = true,
) {
    val folders = remember(tree, moving) { tree.outline.without(moving) }
    var naming by rememberSaveable { mutableStateOf(false) }
    PromptDialog(
        title = stringResource(R.string.bookmarks_folder_pick),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(FOLDER_PICKER_TAG),
        actions = { PromptAction(stringResource(R.string.library_cancel), onDismiss) },
    ) {
        Spacer(Modifier.height(FetchTheme.spacing.sm))
        LazyColumn(
            Modifier.weight(1f, fill = false).heightIn(max = PICKER_MAX_HEIGHT).testTag(FOLDER_PICKER_LIST_TAG),
        ) {
            item(key = "new", contentType = "new") {
                PickerRow(
                    icon = FetchIcons.NewFolder,
                    label = stringResource(R.string.bookmarks_folder_new),
                    modifier = Modifier.clickable(role = Role.Button) { naming = true },
                )
            }
            item(key = "top", contentType = "folder") {
                val isSelected = marksSelected && selected == null
                PickerRow(
                    icon = FetchIcons.Bookmarks,
                    label = stringResource(R.string.bookmarks_title),
                    isSelected = isSelected,
                    modifier = Modifier.selectable(isSelected, role = Role.RadioButton) { onPick(null) },
                )
            }
            items(folders, key = { (folder, _) -> folder.id }, contentType = { "folder" }) { (folder, depth) ->
                PickerRow(
                    icon = FetchIcons.Folder,
                    label = folderTitle(folder),
                    depth = depth + 1,
                    isSelected = folder.id == selected,
                    modifier =
                        Modifier.selectable(folder.id == selected, role = Role.RadioButton) { onPick(folder.id) },
                )
            }
        }
    }
    if (naming) {
        FolderDialog(
            tree = tree,
            folder = null,
            // Where the picker stands, which may not be a place for what is moving.
            parentId = selected,
            onSave = { name, parentId ->
                naming = false
                onAddFolder(name, parentId, onPick)
            },
            onAddFolder = onAddFolder,
            onDismiss = { naming = false },
            title = stringResource(R.string.bookmarks_folder_new_in, folderPath(tree, selected)),
            choosesPlace = false,
        )
    }
}

/** Adds a folder, and says which it is once it is there. */
internal typealias AddFolder = (name: String, parentId: Long?, onAdded: (id: Long) -> Unit) -> Unit

/** The outline but for the folders [folderIds] and what is in them. */
private fun List<Pair<BookmarkFolder, Int>>.without(folderIds: Set<Long>): List<Pair<BookmarkFolder, Int>> {
    if (folderIds.isEmpty()) return this
    // How deep the folder being left out is, while what is in it goes by.
    var outside = Int.MAX_VALUE
    return filter { (folder, depth) ->
        if (depth <= outside) outside = if (folder.id in folderIds) depth else Int.MAX_VALUE
        outside == Int.MAX_VALUE
    }
}

@Composable
private fun PickerRow(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    depth: Int = 0,
    isSelected: Boolean = false,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val tint = if (isSelected) colors.accent else colors.content
    Row(
        Modifier
            .fillMaxWidth()
            .clip(FetchTheme.shapes.control)
            .then(modifier)
            .heightIn(min = spacing.touchTarget)
            .padding(start = spacing.sm + INDENT * minOf(depth, MAX_INDENTS), end = spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Text(
            text = label,
            style = FetchTheme.typography.body,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (isSelected) {
            Icon(
                imageVector = FetchIcons.Check,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/**
 * A folder's name and place: [folder]'s to change, with a way to delete it, or with none, a new one's,
 * starting out in [parentId]. Without [choosesPlace] it only asks for the name.
 */
@Composable
internal fun FolderDialog(
    tree: BookmarkTree,
    folder: BookmarkFolder?,
    parentId: Long?,
    onSave: (name: String, parentId: Long?) -> Unit,
    onAddFolder: AddFolder,
    onDismiss: () -> Unit,
    title: String =
        stringResource(
            if (folder ==
                null
            ) {
                R.string.bookmarks_folder_new
            } else {
                R.string.bookmarks_folder_edit
            },
        ),
    choosesPlace: Boolean = true,
    onDelete: () -> Unit = {},
) {
    var name by rememberSaveable(folder?.id) { mutableStateOf(folder?.name.orEmpty()) }
    var parent by rememberSaveable(folder?.id) { mutableStateOf(parentId) }
    var picking by rememberSaveable { mutableStateOf(false) }
    val focus = remember { FocusRequester() }

    fun save() {
        if (name.isNotBlank()) onSave(name.trim(), parent)
    }
    PromptDialog(
        title = title,
        titleMaxLines = MAX_TITLE_LINES,
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(FOLDER_DIALOG_TAG),
        actions = {
            if (folder != null) {
                PromptAction(
                    text = stringResource(R.string.bookmarks_delete),
                    onClick = onDelete,
                    modifier = Modifier.testTag(FOLDER_DELETE_TAG),
                )
            }
            PromptAction(stringResource(R.string.library_cancel), onDismiss)
            PromptAction(
                text =
                    stringResource(
                        if (folder ==
                            null
                        ) {
                            R.string.bookmarks_folder_create
                        } else {
                            R.string.bookmarks_save
                        },
                    ),
                onClick = ::save,
                modifier = Modifier.testTag(FOLDER_SAVE_TAG),
                emphasis = ActionEmphasis.Primary,
                enabled = name.isNotBlank(),
            )
        },
    ) {
        Spacer(Modifier.height(FetchTheme.spacing.md))
        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(MAX_NAME_LENGTH) },
            label = { Text(stringResource(R.string.bookmarks_field_title)) },
            singleLine = true,
            keyboardOptions =
                KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { save() }),
            colors = promptFieldColors(),
            shape = FetchTheme.shapes.control,
            modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag(FOLDER_NAME_TAG),
        )
        if (choosesPlace) {
            Spacer(Modifier.height(FetchTheme.spacing.md))
            FolderField(tree = tree, folderId = parent, onClick = { picking = true })
        }
    }
    // A new folder is named first; an existing one may only be there to be moved.
    if (folder == null) LaunchedEffect(Unit) { focus.requestFocus() }
    if (picking) {
        FolderPickerDialog(
            tree = tree,
            selected = parent,
            onPick = {
                parent = it
                picking = false
            },
            onAddFolder = onAddFolder,
            onDismiss = { picking = false },
            moving = setOfNotNull(folder?.id),
        )
    }
}

/** Before a folder goes with what is in it, which never comes back: says how much that is. */
@Composable
internal fun DeleteFolderDialog(
    folder: BookmarkFolder,
    counts: BookmarkCounts,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    PromptDialog(
        title = stringResource(R.string.bookmarks_folder_delete_title, folderTitle(folder)),
        titleMaxLines = MAX_TITLE_LINES,
        body = stringResource(R.string.bookmarks_folder_delete_body, countsText(counts)),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(FOLDER_DELETE_DIALOG_TAG),
        actions = {
            PromptAction(stringResource(R.string.library_cancel), onDismiss)
            PromptAction(
                text = stringResource(R.string.bookmarks_delete),
                onClick = onDelete,
                modifier = Modifier.testTag(FOLDER_DELETE_CONFIRM_TAG),
                emphasis = ActionEmphasis.Destructive,
            )
        },
    )
}

/** A folder in the bookmarks list: what it holds under its name. */
@Composable
internal fun FolderRow(
    folder: BookmarkFolder,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean? = null,
    onHold: (() -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    LibraryIconRow(
        icon = FetchIcons.Folder,
        title = folderTitle(folder),
        subtitle = subtitle,
        onClick = onClick,
        inTile = true,
        selected = selected,
        onHold = onHold,
        modifier = modifier.testTag(BOOKMARK_FOLDER_ROW_TAG),
        trailing = trailing,
    )
}

/** A bookmark in the bookmarks list: its address, or what else the [subtitle] says, under its name. */
@Composable
internal fun BookmarkRow(
    bookmark: Bookmark,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String = displayUrl(bookmark.url),
    selected: Boolean? = null,
    onHold: (() -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    LibraryRow(
        title = bookmark.title.ifBlank { displayUrl(bookmark.url) },
        subtitle = subtitle,
        url = bookmark.url,
        onClick = onClick,
        inTile = true,
        selected = selected,
        onHold = onHold,
        modifier = modifier.testTag(BOOKMARK_ROW_TAG),
        trailing = trailing,
    )
}

/** Mirrored by the text itself in right-to-left languages. */
internal const val PATH_SEPARATOR = " › "

private const val MAX_NAME_LENGTH = 500

/** A title with a folder's name or path in it, which may be of any length, leaves room for the buttons. */
private const val MAX_TITLE_LINES = 3

/** Deeper folders line up with these: their names need the room more. */
private const val MAX_INDENTS = 6
private val INDENT = 16.dp
private val PATH_OVERLAP = 10.dp
private val PICKER_MAX_HEIGHT = 360.dp

internal const val BOOKMARK_PATH_TAG = "bookmark_path"
internal const val BOOKMARK_ROW_TAG = "bookmark_row"
internal const val BOOKMARK_FOLDER_ROW_TAG = "bookmark_folder_row"
internal const val BOOKMARK_FOLDER_FIELD_TAG = "bookmark_folder_field"
internal const val FOLDER_PICKER_TAG = "folder_picker"
internal const val FOLDER_PICKER_LIST_TAG = "folder_picker_list"
internal const val FOLDER_DIALOG_TAG = "folder_dialog"
internal const val FOLDER_NAME_TAG = "folder_name"
internal const val FOLDER_SAVE_TAG = "folder_save"
internal const val FOLDER_DELETE_TAG = "folder_delete"
internal const val FOLDER_DELETE_DIALOG_TAG = "folder_delete_dialog"
internal const val FOLDER_DELETE_CONFIRM_TAG = "folder_delete_confirm"
