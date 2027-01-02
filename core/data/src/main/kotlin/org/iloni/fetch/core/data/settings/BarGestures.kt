package org.iloni.fetch.core.data.settings

/** One of a gesture's choices. [id] is what settings store, so it never changes. */
interface GestureChoice {
    val id: String
}

/** What a sideways swipe on the Compact pill goes through. */
enum class SideSwipe(
    override val id: String,
) : GestureChoice {
    /** The tabs beside the active one. */
    Tabs("tabs"),

    /** Back and Forward in the tab. */
    History("history"),
    Off("off"),
}

/** What a swipe up on the pill or the Expanded tier's tab strip does, let go at once or held. */
enum class SwipeUp(
    override val id: String,
) : GestureChoice {
    /**
     * The page follows the finger into the tab switcher. Only for a swipe up that is let go: the finger has the
     * page for as long as it is down, so there is nothing left for holding it to do ([BarGestures.swipeUpHold]).
     */
    DragToTabs("drag_to_tabs"),
    TabSwitcher("tab_switcher"),

    /** A new tab in the mode showing. */
    NewTab("new_tab"),
    EditAddress("edit_address"),

    /** The bar showing from one row to two, or back: [CompactBarStyle] on a phone, [ExpandedBarStyle] unfolded. */
    ToggleRows("toggle_rows"),
    Off("off"),
    ;

    /** Whether it ends in the tab switcher, one way or the other. */
    val showsTabs: Boolean get() = this == TabSwitcher || this == DragToTabs
}

/** What a swipe down on the bar does, on any form of it. */
enum class SwipeDown(
    override val id: String,
) : GestureChoice {
    Off("off"),

    /** Out of the page's way at once, as [CollapseStrategy] has it when the page scrolls down. */
    CollapseBar("collapse_bar"),
}

/** What holding the tab count does. */
enum class TabCountHold(
    override val id: String,
) : GestureChoice {
    /** A new tab in the mode showing. */
    NewTab("new_tab"),
    NewPrivateTab("new_private_tab"),
    CloseTab("close_tab"),

    /** From the regular tabs to the private ones, or back. */
    SwitchMode("switch_mode"),
    Off("off"),
}

/**
 * What holding one of the user's own buttons on the bar does, beside what a tap on it does. Which of
 * these a button offers is [holds]; the tab count and the menu button have choices of their own,
 * [TabCountHold] and [MenuHold].
 */
enum class ButtonHold(
    override val id: String,
) : GestureChoice {
    /** Holding the button says its name. */
    Off("off"),

    /** Past the cache. */
    HardReload("hard_reload"),
    CopyAddress("copy_address"),

    /** Adds the open page, and never removes it. */
    BookmarkPage("bookmark_page"),
    Bookmarks("bookmarks"),
    SearchBookmarks("search_bookmarks"),

    /** The pages that the button leads to in the tab, to go straight to one. */
    TabHistory("tab_history"),

    /** Every tab's. */
    History("history"),
    SearchHistory("search_history"),

    /** In the mode showing for Home, and a regular one for New private tab, whose tap is the other kind. */
    NewTab("new_tab"),
    NewPrivateTab("new_private_tab"),

    /** From the regular tabs to the private ones, or back. */
    SwitchMode("switch_mode"),
    TabSwitcher("tab_switcher"),

    /** The device's own list of what is in its Downloads folder. */
    DownloadsFolder("downloads_folder"),
    SiteSettings("site_settings"),

    /** The settings of every site that has any. */
    AllSites("all_sites"),

    /** The Dark web pages setting, which is for all sites, on or off. */
    DarkPages("dark_pages"),
    CustomizeToolbar("customize_toolbar"),
}

/**
 * What holding this button can do, the default first and Off last. Empty for one with nothing to choose
 * here: the tab count and the menu, and Pin page, Add to Home screen, Reopen closed tab, Find in page, Split view,
 * Floating window and Translate page, which have nothing more to do.
 */
val BarAction.holds: List<ButtonHold>
    get() =
        when (this) {
            BarAction.Tabs, BarAction.Menu, BarAction.PinPage, BarAction.HomeScreen, BarAction.ReopenTab,
            BarAction.FindInPage, BarAction.SplitView, BarAction.FloatingWindow, BarAction.Translate,
            -> {
                emptyList()
            }

            BarAction.Back, BarAction.Forward -> {
                listOf(ButtonHold.TabHistory, ButtonHold.History, ButtonHold.SearchHistory, ButtonHold.Off)
            }

            BarAction.Reload -> {
                listOf(ButtonHold.HardReload, ButtonHold.Off)
            }

            BarAction.Share -> {
                listOf(ButtonHold.CopyAddress, ButtonHold.Off)
            }

            BarAction.Bookmark -> {
                listOf(ButtonHold.Bookmarks, ButtonHold.SearchBookmarks, ButtonHold.Off)
            }

            BarAction.Home -> {
                listOf(ButtonHold.NewTab, ButtonHold.Off)
            }

            BarAction.NewTab -> {
                listOf(ButtonHold.NewPrivateTab, ButtonHold.TabSwitcher, ButtonHold.Off)
            }

            BarAction.NewPrivateTab -> {
                listOf(ButtonHold.SwitchMode, ButtonHold.NewTab, ButtonHold.Off)
            }

            BarAction.Bookmarks -> {
                listOf(ButtonHold.BookmarkPage, ButtonHold.SearchBookmarks, ButtonHold.Off)
            }

            BarAction.History -> {
                listOf(ButtonHold.SearchHistory, ButtonHold.Off)
            }

            BarAction.Downloads -> {
                listOf(ButtonHold.DownloadsFolder, ButtonHold.Off)
            }

            BarAction.DesktopSite -> {
                listOf(ButtonHold.SiteSettings, ButtonHold.Off)
            }

            BarAction.DarkPage -> {
                listOf(ButtonHold.SiteSettings, ButtonHold.DarkPages, ButtonHold.Off)
            }

            BarAction.SiteSettings -> {
                listOf(ButtonHold.AllSites, ButtonHold.Off)
            }

            BarAction.Settings -> {
                listOf(ButtonHold.CustomizeToolbar, ButtonHold.Off)
            }
        }

/** What holding or double-tapping the address on the bar does. */
enum class BarShortcut(
    override val id: String,
) : GestureChoice {
    Off("off"),

    /** In the mode showing. */
    NewTab("new_tab"),
    CopyAddress("copy_address"),
    Reload("reload"),
    Bookmarks("bookmarks"),
    History("history"),
    Share("share"),
    DesktopSite("desktop_site"),
    Home("home"),
}

/**
 * What holding the mini-pill does: any [shortcut], or editing the address, which a tap on the full bar does
 * already. A type of its own, so that no other gesture can come to have that.
 */
enum class MiniPillHold(
    val shortcut: BarShortcut?,
) : GestureChoice {
    Off(BarShortcut.Off),
    EditAddress(null),
    NewTab(BarShortcut.NewTab),
    CopyAddress(BarShortcut.CopyAddress),
    Reload(BarShortcut.Reload),
    Bookmarks(BarShortcut.Bookmarks),
    History(BarShortcut.History),
    Share(BarShortcut.Share),
    DesktopSite(BarShortcut.DesktopSite),
    Home(BarShortcut.Home),
    ;

    override val id: String get() = shortcut?.id ?: "edit_address"
}

/** What holding the menu button does: any [shortcut], or what is the menu's alone, as the mini-pill has its own. */
enum class MenuHold(
    override val id: String,
    val shortcut: BarShortcut? = null,
) : GestureChoice {
    Off(BarShortcut.Off),
    NewTab(BarShortcut.NewTab),

    /** The bar showing from one row to two, or back, as [SwipeUp.ToggleRows] does. */
    ToggleRows("toggle_rows"),
    CopyAddress(BarShortcut.CopyAddress),
    Reload(BarShortcut.Reload),
    Bookmarks(BarShortcut.Bookmarks),
    History(BarShortcut.History),
    Share(BarShortcut.Share),
    DesktopSite(BarShortcut.DesktopSite),
    Home(BarShortcut.Home),
    ;

    constructor(shortcut: BarShortcut) : this(shortcut.id, shortcut)
}

/** What pulling a page down from its top does. */
enum class PullDown(
    override val id: String,
) : GestureChoice {
    Off("off"),

    /** Reloads it, past the cache if the pull is held. */
    Refresh("refresh"),
}

/**
 * What the user's gestures on the bar and the page do (spec: Gestures). On a foldable the swipes up can
 * do something else unfolded; null, they do the same there.
 */
data class BarGestures(
    val sideSwipe: SideSwipe = SideSwipe.Tabs,
    val swipeUp: SwipeUp = SwipeUp.DragToTabs,
    /** Swiping up and keeping the finger there. */
    val swipeUpHold: SwipeUp = SwipeUp.Off,
    val unfoldedSwipeUp: SwipeUp? = null,
    val unfoldedSwipeUpHold: SwipeUp? = null,
    val swipeDown: SwipeDown = SwipeDown.Off,
    val holdTabCount: TabCountHold = TabCountHold.NewTab,
    val holdAddress: BarShortcut = BarShortcut.Off,
    val doubleTapAddress: BarShortcut = BarShortcut.Off,
    val holdMenu: MenuHold = MenuHold.Off,
    /** Holding what the bar shrinks to as a page scrolls. */
    val holdMiniPill: MiniPillHold = MiniPillHold.Off,
    val pullDown: PullDown = PullDown.Refresh,
    /** The buttons whose hold the user chose, for every form of the bar; [buttonHold] has the defaults for the others. */
    val customButtonHolds: Map<BarAction, ButtonHold> = emptyMap(),
) {
    /** What holding [button] does, which is one of its [holds], or Off for one that has none. */
    fun buttonHold(button: BarAction): ButtonHold =
        customButtonHolds[button] ?: button.holds.firstOrNull() ?: ButtonHold.Off

    fun withButtonHold(
        button: BarAction,
        hold: ButtonHold,
    ): BarGestures = copy(customButtonHolds = customButtonHolds + (button to hold))

    /** What a swipe up does on the bar showing: the [unfolded] one, or the phone's. */
    fun swipeUp(unfolded: Boolean): SwipeUp = unfoldedSwipeUp?.takeIf { unfolded } ?: swipeUp

    /** Off while the same bar's swipe up has the page follow the finger, whatever was chosen, which is kept. */
    fun swipeUpHold(unfolded: Boolean): SwipeUp =
        if (hasSwipeUpHold(unfolded)) unfoldedSwipeUpHold?.takeIf { unfolded } ?: swipeUpHold else SwipeUp.Off

    fun hasSwipeUpHold(unfolded: Boolean): Boolean = swipeUp(unfolded) != SwipeUp.DragToTabs
}
