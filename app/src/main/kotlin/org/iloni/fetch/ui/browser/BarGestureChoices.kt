package org.iloni.fetch.ui.browser

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import org.iloni.fetch.R
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.browser.BrowserTabsState
import org.iloni.fetch.core.data.settings.BarAction
import org.iloni.fetch.core.data.settings.BarButtons
import org.iloni.fetch.core.data.settings.BarGestures
import org.iloni.fetch.core.data.settings.BarShortcut
import org.iloni.fetch.core.data.settings.ButtonHold
import org.iloni.fetch.core.data.settings.MenuHold
import org.iloni.fetch.core.data.settings.SideSwipe
import org.iloni.fetch.core.data.settings.SwipeDown
import org.iloni.fetch.core.data.settings.SwipeUp
import org.iloni.fetch.core.data.settings.TabCountHold
import org.iloni.fetch.core.engine.HistoryDirection
import org.iloni.fetch.ui.actions.BrowserAction
import org.iloni.fetch.ui.actions.label
import org.iloni.fetch.ui.bar.BarGestureActions
import org.iloni.fetch.ui.bar.GestureAction
import org.iloni.fetch.ui.bar.PillSwipeFollower
import org.iloni.fetch.ui.bar.SideSwipes
import org.iloni.fetch.ui.bar.SwipeUpFollower
import org.iloni.fetch.ui.settings.SettingsPage

/** What the bar's gestures do beyond the controller's own calls. */
internal class GestureHooks(
    /** Back in the tab, while there is anywhere to go. */
    val onBack: (() -> Unit)?,
    val onForward: (() -> Unit)?,
    /** Shows the tab before the active one, and the one after it, while there is one. */
    val onPreviousTab: (() -> Unit)?,
    val onNextTab: (() -> Unit)?,
    val onTabs: () -> Unit,
    val onNewTab: (isPrivate: Boolean) -> Unit,
    val onEditAddress: () -> Unit,
    /** From one row to two, or back, unless the window has no room for two. */
    val rows: GestureAction?,
    /** Puts the bar away, while there is a page it is in the way of. */
    val onCollapse: (() -> Unit)?,
    val onCopyAddress: () -> Unit,
    /** Past the cache, while there is a page: one still on its way to a blank tab would be lost to it. */
    val onHardReload: (() -> Unit)?,
    /** Opens a sheet for a hold, which has given its haptic, with the keyboard up for a [search] if asked. */
    val onOpenSheet: (sheet: LibrarySheet, search: Boolean) -> Unit,
    /** Bookmarks the page, while there is one that is not bookmarked. */
    val onBookmark: (() -> Unit)?,
    val onOpenDownloadsFolder: () -> Unit,
    /** Opens the tab's pages that Back or Forward leads to, while there are any. */
    val tabHistory: (HistoryDirection) -> GestureAction?,
    /** Dark web pages, on or off, while the app is dark. */
    val darkPages: GestureAction?,
    val onOpenSettings: ((SettingsPage) -> Unit)?,
    /** Move with a swipe between tabs, and with one through the history. */
    val tabFollower: PillSwipeFollower,
    val historyFollower: PillSwipeFollower,
    /** Takes the page into the tab switcher with a swipe up. */
    val upFollower: SwipeUpFollower,
)

/**
 * The user's [gestures] as they are for the tab on screen (spec: Gestures), on the [unfolded] bar or the phone's. The shortcuts on the address, the menu button and the
 * mini-pill do what the menu's rows of the same name do ([actions]), and like them nothing where there is no page
 * to do it to. New tab is in the mode showing.
 */
@Composable
internal fun barGestureActions(
    gestures: BarGestures,
    /** The user's buttons on the bar showing. */
    buttons: BarButtons,
    unfolded: Boolean,
    tabs: BrowserTabsState,
    actions: Map<BarAction, BrowserAction>,
    controller: BrowserController,
    hooks: GestureHooks,
): BarGestureActions =
    BarGestureActions(
        side =
            when (gestures.sideSwipe) {
                SideSwipe.Tabs -> {
                    SideSwipes(
                        previous = hooks.onPreviousTab.named(stringResource(R.string.bar_previous_tab)),
                        next = hooks.onNextTab.named(stringResource(R.string.bar_next_tab)),
                        follower = hooks.tabFollower,
                    )
                }

                SideSwipe.History -> {
                    SideSwipes(
                        previous = hooks.onBack.named(stringResource(R.string.bar_back)),
                        next = hooks.onForward.named(stringResource(R.string.bar_forward)),
                        follower = hooks.historyFollower,
                    )
                }

                SideSwipe.Off -> {
                    null
                }
            },
        up = swipeUp(gestures.swipeUp(unfolded), tabs, hooks),
        upFollower = hooks.upFollower.takeIf { gestures.swipeUp(unfolded) == SwipeUp.DragToTabs },
        upHold = swipeUp(gestures.swipeUpHold(unfolded), tabs, hooks),
        down =
            when (gestures.swipeDown) {
                SwipeDown.CollapseBar -> hooks.onCollapse.named(stringResource(R.string.gesture_collapse_bar))
                SwipeDown.Off -> null
            },
        holdTabCount = tabCountHold(gestures.holdTabCount, tabs, controller, hooks),
        holdAddress = barShortcut(gestures.holdAddress, tabs, actions, controller, hooks),
        doubleTapAddress = barShortcut(gestures.doubleTapAddress, tabs, actions, controller, hooks),
        holdMenu =
            when (val hold = gestures.holdMenu) {
                MenuHold.ToggleRows -> hooks.rows
                else -> hold.shortcut?.let { barShortcut(it, tabs, actions, controller, hooks) }
            },
        holdMiniPill =
            when (val shortcut = gestures.holdMiniPill.shortcut) {
                // Needs no page, as a tap on the full bar's address does not.
                null -> GestureAction(stringResource(R.string.bar_edit_address), hooks.onEditAddress)

                else -> barShortcut(shortcut, tabs, actions, controller, hooks)
            },
        holdButtons =
            buildMap {
                for (button in buttons.all) {
                    val hold = gestures.buttonHold(button)
                    if (hold != ButtonHold.Off) put(button, buttonHold(button, hold, tabs, actions, controller, hooks))
                }
            },
    )

@Composable
private fun swipeUp(
    choice: SwipeUp,
    tabs: BrowserTabsState,
    hooks: GestureHooks,
): GestureAction? =
    when (choice) {
        // Assistive technology has these on the bar already. Where the page cannot follow, letting go opens the tabs.
        SwipeUp.TabSwitcher, SwipeUp.DragToTabs -> GestureAction(label = null, hooks.onTabs)

        SwipeUp.EditAddress -> GestureAction(label = null, hooks.onEditAddress)

        SwipeUp.NewTab -> GestureAction(newTabLabel(tabs.isPrivate)) { hooks.onNewTab(tabs.isPrivate) }

        SwipeUp.ToggleRows -> hooks.rows

        SwipeUp.Off -> null
    }

@Composable
private fun tabCountHold(
    hold: TabCountHold,
    tabs: BrowserTabsState,
    controller: BrowserController,
    hooks: GestureHooks,
): GestureAction? =
    when (hold) {
        TabCountHold.NewTab -> {
            GestureAction(newTabLabel(tabs.isPrivate)) { hooks.onNewTab(tabs.isPrivate) }
        }

        TabCountHold.NewPrivateTab -> {
            GestureAction(newTabLabel(isPrivate = true)) { hooks.onNewTab(true) }
        }

        // As the menu's row and the strip's control do, which can be taken back the same way.
        TabCountHold.CloseTab -> {
            GestureAction(stringResource(R.string.menu_close_tab)) { tabs.activeTabId?.let { controller.closeTab(it) } }
        }

        TabCountHold.SwitchMode -> {
            switchMode(tabs, controller, hooks)
        }

        TabCountHold.Off -> {
            null
        }
    }

@Composable
private fun switchMode(
    tabs: BrowserTabsState,
    controller: BrowserController,
    hooks: GestureHooks,
): GestureAction {
    val toPrivate = !tabs.isPrivate
    return GestureAction(
        stringResource(if (toPrivate) R.string.gesture_show_private else R.string.gesture_show_regular),
        onPerform = {
            // The first private tab opens as every new tab does, with the address ready.
            if (toPrivate && tabs.privateTabs.isEmpty()) {
                hooks.onNewTab(true)
            } else {
                controller.switchPrivateMode(toPrivate)
            }
        },
    )
}

/** What holding [button] does now, or null while it has nothing to act on. */
@Composable
private fun buttonHold(
    button: BarAction,
    hold: ButtonHold,
    tabs: BrowserTabsState,
    actions: Map<BarAction, BrowserAction>,
    controller: BrowserController,
    hooks: GestureHooks,
): GestureAction? {
    val label = stringResource(hold.label)

    fun sheet(
        sheet: LibrarySheet,
        search: Boolean = false,
    ) = GestureAction(label, { hooks.onOpenSheet(sheet, search) })

    fun settings(page: SettingsPage) = hooks.onOpenSettings?.let { open -> GestureAction(label, { open(page) }) }

    fun onPage(needs: BarAction) = actions[needs]?.enabled == true
    return when (hold) {
        ButtonHold.Off -> {
            null
        }

        // Also while the page loads and a tap stops it: always that, as holding the address is.
        ButtonHold.HardReload -> {
            hooks.onHardReload?.let { GestureAction(label, done = label, onPerform = it) }
        }

        ButtonHold.CopyAddress -> {
            GestureAction(label, hooks.onCopyAddress).takeIf { onPage(BarAction.Share) }
        }

        ButtonHold.BookmarkPage -> {
            val done = stringResource(R.string.hold_bookmarked)
            hooks.onBookmark?.let { GestureAction(label, done, it) }
        }

        ButtonHold.Bookmarks -> {
            sheet(LibrarySheet.Bookmarks)
        }

        ButtonHold.SearchBookmarks -> {
            sheet(LibrarySheet.Bookmarks, search = true)
        }

        ButtonHold.TabHistory -> {
            hooks.tabHistory(if (button == BarAction.Forward) HistoryDirection.Forward else HistoryDirection.Back)
        }

        ButtonHold.History -> {
            sheet(LibrarySheet.History)
        }

        ButtonHold.SearchHistory -> {
            sheet(LibrarySheet.History, search = true)
        }

        ButtonHold.NewTab -> {
            // Home stays in the mode showing, as a tap on it does. Beside New private tab it is the other kind.
            val isPrivate = button == BarAction.Home && tabs.isPrivate
            GestureAction(newTabLabel(isPrivate), { hooks.onNewTab(isPrivate) })
        }

        ButtonHold.NewPrivateTab -> {
            GestureAction(label, { hooks.onNewTab(true) })
        }

        ButtonHold.SwitchMode -> {
            switchMode(tabs, controller, hooks)
        }

        ButtonHold.TabSwitcher -> {
            GestureAction(label, hooks.onTabs)
        }

        ButtonHold.DownloadsFolder -> {
            GestureAction(label, hooks.onOpenDownloadsFolder)
        }

        ButtonHold.SiteSettings -> {
            sheet(LibrarySheet.Site).takeIf { onPage(BarAction.SiteSettings) }
        }

        ButtonHold.AllSites -> {
            settings(SettingsPage.Sites)
        }

        ButtonHold.DarkPages -> {
            hooks.darkPages
        }

        ButtonHold.CustomizeToolbar -> {
            settings(SettingsPage.ToolbarEditor)
        }
    }
}

@Composable
private fun barShortcut(
    shortcut: BarShortcut,
    tabs: BrowserTabsState,
    actions: Map<BarAction, BrowserAction>,
    controller: BrowserController,
    hooks: GestureHooks,
): GestureAction? {
    fun action(id: BarAction) = actions[id]?.takeIf { it.enabled }

    fun menuRow(id: BarAction) = action(id)?.let { GestureAction(it.label, it.onClick) }
    return when (shortcut) {
        BarShortcut.Off -> {
            null
        }

        // Needs no page: on a new tab page, which is used again, it readies the address.
        BarShortcut.NewTab -> {
            GestureAction(newTabLabel(tabs.isPrivate)) { hooks.onNewTab(tabs.isPrivate) }
        }

        // For the pages that can be shared: any other address is Fetch's own, or a whole file.
        BarShortcut.CopyAddress -> {
            action(BarAction.Share)?.let {
                GestureAction(stringResource(R.string.gesture_copy_address), hooks.onCopyAddress)
            }
        }

        // Always that. The menu's row turns into Stop as a page loads, which nothing would show here.
        BarShortcut.Reload -> {
            action(BarAction.Reload)?.let {
                GestureAction(stringResource(R.string.menu_reload)) { controller.reload() }
            }
        }

        BarShortcut.Bookmarks -> {
            menuRow(BarAction.Bookmarks)
        }

        BarShortcut.History -> {
            menuRow(BarAction.History)
        }

        BarShortcut.Share -> {
            menuRow(BarAction.Share)
        }

        BarShortcut.DesktopSite -> {
            menuRow(BarAction.DesktopSite)
        }

        BarShortcut.Home -> {
            menuRow(BarAction.Home)
        }
    }
}

@Composable
private fun newTabLabel(isPrivate: Boolean): String =
    stringResource(if (isPrivate) R.string.menu_new_private_tab else R.string.menu_new_tab)

private fun (() -> Unit)?.named(label: String): GestureAction? = this?.let { GestureAction(label, it) }
