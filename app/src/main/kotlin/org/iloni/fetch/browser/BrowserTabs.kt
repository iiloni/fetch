package org.iloni.fetch.browser

import org.iloni.fetch.core.engine.EngineSessionState
import org.iloni.fetch.core.engine.ExternalLink

/** Regular tabs, or the separate set of private ones (spec: Engine and privacy). */
enum class BrowsingMode { Normal, Private }

/**
 * One tab as the browser keeps it, whether or not its engine session is open: a restored tab
 * opens its session only when it is first shown.
 */
data class TabModel(
    /** Stable for the tab's lifetime, and the key of its saved form. */
    val id: String,
    val isPrivate: Boolean,
    /** The page's address as last known, from its session or saved state; empty for a new tab. */
    val url: String = "",
    val title: String = "",
    /** The tab whose link opened this one: back from its first page returns there. */
    val parentId: String? = null,
    /** Another app sent its link: back from its first page closes it and returns to that app. */
    val openedByApp: Boolean = false,
    /** The [TabGroup] it is in, if any. */
    val groupId: String? = null,
    /**
     * The link its address came from, or null when that is the user's own: typed, theirs to begin with or sent by
     * another app. It says how the site is asked for it while the engine has no state of the tab.
     */
    val link: LinkSource? = null,
    /** Its page took the place of another, still at hand, which back from its first page returns to. */
    val hasPageBefore: Boolean = false,
    /** The user pinned it: it stands before the others of its set and is not closed along with them. */
    val isPinned: Boolean = false,
) {
    /** Nothing loaded yet: the new tab page. */
    val isBlank: Boolean get() = url.isEmpty() || url == EngineSessionState.ABOUT_BLANK
}

/**
 * Every open tab: regular tabs in strip order, private tabs in theirs, the active tab of
 * each set, and which set is showing. Only regular tabs are ever saved.
 */
data class BrowserTabsState(
    val normalTabs: List<TabModel> = emptyList(),
    val privateTabs: List<TabModel> = emptyList(),
    val activeNormalTabId: String? = null,
    val activePrivateTabId: String? = null,
    val mode: BrowsingMode = BrowsingMode.Normal,
    /** Saved tabs have been read back; until then only tabs opened meanwhile are here. */
    val isRestored: Boolean = false,
    /** The tabs paired in split view, one pair to a set at most. Never saved. */
    val normalSplit: SplitPair? = null,
    val privateSplit: SplitPair? = null,
    /** The window has room for two panes. Without it a pair waits: only its focused tab is on screen. */
    val hasRoomForTwo: Boolean = true,
    /** The groups of each set, in no particular order; every one has a tab. Private ones are never saved. */
    val normalGroups: List<TabGroup> = emptyList(),
    val privateGroups: List<TabGroup> = emptyList(),
    /** The tab of each set whose page stands in a window over the others, one at most. Never saved. */
    val normalFloating: FloatingTab? = null,
    val privateFloating: FloatingTab? = null,
    /** The window has room for a floating tab over the stage. Without it one that is out waits as if parked. */
    val hasRoomToFloat: Boolean = true,
) {
    val isPrivate: Boolean get() = mode == BrowsingMode.Private

    /** The tabs of the set that is showing. */
    val tabs: List<TabModel> get() = if (isPrivate) privateTabs else normalTabs

    /** The groups of the set that is showing. */
    val groups: List<TabGroup> get() = groupsOf(isPrivate)

    /**
     * The tab on the stage, the page under the bar and under a floating one: the focused pane in split view, or
     * the pane that had the focus last.
     */
    val stageTabId: String? get() = stageOf(isPrivate)

    val stageTab: TabModel? get() = stageTabId?.let(::find)

    /** The floating tab of the set that is showing, its window out or parked. */
    val floating: FloatingTab? get() = floatingOf(isPrivate)

    /** The same while its page is on screen. */
    val floatingOut: FloatingTab? get() = floating?.takeIf { hasRoomToFloat && !it.isParked }

    /** The tab that the bar and everything else acts on: that of the page touched last. */
    val activeTabId: String? get() = floatingOut?.takeIf { it.hasFocus }?.tabId ?: stageTabId

    val activeTab: TabModel? get() = activeTabId?.let(::find)

    /**
     * The split view on screen: the showing set's pair while the stage's tab, the focused pane, is one
     * of the two and there is room for both. Another tab shows alone, and the pair is back with either
     * of its tabs.
     */
    val split: SplitPair?
        get() = splitOf(isPrivate)?.takeIf { pair -> hasRoomForTwo && stageTabId?.let { it in pair } == true }

    /** The tab in the other pane, beside the stage's. */
    val pairedTab: TabModel? get() = split?.let { pair -> stageTabId?.let(pair::other) }?.let(::find)

    /** Whether [id]'s page is on screen, in either pane or in a window over them. */
    fun isOnScreen(id: String): Boolean = id == stageTabId || split?.contains(id) == true || id == floatingOut?.tabId

    /** The tab on the stage of the regular or private set, whichever is showing. */
    internal fun stageOf(isPrivate: Boolean): String? = if (isPrivate) activePrivateTabId else activeNormalTabId

    fun find(id: String): TabModel? = normalTabs.firstOrNull { it.id == id } ?: privateTabs.firstOrNull { it.id == id }

    fun findGroup(id: String): TabGroup? = (normalGroups + privateGroups).firstOrNull { it.id == id }

    /**
     * What system back does once the active tab's page has no history left (spec: Gestures):
     * return to the page this one took the place of, or to the tab whose link opened it, or close it and
     * return to the app that sent it.
     * Null when back leaves Fetch, or parks the window of a floating tab, which it never closes.
     */
    val backFromFirstPage: TabBack?
        get() {
            val tab = activeTab ?: return null
            return when {
                tab.hasPageBefore -> TabBack.ReturnToPage

                isFloating(tab.id) -> null

                // The user's own from then on, which Back does not close. It still knows its opener, whose window it may be.
                tab.isPinned -> null

                tab.parentId != null && tabs.any { it.id == tab.parentId } -> TabBack.ReturnToOpener

                tab.openedByApp -> TabBack.ReturnToApp

                else -> null
            }
        }
}

enum class TabBack {
    /** Show the page that this one took the place of in the tab. */
    ReturnToPage,

    /** Close the tab and show the tab whose link opened it. */
    ReturnToOpener,

    /** Close the tab and leave Fetch for the app that sent the link. */
    ReturnToApp,
}

/**
 * A link from the active tab that another app can open, waiting for the screen: started at
 * once from a regular tab, confirmed first from a private one, since the app sees the link
 * outside private browsing.
 */
data class AppLinkRequest(
    val tabId: String,
    val isPrivate: Boolean,
    val link: ExternalLink,
    /** The page the link is in, or null when that cannot be named. */
    val pageUrl: String? = null,
)
