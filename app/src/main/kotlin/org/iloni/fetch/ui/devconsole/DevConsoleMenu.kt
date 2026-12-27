package org.iloni.fetch.ui.devconsole

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import org.iloni.fetch.R
import org.iloni.fetch.ui.browser.MenuClosing
import org.iloni.fetch.ui.browser.MenuItem
import org.iloni.fetch.ui.icons.FetchIcons

/** Opens the dev console, has it back when it is parked, or closes it. Without a page there is nothing to open it for. */
@Composable
internal fun devConsoleMenuItem(
    state: DevConsoleState,
    menu: MenuClosing,
    hasPage: Boolean,
): MenuItem =
    MenuItem(
        label = stringResource(R.string.devconsole_title),
        icon = FetchIcons.Terminal,
        onClick = menu.closing(state::toggle),
        enabled = hasPage || state.isOpen,
        tag = MENU_DEV_CONSOLE_TAG,
        active = state.isOpen,
        tightLabel = stringResource(R.string.devconsole_tab_console),
    )

const val MENU_DEV_CONSOLE_TAG = "menu_dev_console"
