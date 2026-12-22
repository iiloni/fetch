package org.iloni.fetch.ui.actions

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector
import org.iloni.fetch.R
import org.iloni.fetch.core.data.settings.BarAction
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
    /** Drawn in the accent: a switch that is on, or the star of a bookmarked page. */
    val active: Boolean = checked == true,
    /** Where a switch's state comes from, for the menu's second line. */
    val detail: String? = null,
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
            BarAction.NewTab -> R.string.menu_new_tab
            BarAction.NewPrivateTab -> R.string.menu_new_private_tab
            BarAction.Bookmarks -> R.string.menu_bookmarks
            BarAction.History -> R.string.menu_history
            BarAction.Downloads -> R.string.menu_downloads
            BarAction.FindInPage -> R.string.menu_find
            BarAction.DesktopSite -> R.string.menu_desktop
            BarAction.DarkPage -> R.string.menu_dark_page
            BarAction.SiteSettings -> R.string.menu_site_settings
            BarAction.Settings -> R.string.menu_settings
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
            BarAction.NewTab -> FetchIcons.Plus
            BarAction.NewPrivateTab -> FetchIcons.Private
            BarAction.Bookmarks -> FetchIcons.Bookmarks
            BarAction.History -> FetchIcons.History
            BarAction.Downloads -> FetchIcons.Download
            BarAction.FindInPage -> FetchIcons.Search
            BarAction.DesktopSite -> FetchIcons.Desktop
            BarAction.DarkPage -> FetchIcons.Moon
            BarAction.SiteSettings -> FetchIcons.Site
            BarAction.Settings -> FetchIcons.Settings
        }

/** Whether the icon points along the reading direction, and so turns around with it. */
val BarAction.isDirectional: Boolean get() = this == BarAction.Back || this == BarAction.Forward
