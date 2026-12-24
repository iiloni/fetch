package org.iloni.fetch.ui.browser

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import org.iloni.fetch.R
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.browser.BrowserTabsState
import org.iloni.fetch.core.data.settings.BarAction
import org.iloni.fetch.core.data.settings.BarGestures
import org.iloni.fetch.core.data.settings.BarShortcut
import org.iloni.fetch.core.data.settings.SideSwipe
import org.iloni.fetch.core.data.settings.SwipeUp
import org.iloni.fetch.core.data.settings.TabCountHold
import org.iloni.fetch.ui.actions.BrowserAction
import org.iloni.fetch.ui.bar.BarGestureActions
import org.iloni.fetch.ui.bar.GestureAction
import org.iloni.fetch.ui.bar.PillSwipeFollower
import org.iloni.fetch.ui.bar.SideSwipes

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
    /** From one row to two, or back, while the bar showing is one that has them. */
    val rows: GestureAction?,
    val onCopyAddress: () -> Unit,
    /** Move with a swipe between tabs, and with one through the history. */
    val tabFollower: PillSwipeFollower,
    val historyFollower: PillSwipeFollower,
)

/**
 * The user's [gestures] as they are for the tab on screen (spec: Gestures), on the [unfolded] bar or the phone's. The shortcuts on the address, the menu button and the
 * mini-pill do what the menu's rows of the same name do ([actions]), and like them nothing where there is no page.
 */
@Composable
internal fun barGestureActions(
    gestures: BarGestures,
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
        upHold = swipeUp(gestures.swipeUpHold(unfolded), tabs, hooks),
        holdTabCount = tabCountHold(gestures.holdTabCount, tabs, controller, hooks),
        holdAddress = barShortcut(gestures.holdAddress, actions, controller, hooks),
        doubleTapAddress = barShortcut(gestures.doubleTapAddress, actions, controller, hooks),
        holdMenu = barShortcut(gestures.holdMenu, actions, controller, hooks),
        holdMiniPill =
            when (val shortcut = gestures.holdMiniPill.shortcut) {
                // Needs no page, as a tap on the full bar's address does not.
                null -> GestureAction(stringResource(R.string.bar_edit_address), hooks.onEditAddress)

                else -> barShortcut(shortcut, actions, controller, hooks)
            },
    )

@Composable
private fun swipeUp(
    choice: SwipeUp,
    tabs: BrowserTabsState,
    hooks: GestureHooks,
): GestureAction? =
    when (choice) {
        // Assistive technology has these two on the bar already.
        SwipeUp.TabSwitcher -> GestureAction(label = null, hooks.onTabs)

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
): GestureAction =
    when (hold) {
        TabCountHold.NewTab -> {
            GestureAction(newTabLabel(tabs.isPrivate)) { hooks.onNewTab(tabs.isPrivate) }
        }

        TabCountHold.NewPrivateTab -> {
            GestureAction(newTabLabel(isPrivate = true)) { hooks.onNewTab(true) }
        }

        // As the menu's row and the strip's control do: there is no undo outside the switcher.
        TabCountHold.CloseTab -> {
            GestureAction(stringResource(R.string.menu_close_tab)) { tabs.activeTabId?.let { controller.closeTab(it) } }
        }

        TabCountHold.SwitchMode -> {
            val toPrivate = !tabs.isPrivate
            GestureAction(
                stringResource(if (toPrivate) R.string.gesture_show_private else R.string.gesture_show_regular),
            ) {
                // The first private tab opens as every new tab does, with the address ready.
                if (toPrivate && tabs.privateTabs.isEmpty()) {
                    hooks.onNewTab(true)
                } else {
                    controller.switchPrivateMode(toPrivate)
                }
            }
        }
    }

@Composable
private fun barShortcut(
    shortcut: BarShortcut,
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
    }
}

@Composable
private fun newTabLabel(isPrivate: Boolean): String =
    stringResource(if (isPrivate) R.string.menu_new_private_tab else R.string.menu_new_tab)

private fun (() -> Unit)?.named(label: String): GestureAction? = this?.let { GestureAction(label, it) }
