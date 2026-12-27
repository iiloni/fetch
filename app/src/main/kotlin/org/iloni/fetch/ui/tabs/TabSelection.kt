package org.iloni.fetch.ui.tabs

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.core.engine.LinkKind
import org.iloni.fetch.ui.BackPreview
import org.iloni.fetch.ui.BackPreviewSurface
import org.iloni.fetch.ui.BulkAction
import org.iloni.fetch.ui.HoldTooltipState
import org.iloni.fetch.ui.ItemSelection
import org.iloni.fetch.ui.bar.PillIconButton
import org.iloni.fetch.ui.consumeTaps
import org.iloni.fetch.ui.icons.FetchIcons

/** The tab switcher's selection mode, with the ids of the tabs chosen. It may still name a tab that has closed since. */
typealias TabSelection = ItemSelection<String>

@Composable
internal fun rememberTabSelection(): TabSelection = remember { TabSelection() }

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
    /** Close all leaves some tabs open, as they are pinned. */
    keepsPinned: Boolean,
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
                    label =
                        stringResource(
                            when {
                                isPrivate -> R.string.tabs_close_all_private
                                keepsPinned -> R.string.tabs_close_all_but_pinned
                                else -> R.string.tabs_close_all
                            },
                        ),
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
        // Unpins only where there is nothing to pin.
        val unpins = chosen.isNotEmpty() && chosen.all { it.isPinned }
        BulkAction(
            icon = if (unpins) FetchIcons.UnpinTab else FetchIcons.PinTab,
            label = stringResource(if (unpins) R.string.tabs_bulk_unpin else R.string.tabs_bulk_pin),
            description =
                stringResource(
                    if (unpins) R.string.tabs_bulk_unpin_description else R.string.tabs_bulk_pin_description,
                ),
            onClick = { actions.onPin(ids, !unpins) },
            enabled = ids.isNotEmpty(),
            modifier = Modifier.weight(1f).testTag(TAB_BULK_PIN_TAG),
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
            icon = FetchIcons.SplitView,
            label = stringResource(R.string.tabs_bulk_split),
            description = stringResource(R.string.tabs_bulk_split_description),
            onClick = {
                // The one chosen first is the first pane.
                val pair = selection.inOrder.filter { it in ids }
                if (pair.size == 2) actions.onSplitSelected?.invoke(pair.first(), pair.last())
            },
            enabled = ids.size == 2 && actions.onSplitSelected != null,
            modifier = Modifier.weight(1f).testTag(TAB_BULK_SPLIT_TAG),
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

const val TAB_TOP_GLASS_TAG = "tab_top_glass"
const val TAB_SELECT_TAG = "tab_select"
const val TAB_CLOSE_ALL_TAG = "tab_close_all"
const val TAB_SELECT_END_TAG = "tab_select_end"
const val TAB_SELECTED_COUNT_TAG = "tab_selected_count"
const val TAB_BULK_BAR_TAG = "tab_bulk_bar"
const val TAB_SELECT_ALL_TAG = "tab_select_all"
const val TAB_BULK_GROUP_TAG = "tab_bulk_group"
const val TAB_BULK_PIN_TAG = "tab_bulk_pin"
const val TAB_BULK_BOOKMARK_TAG = "tab_bulk_bookmark"
const val TAB_BULK_SPLIT_TAG = "tab_bulk_split"
const val TAB_BULK_CLOSE_TAG = "tab_bulk_close"
