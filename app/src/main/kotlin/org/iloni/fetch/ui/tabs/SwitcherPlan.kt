package org.iloni.fetch.ui.tabs

import androidx.compose.ui.unit.IntRect
import org.iloni.fetch.browser.TabGroup
import kotlin.math.roundToInt

/** What the switcher's grid lists, in the tabs' order. */
internal sealed interface SwitcherEntry {
    data class Single(
        val card: TabCard,
    ) : SwitcherEntry

    /** A group with all its [tabIds], of which [cards] show: all, or those a folded group keeps in sight. */
    data class Group(
        val group: TabGroup,
        val tabIds: List<String>,
        val cards: List<TabCard>,
    ) : SwitcherEntry
}

/**
 * [tabs] gathered into their [groups]. A collapsed group shows no card but the active tab's and
 * those of [shown], so the page on screen always has a card to shrink into and grow out of.
 */
internal fun switcherEntries(
    tabs: List<TabCard>,
    groups: List<TabGroup>,
    shown: Set<String>,
): List<SwitcherEntry> {
    val known = groups.associateBy { it.id }
    val members = tabs.groupBy { known[it.groupId] }
    val placed = mutableSetOf<TabGroup>()
    return buildList {
        for (tab in tabs) {
            val group = known[tab.groupId]
            if (group == null) {
                add(SwitcherEntry.Single(tab))
            } else if (placed.add(group)) {
                val all = members.getValue(group)
                val cards = if (group.isCollapsed) all.filter { it.isActive || it.id in shown } else all
                add(SwitcherEntry.Group(group, all.map { it.id }, cards))
            }
        }
    }
}

/** What the grid is laid out with, in pixels. */
internal data class SwitcherMetrics(
    val width: Int,
    val columns: Int,
    /** Between cards, and between groups. */
    val gap: Int,
    /** Between a group's edge and its cards, and between those. */
    val inset: Int,
    val header: Int,
    /** The same on the shelf of pinned tabs, whose cards are smaller. */
    val shelfHeader: Int = header,
    val shelfColumns: Int = columns * 2,
)

/** Where one thing stands in the grid, from its top left corner. */
internal sealed interface SwitcherPlace {
    /** The tab's own id for a card. */
    val key: String
    val bounds: IntRect

    /** The tab whose card it is, if it is one. */
    val tabId: String? get() = null

    /** Whether it stands on the pinned tabs' shelf, and is measured from there ([SwitcherShelf]). */
    val isOnShelf: Boolean get() = false

    data class Card(
        val card: TabCard,
        override val bounds: IntRect,
        val groupId: String? = null,
    ) : SwitcherPlace {
        override val key: String get() = card.id
        override val tabId: String get() = card.id
    }

    /**
     * A pinned tab's card. By its key it is another than the tab's among the others, so a tab that is pinned fades out
     * there and in here.
     */
    data class Pinned(
        val card: TabCard,
        override val bounds: IntRect,
    ) : SwitcherPlace {
        override val key: String get() = "pinned:${card.id}"
        override val tabId: String get() = card.id
        override val isOnShelf: Boolean get() = true
    }

    /** What the pinned tabs' cards lie on. */
    data class Shelf(
        override val bounds: IntRect,
    ) : SwitcherPlace {
        override val key: String get() = "shelf"
        override val isOnShelf: Boolean get() = true
    }

    /** A group's card, which its header tops and its tabs' cards lie on. */
    data class Group(
        val group: TabGroup,
        val tabIds: List<String>,
        override val bounds: IntRect,
    ) : SwitcherPlace {
        override val key: String get() = "group:${group.id}"
    }
}

/**
 * The grid laid out: its [places] in the tabs' order, each group before its cards, the [shelf] of pinned tabs after
 * them, and how tall all of it is.
 */
internal class SwitcherPlan(
    val places: List<SwitcherPlace>,
    val height: Int,
    private val metrics: SwitcherMetrics,
    val shelf: SwitcherShelf? = null,
) {
    /** Everything that stands in it, those on the shelf measured from there. */
    val all: List<SwitcherPlace> = places + shelf?.places.orEmpty()

    /**
     * How far down the grid opens: at [tabId]'s card, the active tab's without one, or its group's top when the card
     * is in the group's first row, whose header would otherwise wait out of reach behind the controls above.
     */
    fun openingOn(tabId: String? = null): Int {
        shelf?.let { shelf ->
            val pinned =
                shelf.places.firstOrNull {
                    it is SwitcherPlace.Pinned && if (tabId == null) it.card.isActive else it.card.id == tabId
                }
            if (pinned != null) return shelf.top + pinned.bounds.top
        }
        val card =
            places.firstOrNull {
                it is SwitcherPlace.Card && if (tabId == null) it.card.isActive else it.card.id == tabId
            } as? SwitcherPlace.Card ?: return 0
        val group =
            places.firstOrNull { it is SwitcherPlace.Group && it.group.id == card.groupId } ?: return card.bounds.top
        return if (card.bounds.top == group.bounds.top + metrics.header) group.bounds.top else card.bounds.top
    }

    /** The tabs at [x], [y]: a card's own, or all of a group's at its header. None between them. */
    fun tabsAt(
        x: Float,
        y: Float,
    ): List<String> =
        places.firstNotNullOfOrNull { place ->
            val bounds = place.bounds
            val bottom = if (place is SwitcherPlace.Group) bounds.top + metrics.header else bounds.bottom
            when {
                x < bounds.left || x >= bounds.right || y < bounds.top || y >= bottom -> null
                place is SwitcherPlace.Group -> place.tabIds
                else -> listOf(place.key)
            }
        } ?: emptyList()
}

/**
 * Lays [entries] out from the top: loose cards in rows, and each group across the whole width with its own
 * cards in as many columns. What follows a group starts a row of its own, and the [pinned] tabs come last.
 */
internal fun switcherPlan(
    entries: List<SwitcherEntry>,
    metrics: SwitcherMetrics,
    pinned: List<TabCard> = emptyList(),
): SwitcherPlan {
    val (width, columns, gap, inset, header) = metrics
    val step = (width + gap) / columns.toFloat()
    val innerStep = (width - inset) / columns.toFloat()
    // One height for a whole row, whatever pixel its columns differ by.
    val cardHeight = ((step - gap) / CARD_ASPECT).roundToInt()
    val innerHeight = ((innerStep - inset) / CARD_ASPECT).roundToInt()
    val places = mutableListOf<SwitcherPlace>()
    var top = 0
    var column = 0

    fun endRow() {
        if (column > 0) top += cardHeight + gap
        column = 0
    }

    for (entry in entries) {
        when (entry) {
            is SwitcherEntry.Single -> {
                val left = (column * step).roundToInt()
                val right = ((column + 1) * step).roundToInt() - gap
                places += SwitcherPlace.Card(entry.card, IntRect(left, top, right, top + cardHeight))
                if (++column == columns) endRow()
            }

            is SwitcherEntry.Group -> {
                endRow()
                val rows = (entry.cards.size + columns - 1) / columns
                val bottom = top + header + rows * (innerHeight + inset)
                places += SwitcherPlace.Group(entry.group, entry.tabIds, IntRect(0, top, width, bottom))
                entry.cards.forEachIndexed { index, card ->
                    val start = inset + (index % columns * innerStep).roundToInt()
                    val end = ((index % columns + 1) * innerStep).roundToInt()
                    val row = top + header + index / columns * (innerHeight + inset)
                    places += SwitcherPlace.Card(card, IntRect(start, row, end, row + innerHeight), entry.group.id)
                }
                top = bottom + gap
            }
        }
    }
    endRow()
    val shelf = switcherShelf(pinned, metrics, top)
    return SwitcherPlan(places, shelf?.bottom ?: (top - gap).coerceAtLeast(0), metrics, shelf)
}

/** Taller than wide, like the phone page each card pictures. */
private const val CARD_ASPECT = 0.74f
