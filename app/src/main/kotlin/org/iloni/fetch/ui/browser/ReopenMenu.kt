package org.iloni.fetch.ui.browser

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.res.stringResource
import org.iloni.fetch.R
import org.iloni.fetch.browser.TabModel
import org.iloni.fetch.ui.bar.rememberLast
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.peek.LastPlace
import org.iloni.fetch.ui.peek.PeekMenu

/** The rows of [ReopenMenu], without those that cannot be had now. Assistive technology is offered the same on the pill. */
@Composable
internal fun reopenItems(
    onFloat: (() -> Unit)?,
    onSplit: (() -> Unit)?,
): List<MenuItem> =
    listOfNotNull(
        onFloat?.let {
            MenuItem(
                label = stringResource(R.string.floating_window),
                icon = FetchIcons.FloatingWindow,
                onClick = it,
                tag = REOPEN_FLOAT_TAG,
            )
        },
        onSplit?.let {
            MenuItem(
                label = stringResource(R.string.split_menu),
                icon = FetchIcons.SplitView,
                onClick = it,
                tag = REOPEN_SPLIT_TAG,
            )
        },
    )

/**
 * What holding the pill of the closed [tab] opens, over that: where it can come back, by [items], under its address. Null,
 * it is closed. [anchor] is where the pill is, in the pixels of what holds this.
 */
@Composable
internal fun ReopenMenu(
    tab: TabModel?,
    items: List<MenuItem>,
    anchor: () -> Rect,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // What it had, and where, for its way out: the tab is back by then, and the pill gone.
    val (last, lastItems) = rememberLast(tab?.let { it to items }) ?: return
    val place = remember { LastPlace() }
    PeekMenu(
        open = tab != null,
        url = last.url,
        items =
            lastItems.map {
                it.copy(
                    onClick = {
                        onDismiss()
                        it.onClick()
                    },
                )
            },
        anchor = { place.of(anchor()) },
        onDismiss = onDismiss,
        modifier = modifier,
        title = stringResource(R.string.bar_reopen_menu),
        isOverPage = true,
    )
}

const val REOPEN_FLOAT_TAG = "reopen_float"
const val REOPEN_SPLIT_TAG = "reopen_split"
