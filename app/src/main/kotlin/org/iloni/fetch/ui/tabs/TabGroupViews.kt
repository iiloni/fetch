package org.iloni.fetch.ui.tabs

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.iloni.fetch.R
import org.iloni.fetch.browser.TabGroup
import org.iloni.fetch.core.data.tabs.TabGroupColor
import org.iloni.fetch.core.design.FetchRadii
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.HoldTooltipState
import org.iloni.fetch.ui.SelectionMark
import org.iloni.fetch.ui.bar.PillIconButton
import org.iloni.fetch.ui.icons.FetchIcons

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
 * A group in the grid: one card tinted in its color, with the group's tag on top, which its tabs' cards
 * lie on. The tint is all that holds it together: lines around the group and each of its cards were noise.
 */
@Composable
internal fun TabGroupCard(
    group: TabGroup,
    count: Int,
    isPrivate: Boolean,
    selecting: Boolean,
    selected: Int,
    tooltips: HoldTooltipState,
    headerHeight: Dp,
    onToggle: () -> Unit,
    /** Null where the group can only be folded. */
    onEdit: (() -> Unit)?,
    onSelect: () -> Unit,
    onHold: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .clip(GroupCardShape)
            .background(FetchTheme.colors.groups.tint(group.color.fill))
            .testTag(TAB_GROUP_CARD_TAG),
    ) {
        TabGroupHeader(
            group = group,
            count = count,
            isPrivate = isPrivate,
            selecting = selecting,
            selected = selected,
            tooltips = tooltips,
            onToggle = onToggle,
            onEdit = onEdit,
            onSelect = onSelect,
            onHold = onHold,
            modifier = Modifier.height(headerHeight),
        )
    }
}

/**
 * The top of a group's card: a tap folds the group or unfolds it, holding it selects all its tabs, and
 * its button opens its name and color. While [selecting], a tap chooses all its tabs or none.
 */
@Composable
private fun TabGroupHeader(
    group: TabGroup,
    count: Int,
    isPrivate: Boolean,
    selecting: Boolean,
    selected: Int,
    tooltips: HoldTooltipState,
    onToggle: () -> Unit,
    onEdit: (() -> Unit)?,
    onSelect: () -> Unit,
    onHold: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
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
                .clip(GroupCardShape)
                .combinedClickable(
                    role = if (selecting) Role.Checkbox else Role.Button,
                    onClickLabel =
                        when {
                            selecting -> null
                            group.isCollapsed -> stringResource(R.string.tab_group_expand)
                            else -> stringResource(R.string.tab_group_collapse)
                        },
                    onLongClickLabel = stringResource(R.string.tab_group_select),
                    onLongClick = onHold,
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
                }.padding(start = spacing.sm)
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
                    color = colors.content,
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
                tint = colors.content,
                modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = turn },
            )
            if (onEdit == null) {
                Spacer(Modifier.width(spacing.md))
            } else {
                PillIconButton(
                    icon = FetchIcons.More,
                    label = stringResource(R.string.tab_group_edit_named, title),
                    onClick = onEdit,
                    modifier = Modifier.testTag(TAB_GROUP_EDIT_TAG),
                    shape = CircleShape,
                    tooltips = tooltips,
                )
            }
        }
    }
}

internal val GroupTagShape = RoundedCornerShape(8.dp)
internal val GROUP_TAG_PADDING = 10.dp

/** Between a group's edge and its cards. */
internal val GROUP_INSET = 8.dp

/** The tabs' own corners, as a group stands among their cards. */
private val GroupCardShape = RoundedCornerShape(FetchRadii().card)
private const val HALF_TURN = 180f

const val TAB_GROUP_CARD_TAG = "tab_group_card"
const val TAB_GROUP_HEADER_TAG = "tab_group_header"
const val TAB_GROUP_EDIT_TAG = "tab_group_edit"
