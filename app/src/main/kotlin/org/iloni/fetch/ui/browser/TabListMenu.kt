package org.iloni.fetch.ui.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.ui.DismissScrim
import org.iloni.fetch.ui.bar.PillIconButton
import org.iloni.fetch.ui.bar.TabStripItem
import org.iloni.fetch.ui.consumeTaps
import org.iloni.fetch.ui.icons.FetchIcons

/**
 * The Compact tier's list of open tabs, from the pill's tab count: the set showing, each tab
 * to show or close, a new tab, and the way to the other set. A stand-in until the two-column
 * tab switcher (spec: Tab switcher) replaces it.
 */
@Composable
fun TabListMenu(
    tabs: List<TabStripItem>,
    isPrivate: Boolean,
    /** How many tabs the other set holds: private ones while regular tabs show, and back. */
    otherSetCount: Int,
    onSelect: (String) -> Unit,
    onClose: (String) -> Unit,
    onNewTab: () -> Unit,
    onSwitchSet: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val title = stringResource(if (isPrivate) R.string.tabs_private_title else R.string.tabs_title)
    val windowHeight =
        with(LocalDensity.current) {
            LocalWindowInfo.current.containerSize.height
                .toDp()
        }
    // Before the window is measured its size reads zero, which must not collapse the list.
    val maxHeight = if (windowHeight > 0.dp) windowHeight * MAX_HEIGHT_FRACTION else Dp.Infinity
    Box(modifier = modifier.fillMaxSize()) {
        DismissScrim(onDismiss)
        Column(
            modifier =
                Modifier
                    .align(AbsoluteAlignment.BottomRight)
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
                    ).padding(
                        start = spacing.gutter,
                        end = spacing.gutter,
                        bottom = spacing.pillHeight + spacing.pillMargin * 2,
                    ).width(LIST_WIDTH)
                    .heightIn(max = maxHeight)
                    .fetchGlassThick(FetchTheme.glass, FetchTheme.shapes.sheet)
                    .consumeTaps()
                    .semantics { paneTitle = title }
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = spacing.xs)
                    .testTag(TAB_LIST_TAG),
        ) {
            Text(
                text = title,
                style = FetchTheme.typography.label,
                color = if (isPrivate) colors.privateAccent else colors.contentMuted,
                modifier = Modifier.padding(horizontal = spacing.lg, vertical = spacing.sm),
            )
            tabs.forEach { tab -> TabRow(tab, isPrivate, onSelect, onClose) }
            ActionRow(
                icon = FetchIcons.Plus,
                label = stringResource(if (isPrivate) R.string.menu_new_private_tab else R.string.menu_new_tab),
                onClick = onNewTab,
            )
            if (isPrivate || otherSetCount > 0) {
                ActionRow(
                    icon = if (isPrivate) null else FetchIcons.Private,
                    label =
                        if (isPrivate) {
                            stringResource(R.string.tabs_show_regular, otherSetCount)
                        } else {
                            stringResource(R.string.tabs_show_private, otherSetCount)
                        },
                    onClick = onSwitchSet,
                    modifier = Modifier.testTag(TAB_LIST_SWITCH_TAG),
                )
            }
        }
    }
}

@Composable
private fun TabRow(
    tab: TabStripItem,
    isPrivate: Boolean,
    onSelect: (String) -> Unit,
    onClose: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val title = tab.title.ifEmpty { stringResource(R.string.tab_untitled) }
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = spacing.touchTarget)
                .padding(end = spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier =
                Modifier
                    .weight(1f)
                    .heightIn(min = spacing.touchTarget)
                    .clip(FetchTheme.shapes.control)
                    .clickable(role = Role.Tab) { onSelect(tab.id) }
                    .semantics { selected = tab.isActive }
                    .padding(horizontal = spacing.lg),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                if (tab.isActive) {
                    Box(
                        Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (isPrivate) colors.privateAccent else colors.accent),
                    )
                }
            }
            Text(
                text = title,
                style = FetchTheme.typography.label,
                color = colors.content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        PillIconButton(
            icon = FetchIcons.Close,
            label = stringResource(R.string.tab_close, title),
            onClick = { onClose(tab.id) },
        )
    }
}

@Composable
private fun ActionRow(
    icon: ImageVector?,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = FetchTheme.spacing
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = spacing.touchTarget)
                .clip(FetchTheme.shapes.control)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = spacing.lg),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
            icon?.let { Icon(imageVector = it, contentDescription = null, tint = FetchTheme.colors.content) }
        }
        Text(text = label, style = FetchTheme.typography.label, color = FetchTheme.colors.content)
    }
}

private val LIST_WIDTH = 300.dp
private const val MAX_HEIGHT_FRACTION = 0.6f

const val TAB_LIST_TAG = "tab_list"
const val TAB_LIST_SWITCH_TAG = "tab_list_switch"
