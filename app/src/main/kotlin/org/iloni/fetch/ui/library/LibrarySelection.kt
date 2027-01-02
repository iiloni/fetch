package org.iloni.fetch.ui.library

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.ui.BulkAction
import org.iloni.fetch.ui.ItemSelection
import org.iloni.fetch.ui.consumeTaps
import org.iloni.fetch.ui.icons.FetchIcons

/**
 * A sheet's header while nothing is being selected ([idle]), or the way out of selecting and how many are
 * chosen, with what stays [below] that.
 */
@Composable
internal fun LibrarySelectionHeader(
    selecting: Boolean,
    count: Int,
    onEndSelection: () -> Unit,
    endTag: String,
    modifier: Modifier = Modifier,
    below: @Composable () -> Unit = {},
    idle: @Composable () -> Unit,
) {
    LibraryPlaces(key = selecting, value = count, modifier = modifier.fillMaxWidth()) { isSelecting, chosen ->
        if (isSelecting) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LibraryIconButton(
                        icon = FetchIcons.Close,
                        contentDescription = stringResource(R.string.tabs_select_end),
                        onClick = onEndSelection,
                        modifier = Modifier.padding(start = FetchTheme.spacing.xs).testTag(endTag),
                    )
                    LibraryTitle(
                        text = pluralStringResource(R.plurals.tabs_selected, chosen, chosen),
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                below()
            }
        } else {
            idle()
        }
    }
}

/**
 * What can be done with the chosen of [items], in the dock's place, as in the tab switcher: choosing all of them,
 * then the sheet's own [actions]. On its way out it keeps showing what it last did.
 */
@Composable
internal fun <T, K : Any> LibraryBulkBar(
    /** Everything that can be chosen. */
    items: List<T>,
    idOf: (T) -> K,
    selection: ItemSelection<K>,
    tag: String,
    allTag: String,
    modifier: Modifier = Modifier,
    /** Each does what it does through `ifActive`. */
    actions: @Composable RowScope.(chosen: List<T>, ifActive: (() -> Unit) -> Unit) -> Unit,
) {
    val spacing = FetchTheme.spacing
    val haptics = FetchTheme.haptics
    val active = selection.isActive
    val last = remember { arrayOf(items to emptyList<T>()) }
    if (active) last[0] = items to items.filter { idOf(it) in selection }
    val (listed, chosen) = last[0]
    val all = chosen.size == listed.size
    Row(
        modifier
            .fillMaxWidth()
            .fetchGlassThick(FetchTheme.glass, FetchTheme.shapes.pill)
            .consumeTaps()
            .heightIn(min = spacing.pillHeight)
            .padding(horizontal = spacing.pillInset)
            .then(if (active) Modifier.testTag(tag) else Modifier.clearAndSetSemantics {}),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BulkAction(
            icon = if (all) FetchIcons.Deselect else FetchIcons.Select,
            label = stringResource(if (all) R.string.tabs_deselect else R.string.tabs_select_all),
            description = stringResource(if (all) R.string.tabs_deselect_description else R.string.tabs_select_all),
            onClick = {
                haptics.tabSwitch()
                selection.toggle(items.map(idOf))
            },
            modifier = Modifier.weight(1f).testTag(allTag),
        )
        // On its way out it can still be tapped, as by the second of two quick taps.
        actions(chosen) { action -> if (selection.isActive) action() }
    }
}
