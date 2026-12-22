package org.iloni.fetch.ui.tabs

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.core.engine.LinkKind
import org.iloni.fetch.ui.BackPreview
import org.iloni.fetch.ui.BackPreviewSurface
import org.iloni.fetch.ui.HoldTooltipState
import org.iloni.fetch.ui.bar.PillIconButton
import org.iloni.fetch.ui.consumeTaps
import org.iloni.fetch.ui.icons.FetchIcons

/**
 * The tab switcher's selection mode: [isActive] from [start] to [end], with the tabs chosen meanwhile,
 * which may be none. It may still name a tab that has closed since.
 */
@Stable
class TabSelection {
    private var chosen by mutableStateOf<Set<String>?>(null)
    private var drag by mutableStateOf<Drag?>(null)

    val isActive: Boolean get() = chosen != null

    /** A finger still holds what it chose, and chooses more as it moves. */
    val isDragging: Boolean get() = drag != null

    operator fun contains(tabId: String): Boolean = chosen?.contains(tabId) == true

    fun start(tabIds: Collection<String> = emptyList()) {
        chosen = tabIds.toSet()
    }

    /**
     * Held: chooses [tabIds] on top of what is chosen, starting the selection if need be. Until [drop], a
     * drag carries the choice on from them ([dragTo]).
     */
    fun hold(tabIds: List<String>) {
        val before = chosen.orEmpty()
        chosen = before + tabIds
        drag = Drag(before, tabIds)
    }

    /**
     * The finger holding is over [tabIds] now: chooses everything from what was held to them in [order], and
     * lets go of what it only passed over before. Says whether that changed anything.
     */
    fun dragTo(
        tabIds: List<String>,
        order: List<String>,
    ): Boolean {
        val drag = drag ?: return false
        val spots = (drag.held + tabIds).map(order::indexOf).filter { it >= 0 }
        if (chosen == null || spots.isEmpty()) return false
        val now = drag.before + order.subList(spots.min(), spots.max() + 1)
        if (now == chosen) return false
        chosen = now
        return true
    }

    fun drop() {
        drag = null
    }

    /** Chooses all of [tabIds], or lets go of them when they all are already. */
    fun toggle(tabIds: Collection<String>) {
        val now = chosen ?: return
        chosen = if (now.containsAll(tabIds)) now - tabIds.toSet() else now + tabIds
    }

    fun end() {
        chosen = null
        drag = null
    }

    /** What was chosen [before] the hold, and what is [held]. */
    private class Drag(
        val before: Set<String>,
        val held: List<String>,
    )
}

@Composable
internal fun rememberTabSelection(): TabSelection = remember { TabSelection() }

/** Whether a tab or a whole group is chosen: a disc in the set's accent with a check, or an empty ring. */
@Composable
internal fun SelectionMark(
    selected: Boolean,
    isPrivate: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    Box(
        modifier
            .size(MARK_SIZE)
            .clip(CircleShape)
            .then(
                if (selected) {
                    Modifier.background(if (isPrivate) colors.privateAccent else colors.accent)
                } else {
                    Modifier.border(2.dp, colors.contentMuted, CircleShape)
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(
                imageVector = FetchIcons.Check,
                contentDescription = null,
                tint = if (isPrivate) colors.onPrivateAccent else colors.onAccent,
                modifier = Modifier.size(MARK_SIZE * 2 / 3),
            )
        }
    }
}

/**
 * The switcher's top corners: Select and, alone in the far one, Close all; or while selecting, the way
 * out of it and how many tabs are chosen. Nothing over an empty set. They lie flat on the background
 * until cards come under them ([cover]), and only then on glass, both at once.
 */
@Composable
internal fun SwitcherTopBar(
    selecting: Boolean,
    selectedCount: Int,
    hasTabs: Boolean,
    isPrivate: Boolean,
    cover: SwitcherCover,
    tooltips: HoldTooltipState,
    onSelect: () -> Unit,
    onEndSelection: () -> Unit,
    onCloseAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = FetchTheme.spacing
    val motion = FetchTheme.motion
    val shape = FetchTheme.shapes.pill
    val enter = fadeIn(motion.quick())
    val exit = fadeOut(motion.quick())
    // Keeps its count on the way out.
    val count = remember { intArrayOf(0) }
    if (selecting) count[0] = selectedCount

    var countWidth by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val safeTop = WindowInsets.safeDrawing.getTop(density)
    val bottom = safeTop + with(density) { (spacing.sm + spacing.touchTarget).toPx() }
    val buttonWidth = with(density) { spacing.touchTarget.roundToPx() }
    val margin = with(density) { spacing.gutter.roundToPx() }
    val covered by remember(cover, selecting, bottom, margin) {
        derivedStateOf {
            val top = cover.top()
            val reach = margin + if (selecting) countWidth else buttonWidth
            top != null && top < bottom && cover.side < reach
        }
    }
    val glassed = animateFloatAsState(if (covered) 1f else 0f, motion.quick(), label = "top controls' glass")
    Box(modifier.fillMaxWidth()) {
        AnimatedVisibility(hasTabs && !selecting, Modifier.align(Alignment.TopStart), enter, exit) {
            OnGlassWhenCovered({ glassed.value }) {
                PillIconButton(
                    icon = FetchIcons.Select,
                    label = stringResource(R.string.tabs_select),
                    onClick = onSelect,
                    modifier = Modifier.testTag(TAB_SELECT_TAG),
                    shape = shape,
                    tooltips = tooltips,
                )
            }
        }
        AnimatedVisibility(hasTabs && !selecting, Modifier.align(Alignment.TopEnd), enter, exit) {
            OnGlassWhenCovered({ glassed.value }) {
                PillIconButton(
                    icon = FetchIcons.CloseAll,
                    label = stringResource(if (isPrivate) R.string.tabs_close_all_private else R.string.tabs_close_all),
                    onClick = onCloseAll,
                    modifier = Modifier.testTag(TAB_CLOSE_ALL_TAG),
                    shape = shape,
                    tint = FetchTheme.colors.destructive,
                    tooltips = tooltips,
                )
            }
        }
        AnimatedVisibility(selecting, Modifier.align(Alignment.TopStart), enter, exit) {
            OnGlassWhenCovered({ glassed.value }, Modifier.onSizeChanged { countWidth = it.width }) {
                Row(Modifier.consumeTaps(), verticalAlignment = Alignment.CenterVertically) {
                    PillIconButton(
                        icon = FetchIcons.Close,
                        label = stringResource(R.string.tabs_select_end),
                        onClick = onEndSelection,
                        modifier = Modifier.testTag(TAB_SELECT_END_TAG),
                        shape = shape,
                        tooltips = tooltips,
                    )
                    Text(
                        text = pluralStringResource(R.plurals.tabs_selected, count[0], count[0]),
                        style = FetchTheme.typography.label,
                        color = FetchTheme.colors.content,
                        modifier =
                            Modifier
                                .padding(end = spacing.lg)
                                .semantics { liveRegion = LiveRegionMode.Polite }
                                .testTag(TAB_SELECTED_COUNT_TAG),
                    )
                }
            }
        }
    }
}

/** [content] flat, or on thick glass by as much as [glass] says, from 0 to 1. */
@Composable
private fun OnGlassWhenCovered(
    glass: () -> Float,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val latestGlass by rememberUpdatedState(glass)
    val any by remember { derivedStateOf { latestGlass() > 0f } }
    Box(modifier) {
        if (any) {
            Box(
                Modifier
                    .matchParentSize()
                    .graphicsLayer { alpha = glass() }
                    .fetchGlassThick(FetchTheme.glass, FetchTheme.shapes.pill)
                    .testTag(TAB_TOP_GLASS_TAG),
            )
        }
        content()
    }
}

/**
 * What can be done with the chosen tabs, in the dock's place and at its height, on the glass the dock
 * turns into ([DockMorph]). On its way out it keeps showing what it last did.
 */
@Composable
internal fun BulkBar(
    /** Every tab of the set showing, those folded away in a group too. */
    tabs: List<TabCard>,
    selection: TabSelection,
    actions: TabSwitcherActions,
    height: Dp,
    back: BackPreview?,
    modifier: Modifier = Modifier,
) {
    val spacing = FetchTheme.spacing
    val haptics = FetchTheme.haptics
    val active = selection.isActive
    val last = remember { arrayOf(tabs to emptyList<TabCard>()) }
    if (active) last[0] = tabs to tabs.filter { it.id in selection }
    val (listed, chosen) = last[0]
    val ids = chosen.map { it.id }
    val all = chosen.size == listed.size
    if (back != null) BackPreviewSurface(back, active)
    Row(
        modifier
            .fillMaxWidth()
            .consumeTaps()
            .heightIn(min = height)
            .padding(horizontal = spacing.pillInset)
            .then(if (active) Modifier.testTag(TAB_BULK_BAR_TAG) else Modifier.clearAndSetSemantics {}),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BulkAction(
            icon = if (all) FetchIcons.Deselect else FetchIcons.Select,
            label = stringResource(if (all) R.string.tabs_deselect else R.string.tabs_select_all),
            description = stringResource(if (all) R.string.tabs_deselect_description else R.string.tabs_select_all),
            onClick = {
                haptics.tabSwitch()
                selection.toggle(tabs.map { it.id })
            },
            modifier = Modifier.weight(1f).testTag(TAB_SELECT_ALL_TAG),
        )
        BulkAction(
            icon = FetchIcons.Group,
            label = stringResource(R.string.tabs_bulk_group),
            description = stringResource(R.string.tabs_bulk_group_description),
            onClick = { actions.onGroupSelected(ids) },
            enabled = ids.isNotEmpty(),
            modifier = Modifier.weight(1f).testTag(TAB_BULK_GROUP_TAG),
        )
        BulkAction(
            icon = FetchIcons.Star,
            label = stringResource(R.string.tabs_bulk_bookmark),
            description = stringResource(R.string.tabs_bulk_bookmark_description),
            onClick = { actions.onBookmarkSelected(ids) },
            // A new tab, or a page that is not on the web, has nothing to bookmark.
            enabled = chosen.any { LinkKind.of(it.url) == LinkKind.Web },
            modifier = Modifier.weight(1f).testTag(TAB_BULK_BOOKMARK_TAG),
        )
        BulkAction(
            icon = FetchIcons.Close,
            label = stringResource(R.string.tabs_bulk_close),
            description = stringResource(R.string.tabs_bulk_close_description),
            onClick = { actions.onCloseSelected(ids) },
            enabled = ids.isNotEmpty(),
            tint = FetchTheme.colors.destructive,
            modifier = Modifier.weight(1f).testTag(TAB_BULK_CLOSE_TAG),
        )
    }
}

@Composable
private fun BulkAction(
    icon: ImageVector,
    label: String,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = FetchTheme.colors.content,
) {
    val spacing = FetchTheme.spacing
    Column(
        modifier
            .heightIn(min = spacing.touchTarget)
            .clip(FetchTheme.shapes.pillInner)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
            // Inactive controls dim; WCAG exempts them from the contrast minimums.
            .alpha(if (enabled) 1f else DISABLED_ALPHA)
            .padding(horizontal = spacing.xxs),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(spacing.xxs, Alignment.CenterVertically),
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(BULK_ICON_SIZE))
        Text(
            text = label,
            style = FetchTheme.typography.caption,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private val MARK_SIZE = 24.dp
private val BULK_ICON_SIZE = 22.dp
private const val DISABLED_ALPHA = 0.38f

const val TAB_TOP_GLASS_TAG = "tab_top_glass"
const val TAB_SELECT_TAG = "tab_select"
const val TAB_CLOSE_ALL_TAG = "tab_close_all"
const val TAB_SELECT_END_TAG = "tab_select_end"
const val TAB_SELECTED_COUNT_TAG = "tab_selected_count"
const val TAB_BULK_BAR_TAG = "tab_bulk_bar"
const val TAB_SELECT_ALL_TAG = "tab_select_all"
const val TAB_BULK_GROUP_TAG = "tab_bulk_group"
const val TAB_BULK_BOOKMARK_TAG = "tab_bulk_bookmark"
const val TAB_BULK_CLOSE_TAG = "tab_bulk_close"
