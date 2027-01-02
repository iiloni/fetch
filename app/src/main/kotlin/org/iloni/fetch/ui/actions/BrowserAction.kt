package org.iloni.fetch.ui.actions

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector
import org.iloni.fetch.R
import org.iloni.fetch.core.data.settings.BarAction
import org.iloni.fetch.core.data.settings.ButtonHold
import org.iloni.fetch.ui.icons.FetchIcons

/**
 * Something the browser can do, as it stands for the tab on screen. The bar's buttons and the
 * overflow menu both draw from these, so an action looks, reads and acts the same in either.
 */
@Immutable
data class BrowserAction(
    val id: BarAction,
    /** Its name, read out and shown where it is only an icon. It says what a tap does now: Stop, not Reload. */
    val label: String,
    val icon: ImageVector,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
    /** A switch's state; null for an action that is not one. */
    val checked: Boolean? = null,
    /** Drawn in the accent: a switch that is on, the star of a bookmarked page or the pin of a pinned one. */
    val active: Boolean = checked == true,
    /** For the menu's second line: where a switch's state comes from, or which tab would come back. */
    val detail: String? = null,
    /** Its [label] in a word or two, for where there is room for no more; null where the label is as short. */
    val shortLabel: String? = null,
    /** Shorter still, for a full row of the menu's icons on a narrow screen. */
    val tightLabel: String? = null,
    /** What is worth saying of a switch in as few words, where [detail] is too long; null while it is just off. */
    val state: String? = null,
)

/** An action's name apart from any tab, as it is offered for the bar. */
@get:StringRes
val BarAction.title: Int
    get() =
        when (this) {
            BarAction.Tabs -> R.string.action_tabs
            BarAction.Menu -> R.string.bar_menu
            BarAction.Back -> R.string.bar_back
            BarAction.Forward -> R.string.menu_forward
            BarAction.Reload -> R.string.menu_reload
            BarAction.Share -> R.string.menu_share
            BarAction.Bookmark -> R.string.action_bookmark
            BarAction.PinPage -> R.string.action_pin_page
            BarAction.HomeScreen -> R.string.action_home_screen
            BarAction.Home -> R.string.action_home
            BarAction.NewTab -> R.string.menu_new_tab
            BarAction.NewPrivateTab -> R.string.menu_new_private_tab
            BarAction.ReopenTab -> R.string.menu_reopen_tab
            BarAction.Bookmarks -> R.string.menu_bookmarks
            BarAction.History -> R.string.menu_history
            BarAction.Downloads -> R.string.menu_downloads
            BarAction.FindInPage -> R.string.menu_find
            BarAction.DesktopSite -> R.string.menu_desktop
            BarAction.DarkPage -> R.string.menu_dark_page
            BarAction.SplitView -> R.string.split_menu
            BarAction.FloatingWindow -> R.string.floating_window
            BarAction.Translate -> R.string.translate_page
            BarAction.AdBlocker -> R.string.ad_blocker_title
            BarAction.SiteSettings -> R.string.menu_site_settings
            BarAction.Settings -> R.string.menu_settings
        }

/** What holding a button does, as it is offered in Settings and to assistive technology. */
@get:StringRes
val ButtonHold.label: Int
    get() =
        when (this) {
            ButtonHold.Off -> R.string.settings_gesture_off
            ButtonHold.HardReload -> R.string.hold_hard_reload
            ButtonHold.CopyAddress -> R.string.gesture_copy_address
            ButtonHold.BookmarkPage -> R.string.menu_bookmark_add
            ButtonHold.Bookmarks -> R.string.menu_bookmarks
            ButtonHold.SearchBookmarks -> R.string.hold_search_bookmarks
            ButtonHold.History -> R.string.menu_history
            ButtonHold.SearchHistory -> R.string.hold_search_history
            ButtonHold.NewTab -> R.string.menu_new_tab
            ButtonHold.NewPrivateTab -> R.string.menu_new_private_tab
            ButtonHold.SwitchMode -> R.string.settings_hold_tab_count_mode
            ButtonHold.TabSwitcher -> R.string.bar_show_tabs
            ButtonHold.DownloadsFolder -> R.string.hold_downloads_folder
            ButtonHold.SiteSettings -> R.string.menu_site_settings
            ButtonHold.AllSites -> R.string.hold_all_sites
            ButtonHold.DarkPages -> R.string.settings_dark_pages
            ButtonHold.CustomizeToolbar -> R.string.settings_page_toolbar_editor
        }

/** An action's icon at rest. */
val BarAction.icon: ImageVector
    get() =
        when (this) {
            BarAction.Tabs -> FetchIcons.Tabs
            BarAction.Menu -> FetchIcons.More
            BarAction.Back -> FetchIcons.ArrowBack
            BarAction.Forward -> FetchIcons.ArrowForward
            BarAction.Reload -> FetchIcons.Refresh
            BarAction.Share -> FetchIcons.Share
            BarAction.Bookmark -> FetchIcons.Star
            BarAction.PinPage -> FetchIcons.Pin
            BarAction.HomeScreen -> FetchIcons.HomeScreen
            BarAction.Home -> FetchIcons.Home
            BarAction.NewTab -> FetchIcons.Plus
            BarAction.NewPrivateTab -> FetchIcons.Private
            BarAction.ReopenTab -> FetchIcons.Undo
            BarAction.Bookmarks -> FetchIcons.Bookmarks
            BarAction.History -> FetchIcons.History
            BarAction.Downloads -> FetchIcons.Download
            BarAction.FindInPage -> FetchIcons.Search
            BarAction.DesktopSite -> FetchIcons.Desktop
            BarAction.DarkPage -> FetchIcons.Moon
            BarAction.SplitView -> FetchIcons.SplitView
            BarAction.FloatingWindow -> FetchIcons.FloatingWindow
            BarAction.Translate -> FetchIcons.Translate
            BarAction.AdBlocker -> FetchIcons.Block
            BarAction.SiteSettings -> FetchIcons.Site
            BarAction.Settings -> FetchIcons.Settings
        }

/** Whether the icon points along the reading direction, and so turns around with it. */
val BarAction.isDirectional: Boolean get() = this == BarAction.Back || this == BarAction.Forward
