package org.iloni.fetch.core.data.settings

/**
 * What a button on the bar can do. [id] is what settings store, so it never changes; an action may
 * be renamed or removed without breaking a bar that was saved with it.
 */
enum class BarAction(
    val id: String,
) {
    Back("back"),
    Forward("forward"),
    Reload("reload"),
    Share("share"),
    Bookmark("bookmark"),
    NewTab("new_tab"),
    NewPrivateTab("new_private_tab"),
    Bookmarks("bookmarks"),
    History("history"),
    Downloads("downloads"),
    FindInPage("find"),
    DesktopSite("desktop_site"),
    DarkPage("dark_page"),
    SiteSettings("site_settings"),
    Settings("settings"),
    ;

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

/**
 * The forms the full bar takes, each with buttons of its own: what suits a wide address row would
 * leave no room for the host on a phone's pill. [capacity] is the most buttons it is given; a
 * narrow window shows fewer.
 */
enum class BarForm(
    val capacity: Int,
    val defaultButtons: BarButtons,
) {
    /** The Compact tier's pill. */
    Pill(capacity = 3, defaultButtons = BarButtons()),

    /** The Expanded tier's URL pill, in [ExpandedBarStyle.OneRow]. */
    OneRow(capacity = 5, defaultButtons = BarButtons()),

    /** The Expanded tier's address row, in [ExpandedBarStyle.TwoRows]. */
    TwoRows(
        capacity = 10,
        defaultButtons =
            BarButtons(
                before = listOf(BarAction.Back, BarAction.Forward, BarAction.Reload),
                after = listOf(BarAction.Bookmark),
            ),
    ),
}

/** The buttons on a bar, in reading order, [before] and [after] the address. No action is there twice. */
data class BarButtons(
    val before: List<BarAction> = emptyList(),
    val after: List<BarAction> = emptyList(),
) {
    val all: List<BarAction> get() = before + after

    val size: Int get() = before.size + after.size

    operator fun contains(action: BarAction): Boolean = action in before || action in after

    fun without(action: BarAction): BarButtons = BarButtons(before - action, after - action)

    /** The first [count] in reading order. */
    fun take(count: Int): BarButtons =
        BarButtons(before.take(count), after.take((count - before.size).coerceAtLeast(0)))

    fun filter(keep: (BarAction) -> Boolean): BarButtons = BarButtons(before.filter(keep), after.filter(keep))

    /**
     * With [action] at [place], counted along the bar without it, where the address takes a place too:
     * 0 is the bar's start, and `before.size` the last place before the address. One already on the bar moves.
     */
    fun with(
        action: BarAction,
        place: Int,
    ): BarButtons {
        val rest = without(action)
        val at = place.coerceIn(0, rest.size + 1)
        return if (at <= rest.before.size) {
            rest.copy(before = rest.before.inserting(action, at))
        } else {
            rest.copy(after = rest.after.inserting(action, at - rest.before.size - 1))
        }
    }

    /** Where [action] is, counted as [with] does, or -1. */
    fun placeOf(action: BarAction): Int =
        when (action) {
            in before -> before.indexOf(action)
            in after -> before.size + 1 + after.indexOf(action)
            else -> -1
        }

    internal fun encode(): String = (before.map { it.id } + ADDRESS + after.map { it.id }).joinToString(SEPARATOR)

    companion object {
        private const val SEPARATOR = ","
        private const val ADDRESS = "address"

        private fun List<BarAction>.inserting(
            action: BarAction,
            at: Int,
        ): List<BarAction> = toMutableList().apply { add(at, action) }

        /** What [encode] wrote, without the actions this version does not know and any repeats. */
        internal fun decode(stored: String): BarButtons {
            val items = stored.split(SEPARATOR).map(String::trim)
            val address = items.indexOf(ADDRESS)
            val seen = mutableSetOf<BarAction>()

            fun known(ids: List<String>) = ids.mapNotNull(BarAction::byId).filter(seen::add)
            return BarButtons(
                before = known(items.take(address.coerceAtLeast(0))),
                after = known(items.drop(address + 1)),
            )
        }
    }
}
