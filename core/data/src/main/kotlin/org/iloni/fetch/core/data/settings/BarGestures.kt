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

/** What a swipe up on the pill or the Expanded tier's tab strip does. */
enum class SwipeUp(
    override val id: String,
) : GestureChoice {
    TabSwitcher("tab_switcher"),

    /** A new tab in the mode showing. */
    NewTab("new_tab"),
    EditAddress("edit_address"),
    Off("off"),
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
}

/** What holding or double-tapping the address on the bar does. */
enum class AddressShortcut(
    override val id: String,
) : GestureChoice {
    Off("off"),
    CopyAddress("copy_address"),
    Reload("reload"),
    Bookmarks("bookmarks"),
    History("history"),
    Share("share"),
    DesktopSite("desktop_site"),
}

/** What the user's gestures on the bar and the page do (spec: Gestures). */
data class BarGestures(
    val sideSwipe: SideSwipe = SideSwipe.Tabs,
    val swipeUp: SwipeUp = SwipeUp.TabSwitcher,
    val holdTabCount: TabCountHold = TabCountHold.NewTab,
    val holdAddress: AddressShortcut = AddressShortcut.Off,
    val doubleTapAddress: AddressShortcut = AddressShortcut.Off,
    val pullToRefresh: Boolean = true,
)
