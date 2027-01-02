package org.iloni.fetch.core.data.settings

/**
 * What a button on the bar can do. [id] is what settings store, so it never changes; an action may
 * be renamed or removed without breaking a bar that was saved with it.
 */
enum class BarAction(
    val id: String,
) {
    /** The open tabs' count, which opens the tab switcher. */
    Tabs("tabs"),

    /** The overflow menu. The one button a bar always has, as the menu leads to everything else. */
    Menu("menu"),
    Back("back"),
    Forward("forward"),
    Reload("reload"),
    Share("share"),
    Bookmark("bookmark"),

    /** The open page among the new tab page's shortcuts, or no longer. */
    PinPage("pin_page"),

    /** An icon for the open page on Android's home screen. */
    HomeScreen("home_screen"),

    /** The new tab page, in the same tab. */
    Home("home"),
    NewTab("new_tab"),
    NewPrivateTab("new_private_tab"),

    /** Brings back the tab the user closed last. */
    ReopenTab("reopen_tab"),
    Bookmarks("bookmarks"),
    History("history"),
    Downloads("downloads"),
    FindInPage("find"),
    DesktopSite("desktop_site"),
    DarkPage("dark_page"),

    /** Opens split view, or ends it. */
    SplitView("split_view"),

    /** Has the page stand in a window over the others, and that window in and out. */
    FloatingWindow("floating_window"),

    /** Translates the page, or shows how that is going and the way back. */
    Translate("translate"),

    /** Opens uBlock Origin's popup, which turns it off or on for the page's site. */
    AdBlocker("ad_blocker"),
    SiteSettings("site_settings"),
    Settings("settings"),
    ;

    val isRemovable: Boolean get() = this != Menu

    /** One of the bar's own controls, which it goes on showing however narrow it is. */
    val isControl: Boolean get() = this == Tabs || this == Menu

    companion object {
        fun byId(id: String): BarAction? = entries.firstOrNull { it.id == id }
    }
}

/** How the Expanded tier lays the bar out (spec: Responsive tiers). */
enum class ExpandedBarStyle {
    /** One row: the detached URL pill beside the tab strip. */
    OneRow,

    /** One card of two rows: the tab strip over a full-width address row. */
    TwoRows,
}

/** How the Compact tier lays the bar out (spec: Responsive tiers). It has no tab strip either way. */
enum class CompactBarStyle {
    /** One row: the pill, with a few buttons beside the address. */
    OneRow,

    /** One card of two rows: the address over a row of buttons. */
    TwoRows,
}

/**
 * The forms the full bar takes, each with buttons of its own: what suits a wide address row would
 * leave no room for the host on a phone's pill. [capacity] is the most buttons it is given beside the
 * address, the tab count and the menu among them, and [lowerCapacity] the most in a row of their own under it, for a
 * form that has one; a narrow window shows fewer.
 */
enum class BarForm(
    val capacity: Int,
    val defaultButtons: BarButtons,
    val lowerCapacity: Int = 0,
) {
    /** The Compact tier's pill, in [CompactBarStyle.OneRow]. */
    Pill(capacity = 5, defaultButtons = BarButtons(after = listOf(BarAction.Tabs, BarAction.Menu))),

    /** The Compact tier's card, in [CompactBarStyle.TwoRows]. */
    PhoneCard(
        capacity = 3,
        defaultButtons =
            BarButtons(
                after = listOf(BarAction.Reload),
                below = listOf(BarAction.Back, BarAction.Forward, BarAction.Share, BarAction.Tabs, BarAction.Menu),
            ),
        lowerCapacity = 7,
    ),

    /** The Expanded tier's URL pill, in [ExpandedBarStyle.OneRow]. */
    OneRow(capacity = 6, defaultButtons = BarButtons(after = listOf(BarAction.Menu))),

    /** The Expanded tier's address row, in [ExpandedBarStyle.TwoRows]. */
    TwoRows(
        capacity = 11,
        defaultButtons =
            BarButtons(
                before = listOf(BarAction.Back, BarAction.Forward, BarAction.Reload),
                after = listOf(BarAction.Bookmark, BarAction.Menu),
            ),
    ),
}

/**
 * The buttons on a bar, in reading order, [before] and [after] the address, and [below] it on a bar with a
 * row for them, which always has one at least; null on any other. No action is there twice.
 */
data class BarButtons(
    val before: List<BarAction> = emptyList(),
    val after: List<BarAction> = emptyList(),
    val below: List<BarAction>? = null,
) {
    val all: List<BarAction> get() = before + after + below.orEmpty()

    val size: Int get() = besideAddress + below.orEmpty().size

    val besideAddress: Int get() = before.size + after.size

    /** The last of the places that [with] counts, for one more button. */
    val lastPlace: Int get() = size + if (below == null) 1 else 2

    operator fun contains(action: BarAction): Boolean = action in all

    fun without(action: BarAction): BarButtons = BarButtons(before - action, after - action, below?.minus(action))

    /** Whether [action] can go from its row, which is not left empty under the address. */
    fun canLeaveRow(action: BarAction): Boolean = below != listOf(action)

    /**
     * Those shown where there is room for [count] beside the address and [lower] below it: in each row the
     * bar's own controls, and the first of the others.
     */
    fun fitting(
        count: Int,
        lower: Int = 0,
    ): BarButtons {
        val shown = (before + after).fitting(count) + below.orEmpty().fitting(lower)
        return filter { it in shown }
    }

    /** All of them in the address's row, those from [below] at its end. */
    fun inOneRow(): BarButtons = BarButtons(before, after + below.orEmpty())

    /** With [action] at the bar's end, but for the controls that end it. */
    fun adding(action: BarAction): BarButtons {
        val rest = without(action)
        return rest.with(action, rest.lastPlace - (rest.below ?: rest.after).endingAfter(action))
    }

    /** Likewise at the end of the address's row, though there is another below. */
    fun addingBeside(action: BarAction): BarButtons {
        val rest = without(action)
        return rest.copy(after = rest.after.inserting(action, rest.after.size - rest.after.endingAfter(action)))
    }

    fun filter(keep: (BarAction) -> Boolean): BarButtons =
        BarButtons(before.filter(keep), after.filter(keep), below?.filter(keep))

    /**
     * With [action] at [place], counted along the bar without it, where the address takes a place too, and so
     * does the turn to the row [below]: 0 is the bar's start, `before.size` the last place before the address, and
     * one past the last after it the first place below. One already on the bar moves.
     */
    fun with(
        action: BarAction,
        place: Int,
    ): BarButtons {
        val rest = without(action)
        val at = place.coerceIn(0, rest.lastPlace)
        val afterAddress = at - rest.before.size - 1
        val inLowerRow = afterAddress - rest.after.size - 1
        return when {
            afterAddress < 0 -> rest.copy(before = rest.before.inserting(action, at))
            inLowerRow < 0 -> rest.copy(after = rest.after.inserting(action, afterAddress))
            else -> rest.copy(below = rest.below.orEmpty().inserting(action, inLowerRow))
        }
    }

    /** Where [action] is, counted as [with] does, or -1. */
    fun placeOf(action: BarAction): Int =
        when (action) {
            in before -> before.indexOf(action)
            in after -> before.size + 1 + after.indexOf(action)
            in below.orEmpty() -> besideAddress + 2 + below.orEmpty().indexOf(action)
            else -> -1
        }

    internal fun encode(): String =
        buildList {
            before.mapTo(this) { it.id }
            add(ADDRESS)
            after.mapTo(this) { it.id }
            below?.let { lower ->
                add(LOWER_ROW)
                lower.mapTo(this) { it.id }
            }
        }.joinToString(SEPARATOR)

    companion object {
        private const val SEPARATOR = ","
        private const val ADDRESS = "address"

        /** Where the row under the address begins. */
        private const val LOWER_ROW = "row"

        private fun List<BarAction>.inserting(
            action: BarAction,
            at: Int,
        ): List<BarAction> = toMutableList().apply { add(at, action) }

        /** How many controls end this row and stay after [action], added to it. */
        private fun List<BarAction>.endingAfter(action: BarAction): Int =
            if (action == BarAction.Menu) 0 else takeLastWhile { it.isControl }.size

        private fun List<BarAction>.fitting(count: Int): List<BarAction> {
            val (controls, others) = partition { it.isControl }
            return controls + others.take((count - controls.size).coerceAtLeast(0))
        }

        /**
         * What [encode] wrote for [form], without the actions this version does not know and any repeats. One
         * without the menu is not a bar the user made, so it gets back the controls [form] comes with.
         */
        internal fun decode(
            stored: String,
            form: BarForm,
        ): BarButtons {
            val items = stored.split(SEPARATOR).map(String::trim)
            val address = items.indexOf(ADDRESS)
            val hasLowerRow = form.lowerCapacity > 0
            val lowerRow = items.indexOf(LOWER_ROW).takeIf { hasLowerRow && it > address } ?: items.size
            val seen = mutableSetOf<BarAction>()

            fun known(ids: List<String>) = ids.mapNotNull(BarAction::byId).filter(seen::add)
            val buttons =
                BarButtons(
                    before = known(items.take(address.coerceAtLeast(0))),
                    after = known(items.subList(address + 1, lowerRow)),
                    below = if (hasLowerRow) known(items.drop(lowerRow + 1)) else null,
                )
            val missing =
                if (BarAction.Menu in buttons) {
                    emptyList()
                } else {
                    form.defaultButtons.all.filter { it.isControl && it !in buttons }
                }
            val lower = buttons.below ?: return buttons.copy(after = buttons.after + missing)
            val whole = buttons.copy(below = lower + missing)
            // Nor is one with nothing under the address.
            return if (whole.below.isNullOrEmpty()) whole.with(BarAction.Menu, whole.lastPlace) else whole
        }
    }
}
