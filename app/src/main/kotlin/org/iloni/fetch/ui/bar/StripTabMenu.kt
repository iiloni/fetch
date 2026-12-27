package org.iloni.fetch.ui.bar

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.res.stringResource
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.browser.MenuItem
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.library.LibraryMenu
import org.iloni.fetch.ui.split.placedAt

/** The menu of the tab that was held in the strip. */
@Stable
internal class StripTabMenuState {
    /** The tab it is for, still while it closes. */
    var tab by mutableStateOf<TabStripItem?>(null)
        private set

    /** Where the tab's chip was, in the page area. */
    var chip by mutableStateOf(Rect.Zero)
        private set
    var isOpen by mutableStateOf(false)
        private set

    fun open(
        tab: TabStripItem,
        chip: Rect,
    ) {
        this.tab = tab
        this.chip = chip
        isOpen = true
    }

    fun dismiss() {
        isOpen = false
    }
}

/**
 * What a tab held in the strip and let go there offers, over its chip: to pin or unpin it, and to close it, which a
 * pinned tab's chip has no control for. It closes should the tab do so by itself; [isThere] says whether it is open.
 */
@Composable
internal fun StripTabMenu(
    state: StripTabMenuState,
    onPin: (tabId: String, pin: Boolean) -> Unit,
    onClose: (tabId: String) -> Unit,
    isThere: (tabId: String) -> Boolean,
    modifier: Modifier = Modifier,
) {
    val tab = state.tab ?: return
    val isGone = !isThere(tab.id)
    LaunchedEffect(isGone) { if (isGone) state.dismiss() }

    fun closing(action: () -> Unit) =
        {
            state.dismiss()
            action()
        }
    Box(modifier.placedAt { state.chip }) {
        LibraryMenu(
            open = state.isOpen,
            items =
                listOf(
                    MenuItem(
                        label = stringResource(if (tab.isPinned) R.string.tab_unpin else R.string.tab_pin),
                        icon = if (tab.isPinned) FetchIcons.UnpinTab else FetchIcons.PinTab,
                        onClick = closing { onPin(tab.id, !tab.isPinned) },
                        tag = STRIP_MENU_PIN_TAG,
                    ),
                    MenuItem(
                        label = stringResource(R.string.menu_close_tab),
                        icon = FetchIcons.Close,
                        onClick = closing { onClose(tab.id) },
                        tag = STRIP_MENU_CLOSE_TAG,
                    ),
                ),
            onDismiss = state::dismiss,
            gap = FetchTheme.spacing.sm,
            centered = true,
        )
    }
}

const val STRIP_MENU_PIN_TAG = "strip_menu_pin"
const val STRIP_MENU_CLOSE_TAG = "strip_menu_close"
