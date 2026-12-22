package org.iloni.fetch.ui.tabs

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.iloni.fetch.R
import org.iloni.fetch.browser.TabGroup
import org.iloni.fetch.core.data.tabs.TabGroupColor
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.KeyboardPrivacy
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.prompts.ActionEmphasis
import org.iloni.fetch.ui.prompts.PromptAction
import org.iloni.fetch.ui.prompts.PromptDialog
import org.iloni.fetch.ui.prompts.promptFieldColors

/** The first color no group of [groups] has, so new groups differ while there are colors left. */
internal fun nextGroupColor(groups: List<TabGroup>): TabGroupColor {
    val uses = groups.groupingBy { it.color }.eachCount()
    return TabGroupColor.entries.minBy { uses[it] ?: 0 }
}

/**
 * A group's name and color: [group]'s to change, with a way to ungroup its tabs, or with none, a new
 * one's, starting out [color]. A group may go without a name. [isPrivate] is whether its tabs are private.
 */
@Composable
internal fun TabGroupDialog(
    group: TabGroup?,
    color: TabGroupColor,
    isPrivate: Boolean,
    onSave: (name: String, color: TabGroupColor) -> Unit,
    onDismiss: () -> Unit,
    onUngroup: () -> Unit = {},
) {
    // Not saveable: Android may write saved state to disk, and the group may be a private one.
    var name by remember(group?.id) { mutableStateOf(group?.name.orEmpty()) }
    var chosen by remember(group?.id) { mutableStateOf(group?.color ?: color) }
    val focus = remember { FocusRequester() }

    fun save() = onSave(name.trim(), chosen)
    PromptDialog(
        title = stringResource(if (group == null) R.string.tab_group_new else R.string.tab_group_edit),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(TAB_GROUP_DIALOG_TAG),
        actions = {
            if (group != null) {
                PromptAction(
                    text = stringResource(R.string.tab_group_ungroup),
                    onClick = onUngroup,
                    modifier = Modifier.testTag(TAB_GROUP_UNGROUP_TAG),
                )
            }
            PromptAction(stringResource(R.string.tab_group_cancel), onDismiss)
            PromptAction(
                text = stringResource(if (group == null) R.string.tab_group_create else R.string.tab_group_save),
                onClick = ::save,
                modifier = Modifier.testTag(TAB_GROUP_SAVE_TAG),
                emphasis = ActionEmphasis.Primary,
            )
        },
    ) {
        Spacer(Modifier.height(FetchTheme.spacing.md))
        KeyboardPrivacy(isPrivate) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(MAX_NAME_LENGTH) },
                label = { Text(stringResource(R.string.tab_group_name)) },
                singleLine = true,
                keyboardOptions =
                    KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { save() }),
                colors = promptFieldColors(),
                shape = FetchTheme.shapes.control,
                modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag(TAB_GROUP_NAME_TAG),
            )
        }
        Spacer(Modifier.height(FetchTheme.spacing.md))
        FlowRow(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.SpaceBetween) {
            TabGroupColor.entries.forEach { choice ->
                ColorChoice(choice, selected = choice == chosen, onClick = { chosen = choice })
            }
        }
    }
    // A new group is named first; an existing one may only be there to be recolored.
    if (group == null) LaunchedEffect(Unit) { focus.requestFocus() }
}

@Composable
private fun ColorChoice(
    color: TabGroupColor,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val label = stringResource(color.label)
    Box(
        Modifier
            .size(FetchTheme.spacing.touchTarget)
            .clip(CircleShape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = label }
            .testTag(TAB_GROUP_COLOR_TAG),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(SWATCH_SIZE)
                .then(
                    if (selected) Modifier.border(2.dp, FetchTheme.colors.content, CircleShape) else Modifier,
                ).padding(4.dp)
                .background(color.fill, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Icon(
                    imageVector = FetchIcons.Check,
                    contentDescription = null,
                    tint = FetchTheme.colors.groups.onGroup,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

/** Where the chosen tabs go: a new group, one of [groups] (each with how many tabs it has), or out of theirs. */
@Composable
internal fun TabGroupPicker(
    groups: List<Pair<TabGroup, Int>>,
    canRemove: Boolean,
    onNew: () -> Unit,
    onPick: (groupId: String) -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    PromptDialog(
        title = stringResource(R.string.tab_group_pick),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(TAB_GROUP_PICKER_TAG),
        actions = { PromptAction(stringResource(R.string.tab_group_cancel), onDismiss) },
    ) {
        Spacer(Modifier.height(FetchTheme.spacing.sm))
        Column(Modifier.heightIn(max = PICKER_MAX_HEIGHT).verticalScroll(rememberScrollState())) {
            IconRow(FetchIcons.Plus, stringResource(R.string.tab_group_new), onNew, TAB_GROUP_PICK_NEW_TAG)
            groups.forEach { (group, count) ->
                PickerRow({ onPick(group.id) }, TAB_GROUP_PICK_TAG) {
                    GroupTag(groupTitle(group.name, count), group.color, Modifier.weight(1f, fill = false))
                    if (group.name.isNotEmpty()) {
                        Text(
                            text = tabCount(count),
                            style = FetchTheme.typography.caption,
                            color = FetchTheme.colors.contentMuted,
                        )
                    }
                }
            }
            if (canRemove) {
                IconRow(
                    FetchIcons.Close,
                    stringResource(R.string.tab_group_remove),
                    onRemove,
                    TAB_GROUP_PICK_REMOVE_TAG,
                )
            }
        }
    }
}

@Composable
private fun IconRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    tag: String,
) = PickerRow(onClick, tag) {
    val content = FetchTheme.colors.content
    Icon(imageVector = icon, contentDescription = null, tint = content, modifier = Modifier.size(20.dp))
    Text(label, style = FetchTheme.typography.label, color = content, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun PickerRow(
    onClick: () -> Unit,
    tag: String,
    content: @Composable RowScope.() -> Unit,
) {
    val spacing = FetchTheme.spacing
    Row(
        Modifier
            .fillMaxWidth()
            .clip(FetchTheme.shapes.control)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = spacing.touchTarget)
            .padding(horizontal = spacing.sm)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        content = content,
    )
}

/** Before several private tabs close at once, as they never come back. */
@Composable
internal fun ClosePrivateTabsDialog(
    count: Int,
    onClose: () -> Unit,
    onDismiss: () -> Unit,
) {
    PromptDialog(
        title = pluralStringResource(R.plurals.tabs_close_private_title, count, count),
        body = stringResource(R.string.tabs_close_private_body),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(TAB_CLOSE_PRIVATE_DIALOG_TAG),
        actions = {
            PromptAction(stringResource(R.string.tab_group_cancel), onDismiss)
            PromptAction(
                text = stringResource(R.string.tabs_bulk_close),
                onClick = onClose,
                modifier = Modifier.testTag(TAB_CLOSE_PRIVATE_CONFIRM_TAG),
                emphasis = ActionEmphasis.Destructive,
            )
        },
    )
}

private val TabGroupColor.label: Int
    get() =
        when (this) {
            TabGroupColor.Blue -> R.string.tab_group_blue
            TabGroupColor.Teal -> R.string.tab_group_teal
            TabGroupColor.Green -> R.string.tab_group_green
            TabGroupColor.Amber -> R.string.tab_group_amber
            TabGroupColor.Rose -> R.string.tab_group_rose
            TabGroupColor.Slate -> R.string.tab_group_slate
        }

private const val MAX_NAME_LENGTH = 40
private val SWATCH_SIZE = 36.dp
private val PICKER_MAX_HEIGHT = 320.dp

const val TAB_GROUP_DIALOG_TAG = "tab_group_dialog"
const val TAB_GROUP_NAME_TAG = "tab_group_name"
const val TAB_GROUP_COLOR_TAG = "tab_group_color"
const val TAB_GROUP_SAVE_TAG = "tab_group_save"
const val TAB_GROUP_UNGROUP_TAG = "tab_group_ungroup"
const val TAB_GROUP_PICKER_TAG = "tab_group_picker"
const val TAB_GROUP_PICK_TAG = "tab_group_pick"
const val TAB_GROUP_PICK_NEW_TAG = "tab_group_pick_new"
const val TAB_GROUP_PICK_REMOVE_TAG = "tab_group_pick_remove"
const val TAB_CLOSE_PRIVATE_DIALOG_TAG = "tab_close_private_dialog"
const val TAB_CLOSE_PRIVATE_CONFIRM_TAG = "tab_close_private_confirm"
