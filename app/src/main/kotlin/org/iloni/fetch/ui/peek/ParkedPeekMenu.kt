package org.iloni.fetch.ui.peek

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import org.iloni.fetch.R
import org.iloni.fetch.browser.LinkPeek
import org.iloni.fetch.ui.browser.MenuItem
import org.iloni.fetch.ui.browser.collectState
import org.iloni.fetch.ui.icons.FetchIcons

/** What can be done with a parked preview without bringing it back first. */
internal class ParkedPeekActions(
    /** Null where a floating tab has no room. */
    val onFloat: (() -> Unit)?,
    /** Null where two pages have none. */
    val onSplit: (() -> Unit)?,
    val onOpenTab: () -> Unit,
    val onClose: () -> Unit,
)

/** The rows of [ParkedPeekMenu], closing it last. Assistive technology is offered the same on the pill itself. */
@Composable
internal fun parkedPeekItems(actions: ParkedPeekActions): List<MenuItem> {
    @Composable
    fun item(
        label: Int,
        icon: ImageVector,
        tag: String,
        run: () -> Unit,
    ) = MenuItem(label = stringResource(label), icon = icon, onClick = run, tag = tag)
    return listOfNotNull(
        actions.onFloat?.let { item(R.string.floating_open, FetchIcons.FloatingWindow, PARKED_FLOAT_TAG, it) },
        actions.onSplit?.let { item(R.string.peek_split, FetchIcons.SplitView, PARKED_SPLIT_TAG, it) },
        item(R.string.peek_new_tab, FetchIcons.Plus, PARKED_NEW_TAB_TAG, actions.onOpenTab),
        item(R.string.peek_close, FetchIcons.Close, PARKED_CLOSE_TAG, actions.onClose),
    )
}

/**
 * What holding the pill of the parked preview [peek] opens, over that: its [items] under the address of its page. Null, it
 * is closed. [anchor] is where the pill is, in the pixels of what holds this.
 */
@Composable
internal fun ParkedPeekMenu(
    peek: LinkPeek?,
    items: List<MenuItem>,
    anchor: () -> Rect,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Whose it was, and where, for its way out: the pill can be gone by then.
    var last by remember { mutableStateOf(peek) }
    if (peek != null && last !== peek) last = peek
    val shown = last ?: return
    val place = remember { LastPlace() }
    val page by shown.session.collectState()
    PeekMenu(
        open = peek != null,
        url = page.url.takeUnless { page.isBlank } ?: shown.url,
        items =
            items.map {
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
        title = stringResource(R.string.peek_parked_menu),
        isOverPage = true,
    )
}

/** Where a menu's anchor is, or was before it went. Only used while laying out. */
internal class LastPlace {
    private var last = Rect.Zero

    fun of(now: Rect): Rect {
        if (!now.isEmpty) last = now
        return last
    }
}

const val PARKED_FLOAT_TAG = "parked_float"
const val PARKED_SPLIT_TAG = "parked_split"
const val PARKED_NEW_TAB_TAG = "parked_new_tab"
const val PARKED_CLOSE_TAG = "parked_close"
