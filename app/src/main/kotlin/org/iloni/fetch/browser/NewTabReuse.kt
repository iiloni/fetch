package org.iloni.fetch.browser

// Asking for a new tab shows the new tab page that is already open, if there is one (spec: New tab
// page). State transitions, pure.

/**
 * The tab to show when a new regular or private one is asked for, among those that are still
 * [unused][isUnused]: the one on screen, else the last that stands by itself. One the user has put in
 * a group or beside another tab in split view stays there: taking it out could end the group or the
 * pair, and showing it in place would bring back more than a new tab. So does one that floats, and a pinned one. Null when a tab
 * has to open.
 */
internal fun BrowserTabsState.newTabToReuse(
    isPrivate: Boolean,
    isUnused: (TabModel) -> Boolean,
): TabModel? {
    val onScreen = listOfNotNull(stageTab, pairedTab).filter { it.isPrivate == isPrivate }
    val pair = splitOf(isPrivate)
    return onScreen.firstOrNull(isUnused)
        ?: stageTabsOf(isPrivate).lastOrNull {
            it.groupId == null && !it.isPinned && pair?.contains(it.id) != true && isUnused(it)
        }
}

/**
 * [tab] shown as if it had just opened: at the end, unless it is on screen already, and with nowhere
 * to go back to, as whatever opened it back then has nothing to do with it now.
 */
internal fun BrowserTabsState.reusing(tab: TabModel): BrowserTabsState {
    val fresh = tab.copy(parentId = null, openedByApp = false, link = null)
    val list = tabsOf(tab.isPrivate)
    val tabs =
        if (isOnScreen(tab.id)) {
            list.map { if (it.id == tab.id) fresh else it }
        } else {
            list.filterNot { it.id == tab.id } + fresh
        }
    return withTabs(tab.isPrivate, tabs).showing(fresh)
}
