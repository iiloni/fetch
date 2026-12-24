package org.iloni.fetch.ui.browser

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import org.iloni.fetch.R
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.browser.BrowserTabsState
import org.iloni.fetch.browser.DarkSiteState
import org.iloni.fetch.browser.DesktopSiteState
import org.iloni.fetch.core.data.bookmarks.BookmarkRepository
import org.iloni.fetch.core.data.settings.BarAction
import org.iloni.fetch.core.data.shortcuts.ShortcutRepository
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.EngineSessionState
import org.iloni.fetch.core.engine.LinkKind
import org.iloni.fetch.ui.actions.BrowserAction
import org.iloni.fetch.ui.actions.icon
import org.iloni.fetch.ui.actions.title
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.library.isPinned
import org.iloni.fetch.ui.library.rememberLibraryWriter
import org.iloni.fetch.ui.library.toggle
import org.iloni.fetch.ui.settings.SettingsPage

/** What the browser's actions do beyond the controller's own calls. A null hook leaves its action out. */
internal class ActionHooks(
    /** Back in the tab, while there is anywhere to go. */
    val onBack: (() -> Unit)?,
    val onTabs: () -> Unit,
    val onNewTab: (isPrivate: Boolean) -> Unit,
    val onReopenTab: () -> Unit,
    val onShare: () -> Unit,
    val onToggleBookmark: () -> Unit,
    val onTogglePin: () -> Unit,
    val onOpenSheet: (LibrarySheet) -> Unit,
    val onFind: () -> Unit,
    val onOpenDownloads: (() -> Unit)?,
    val onOpenSettings: ((SettingsPage) -> Unit)?,
)

/** Whether the open page is something the user made it, such as bookmarked, and changing that. */
@Stable
internal class PageToggle(
    val isOn: Boolean,
    /** Turns it on and does no more, without a haptic of its own; null while it is on, or may be. */
    val add: (() -> Unit)? = null,
    val toggle: () -> Unit,
)

/** The bookmark of the page at [url], followed while [watched]. */
@Composable
internal fun rememberBookmarkToggle(
    bookmarks: BookmarkRepository,
    url: String,
    title: String,
    watched: Boolean,
): PageToggle =
    rememberPageToggle(
        source = bookmarks,
        url = url,
        watched = watched,
        isOn = { bookmarks.isBookmarked(url) },
        change = { from -> bookmarks.toggle(url, title, from) },
    )

/** The new tab page's shortcut to the page at [url], followed while [watched]. */
@Composable
internal fun rememberPinToggle(
    shortcuts: ShortcutRepository,
    url: String,
    title: String,
    watched: Boolean,
): PageToggle =
    rememberPageToggle(
        source = shortcuts,
        url = url,
        watched = watched,
        isOn = { shortcuts.isPinned(url) },
        change = { from -> shortcuts.toggle(url, title, from) },
    )

/**
 * What the repository [source] has of the page at [url] ([isOn]), followed while [watched], and its [change].
 * What a tap asked for shows at once, until the repository has it; another tap meanwhile is ignored rather
 * than writing twice.
 */
@Composable
private fun rememberPageToggle(
    source: Any,
    url: String,
    watched: Boolean,
    isOn: () -> Flow<Boolean>,
    change: suspend (from: Boolean) -> Unit,
): PageToggle {
    val haptics = FetchTheme.haptics
    // With its address, as the last page's answer is still here when the page changes.
    val answer by remember(source, url, watched) {
        if (watched) isOn().map { url to it } else flowOf(null)
    }.collectAsStateWithLifecycle(initialValue = null)
    // Null until the repository answers, so a tap never acts on a guess.
    val stored = answer?.takeIf { it.first == url }?.second
    var requested by remember(url) { mutableStateOf<Boolean?>(null) }
    var writing by remember(url) { mutableStateOf(false) }
    LaunchedEffect(stored, watched, writing) {
        // Unwatched, the answer to a finished write never comes, and what is stored can change meanwhile.
        if (requested == stored || (!watched && !writing)) requested = null
    }
    val write = rememberLibraryWriter()

    fun request(from: Boolean) {
        requested = !from
        writing = true
        write {
            try {
                change(from)
            } catch (error: Exception) {
                // Back to what is stored; the writer logs the failure.
                requested = null
                throw error
            } finally {
                writing = false
            }
        }
    }

    // Asked for as it is by then: a second tap can come before this is composed again.
    fun known(): Boolean? = stored.takeIf { requested == null }
    return PageToggle(
        isOn = requested ?: stored ?: false,
        add = { if (known() == false) request(from = false) }.takeIf { known() == false },
    ) {
        known()?.let {
            haptics.confirm()
            request(from = it)
        }
    }
}

/** Every action there is for the tab on screen, whose page is [page] (spec: The bar, Buttons on the bar). */
@Composable
internal fun pageActions(
    page: EngineSessionState,
    hasSession: Boolean,
    bookmarked: Boolean,
    pinned: Boolean,
    desktopSite: DesktopSiteState,
    darkSite: DarkSiteState,
    /** The title of the closed tab that can come back, if any. */
    reopenable: String?,
    controller: BrowserController,
    hooks: ActionHooks,
): Map<BarAction, BrowserAction> {
    val hasPage = hasSession && !page.isBlank
    val onWeb = !page.isBlank && LinkKind.of(page.url) == LinkKind.Web

    @Composable
    fun action(
        id: BarAction,
        onClick: () -> Unit,
        enabled: Boolean = true,
        checked: Boolean? = null,
        detail: String? = null,
    ) = BrowserAction(id, stringResource(id.title), id.icon, onClick, enabled, checked, detail = detail)

    return listOfNotNull(
        // On the bar it is the count, and says so there.
        action(BarAction.Tabs, onClick = hooks.onTabs).copy(label = stringResource(R.string.bar_show_tabs)),
        action(BarAction.Back, onClick = { hooks.onBack?.invoke() }, enabled = hooks.onBack != null),
        action(BarAction.Forward, onClick = controller::goForward, enabled = page.canGoForward),
        if (page.isLoading) {
            action(BarAction.Reload, onClick = controller::stop)
                .copy(label = stringResource(R.string.menu_stop), icon = FetchIcons.Close)
        } else {
            action(BarAction.Reload, onClick = { controller.reload() }, enabled = !page.isBlank)
        },
        action(BarAction.Share, onClick = hooks.onShare, enabled = onWeb),
        action(BarAction.Bookmark, onClick = hooks.onToggleBookmark, enabled = onWeb).copy(
            label = stringResource(if (bookmarked) R.string.menu_bookmark_remove else R.string.menu_bookmark_add),
            icon = if (bookmarked) FetchIcons.StarFilled else FetchIcons.Star,
            active = bookmarked,
        ),
        action(BarAction.PinPage, onClick = hooks.onTogglePin, enabled = onWeb).copy(
            label = stringResource(if (pinned) R.string.menu_unpin_page else R.string.menu_pin_page),
            icon = if (pinned) FetchIcons.PinFilled else FetchIcons.Pin,
            active = pinned,
        ),
        action(BarAction.NewTab, onClick = { hooks.onNewTab(false) }),
        action(BarAction.NewPrivateTab, onClick = { hooks.onNewTab(true) }),
        action(
            BarAction.ReopenTab,
            onClick = hooks.onReopenTab,
            enabled = reopenable != null,
            detail = reopenable?.ifBlank { null },
        ),
        action(BarAction.Bookmarks, onClick = { hooks.onOpenSheet(LibrarySheet.Bookmarks) }),
        action(BarAction.History, onClick = { hooks.onOpenSheet(LibrarySheet.History) }),
        hooks.onOpenDownloads?.let { action(BarAction.Downloads, onClick = it) },
        action(BarAction.FindInPage, onClick = hooks.onFind, enabled = hasPage),
        action(
            BarAction.DesktopSite,
            onClick = controller::toggleDesktopMode,
            enabled = hasPage,
            checked = page.desktopMode,
            detail =
                when {
                    !hasPage || desktopSite.origin == null -> null
                    desktopSite.isOverridden -> stringResource(R.string.menu_desktop_overridden)
                    else -> stringResource(R.string.menu_desktop_automatic)
                },
        ),
        action(
            BarAction.DarkPage,
            onClick = controller::toggleDarkPage,
            enabled = hasPage && darkSite.origin != null && !darkSite.isPaused,
            checked = darkSite.isDarkened,
            detail =
                when {
                    !hasPage || darkSite.origin == null -> null
                    darkSite.isPaused -> stringResource(R.string.menu_dark_page_paused)
                    darkSite.isOverridden -> stringResource(R.string.menu_dark_page_overridden)
                    else -> stringResource(R.string.menu_dark_page_automatic)
                },
        ),
        action(
            BarAction.SiteSettings,
            onClick = { hooks.onOpenSheet(LibrarySheet.Site) },
            enabled = hasPage && desktopSite.origin != null,
        ),
        hooks.onOpenSettings?.let { open -> action(BarAction.Settings, onClick = { open(SettingsPage.First) }) },
    ).associateBy { it.id }
}

/**
 * The menu being open, for its rows: each closes it first, and acts only once, since a second tap can
 * arrive before the menu has drawn itself closed.
 */
internal class MenuClosing(
    private val isOpen: () -> Boolean,
    private val onClose: () -> Unit,
) {
    fun closing(run: () -> Unit): () -> Unit =
        whileOpen {
            onClose()
            run()
        }

    fun whileOpen(run: () -> Unit): () -> Unit = { if (isOpen()) run() }
}

/** The icon row along the top of the menu, about the open page; empty where there is none ([hasPageActions]). */
internal fun menuActions(
    actions: Map<BarAction, BrowserAction>,
    menu: MenuClosing,
): List<MenuAction> {
    if (!hasPageActions(actions)) return emptyList()
    return MENU_ICONS.mapNotNull { actions[it] }.map { action ->
        MenuAction(
            label = action.label,
            icon = action.icon,
            // The star stays open, so the change shows on it.
            onClick =
                if (action.id == BarAction.Bookmark) {
                    menu.whileOpen(action.onClick)
                } else {
                    menu.closing(action.onClick)
                },
            enabled = action.enabled,
            active = action.active,
            tag = MENU_TAGS[action.id],
        )
    }
}

/**
 * The rest of the menu, grouped by what it acts on: the page and its site, the library, the tabs, then
 * Fetch itself. The menu stands on the bar, so a group's place depends only on what is below it: what
 * comes and goes is above what stays. An action is here whether or not it has a button on the bar, which
 * changes with the window and with what goes on beside the page, so nothing moves for that.
 *
 * On a new tab page there is no page to act on, and its group is left out. The tab switcher is among
 * the tabs only where it [listsTabs]: a visible way there, should the bar have no tab count.
 */
@Composable
internal fun menuGroups(
    actions: Map<BarAction, BrowserAction>,
    listsTabs: Boolean,
    tabs: BrowserTabsState,
    controller: BrowserController,
    menu: MenuClosing,
): List<MenuGroup> {
    fun items(vararg ids: BarAction): List<MenuItem> =
        ids.mapNotNull { actions[it] }.map { action ->
            MenuItem(
                label = action.label,
                icon = action.icon,
                onClick = menu.closing(action.onClick),
                enabled = action.enabled,
                checked = action.checked,
                tag = MENU_TAGS[action.id],
                detail = action.detail,
            )
        }

    val privateTab = stringResource(R.string.menu_new_private_tab_short)
    val closeTab =
        MenuItem(
            label = stringResource(R.string.menu_close_tab),
            icon = FetchIcons.Close,
            onClick = menu.closing { tabs.activeTabId?.let { controller.closeTab(it) } },
            enabled = tabs.activeTab != null,
            tag = MENU_CLOSE_TAB_TAG,
        )
    // Private tabs never come back, so in private browsing the place is free for ending it.
    val afterTabs =
        if (tabs.isPrivate) {
            listOf(
                MenuItem(
                    label = stringResource(R.string.menu_close_private_tabs),
                    icon = FetchIcons.CloseAll,
                    onClick = menu.closing(controller::closeAllPrivateTabs),
                    tag = MENU_CLOSE_PRIVATE_TABS_TAG,
                ),
            )
        } else {
            items(BarAction.ReopenTab)
        }
    return listOfNotNull(
        MenuGroup(
            MenuBlock.Rows(items(BarAction.FindInPage, BarAction.PinPage)),
            MenuBlock.Tiles(items(BarAction.DesktopSite, BarAction.DarkPage, BarAction.SiteSettings)),
        ).takeIf { hasPageActions(actions) },
        MenuGroup(MenuBlock.Tiles(items(BarAction.Bookmarks, BarAction.History, BarAction.Downloads))),
        MenuGroup(
            MenuBlock.Rows(if (listsTabs) items(BarAction.Tabs) else emptyList()),
            MenuBlock.Tiles(
                items(BarAction.NewTab) +
                    items(BarAction.NewPrivateTab).map { it.copy(shortLabel = privateTab) } +
                    closeTab,
            ),
            MenuBlock.Rows(afterTabs),
        ),
        items(BarAction.Settings).takeIf { it.isNotEmpty() }?.let { MenuGroup(MenuBlock.Rows(it)) },
    )
}

/** Whether any of the menu's page actions has something to act on, as on a page and not on a new tab page. */
private fun hasPageActions(actions: Map<BarAction, BrowserAction>): Boolean =
    PAGE_ACTIONS.any { actions[it]?.enabled == true }

private val MENU_ICONS = listOf(BarAction.Forward, BarAction.Reload, BarAction.Share, BarAction.Bookmark)

private val PAGE_ACTIONS =
    MENU_ICONS +
        listOf(
            BarAction.FindInPage,
            BarAction.PinPage,
            BarAction.DesktopSite,
            BarAction.DarkPage,
            BarAction.SiteSettings,
        )

private val MENU_TAGS =
    mapOf(
        BarAction.Forward to MENU_FORWARD_TAG,
        BarAction.Reload to MENU_RELOAD_TAG,
        BarAction.Share to MENU_SHARE_TAG,
        BarAction.Bookmark to MENU_BOOKMARK_TAG,
        BarAction.Tabs to MENU_TABS_TAG,
        BarAction.NewTab to MENU_NEW_TAB_TAG,
        BarAction.NewPrivateTab to MENU_NEW_PRIVATE_TAB_TAG,
        BarAction.ReopenTab to MENU_REOPEN_TAB_TAG,
        BarAction.Bookmarks to MENU_BOOKMARKS_TAG,
        BarAction.History to MENU_HISTORY_TAG,
        BarAction.Downloads to MENU_DOWNLOADS_TAG,
        BarAction.PinPage to MENU_PIN_PAGE_TAG,
        BarAction.FindInPage to MENU_FIND_TAG,
        BarAction.DesktopSite to MENU_DESKTOP_TAG,
        BarAction.DarkPage to MENU_DARK_PAGE_TAG,
        BarAction.SiteSettings to MENU_SITE_TAG,
        BarAction.Settings to MENU_SETTINGS_TAG,
    )
