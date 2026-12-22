package org.iloni.fetch.ui.tabs

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.iloni.fetch.R
import org.iloni.fetch.browser.TabGroup
import org.iloni.fetch.core.data.tabs.TabGroupColor
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.bar.PillIconButton
import org.iloni.fetch.ui.icons.FetchIcons

/** What the switcher's grid lists, in order. */
internal sealed interface SwitcherEntry {
    /** The tab's own id for a card, which the hero looks it up by. */
    val key: String

    /** A group's header, a row of its own above its cards, with the [tabIds] folded away or not. */
    data class Header(
        val group: TabGroup,
        val tabIds: List<String>,
    ) : SwitcherEntry {
        override val key: String get() = "group:${group.id}"
    }

    data class Card(
        val card: TabCard,
        val group: TabGroup?,
    ) : SwitcherEntry {
        override val key: String get() = card.id
    }

    /** Ends a group's last row, so that a tab outside it never stands beside its cards. */
    data class End(
        val groupId: String,
    ) : SwitcherEntry {
        override val key: String get() = "end:$groupId"
    }
}

/**
 * [tabs] under the headers of their [groups]. A collapsed group shows no card but the active tab's and
 * those of [shown], so the page on screen always has a card to shrink into and grow out of.
 */
internal fun switcherEntries(
    tabs: List<TabCard>,
    groups: List<TabGroup>,
    shown: Set<String>,
): List<SwitcherEntry> {
    val known = groups.associateBy { it.id }
    val members = tabs.groupBy { known[it.groupId] }
    return buildList {
        var current: TabGroup? = null
        for (tab in tabs) {
            val group = known[tab.groupId]
            if (group != current) {
                if (group == null) current?.let { add(SwitcherEntry.End(it.id)) }
                if (group != null) add(SwitcherEntry.Header(group, members.getValue(group).map { it.id }))
                current = group
            }
            if (group?.isCollapsed != true || tab.isActive || tab.id in shown) add(SwitcherEntry.Card(tab, group))
        }
    }
}

/**
 * What the grid, [columns] wide, opens on: the active tab's card, or its group's header when that is
 * right above it, which would otherwise wait out of reach behind the controls in the top corners.
 */
internal fun List<SwitcherEntry>.openingIndex(columns: Int): Int {
    val active = indexOfFirst { it is SwitcherEntry.Card && it.card.isActive }.coerceAtLeast(0)
    val header = subList(0, active).indexOfLast { it !is SwitcherEntry.Card }
    return if (header >= 0 && this[header] is SwitcherEntry.Header && active - header <= columns) header else active
}

/** A group's color in the theme showing. */
internal val TabGroupColor.fill: Color
    @Composable get() {
        val groups = FetchTheme.colors.groups
        return when (this) {
            TabGroupColor.Blue -> groups.blue
            TabGroupColor.Teal -> groups.teal
            TabGroupColor.Green -> groups.green
            TabGroupColor.Amber -> groups.amber
            TabGroupColor.Rose -> groups.rose
            TabGroupColor.Slate -> groups.slate
        }
    }

/** What a group goes by: its name, or how many tabs it has. */
@Composable
internal fun groupTitle(
    name: String,
    count: Int,
): String = name.ifEmpty { tabCount(count) }

@Composable
internal fun tabCount(count: Int): String = pluralStringResource(R.plurals.tab_group_count, count, count)

/** A group's name on its own color, the same in the switcher and the strip, so it reads over any page. */
@Composable
internal fun GroupTag(
    text: String,
    color: TabGroupColor,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        style = FetchTheme.typography.label,
        color = FetchTheme.colors.groups.onGroup,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier =
            modifier
                .clip(GroupTagShape)
                .background(color.fill)
                .padding(horizontal = GROUP_TAG_PADDING, vertical = FetchTheme.spacing.xs),
    )
}

/**
 * A group's header in the grid: a tap folds it away or unfolds it, holding it selects all its tabs, and
 * its button opens its name and color. While [selecting], a tap chooses all its tabs or none.
 */
@Composable
internal fun TabGroupHeader(
    group: TabGroup,
    count: Int,
    isPrivate: Boolean,
    selecting: Boolean,
    selected: Int,
    onToggle: () -> Unit,
    onEdit: () -> Unit,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val shape = FetchTheme.shapes.control
    val title = groupTitle(group.name, count)
    val foldState =
        stringResource(if (group.isCollapsed) R.string.tab_group_collapsed else R.string.tab_group_expanded)
    val turn by animateFloatAsState(
        if (group.isCollapsed) 0f else HALF_TURN,
        FetchTheme.motion.quick(),
        label = "group chevron",
    )
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(shape)
                .background(colors.surface)
                .border(GROUP_BORDER, group.color.fill, shape)
                .combinedClickable(
                    role = if (selecting) Role.Checkbox else Role.Button,
                    onClickLabel =
                        when {
                            selecting -> null
                            group.isCollapsed -> stringResource(R.string.tab_group_expand)
                            else -> stringResource(R.string.tab_group_collapse)
                        },
                    onLongClickLabel = stringResource(R.string.tab_group_select).takeUnless { selecting },
                    onLongClick = onSelect.takeUnless { selecting },
                    // The switcher's own haptic marks the hold.
                    hapticFeedbackEnabled = false,
                    onClick = if (selecting) onSelect else onToggle,
                ).semantics {
                    stateDescription = foldState
                    if (selecting) {
                        toggleableState =
                            when (selected) {
                                0 -> ToggleableState.Off
                                count -> ToggleableState.On
                                else -> ToggleableState.Indeterminate
                            }
                    }
                }.heightIn(min = spacing.touchTarget)
                .padding(start = spacing.md)
                .testTag(TAB_GROUP_HEADER_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            GroupTag(title, group.color, Modifier.weight(1f, fill = false))
            if (group.name.isNotEmpty()) {
                Text(
                    text = tabCount(count),
                    style = FetchTheme.typography.caption,
                    color = colors.contentMuted,
                    maxLines = 1,
                )
            }
        }
        if (selecting) {
            Box(Modifier.size(spacing.touchTarget), contentAlignment = Alignment.Center) {
                SelectionMark(selected = selected == count, isPrivate = isPrivate)
            }
        } else {
            Icon(
                imageVector = FetchIcons.ChevronDown,
                contentDescription = null,
                tint = colors.contentMuted,
                modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = turn },
            )
            PillIconButton(
                icon = FetchIcons.More,
                label = stringResource(R.string.tab_group_edit_named, title),
                onClick = onEdit,
                modifier = Modifier.testTag(TAB_GROUP_EDIT_TAG),
                shape = shape,
            )
        }
    }
}

internal val GroupTagShape = RoundedCornerShape(8.dp)
internal val GROUP_TAG_PADDING = 10.dp

/** The line around a group's header and its cards. */
internal val GROUP_BORDER = 1.5.dp
private const val HALF_TURN = 180f

const val TAB_GROUP_HEADER_TAG = "tab_group_header"
const val TAB_GROUP_EDIT_TAG = "tab_group_edit"
