package org.iloni.fetch.ui.tabs

import androidx.compose.ui.unit.IntRect
import org.iloni.fetch.browser.TabGroup
import kotlin.math.roundToInt

/** What the switcher's grid lists, in its own order ([inGridOrder]). */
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

/**
 * The order in which the grid fills up from its bottom left, where the thumb is: the pinned tabs in theirs (ADR 0009),
 * then the others from the newest to the oldest.
 */
internal fun List<TabCard>.inGridOrder(): List<TabCard> {
    val (pinned, others) = partition { it.isPinned }
    return pinned + others.asReversed()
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
)

/**
 * Where one thing stands in the grid, from its bottom left corner: up is negative. So what comes and goes above
 * something never moves it.
 */
internal sealed interface SwitcherPlace {
    /** The tab's own id for a card. */
    val key: String
    val bounds: IntRect

    data class Card(
        val card: TabCard,
        override val bounds: IntRect,
        val groupId: String? = null,
    ) : SwitcherPlace {
        override val key: String get() = card.id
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
 * The grid laid out: its [places] and how tall it is. They are in the order they are read out, from the top row down,
 * each group before its cards: that is the way TalkBack scrolls on by itself once it is past the last one in sight.
 */
internal class SwitcherPlan(
    val places: List<SwitcherPlace>,
    val height: Int,
    private val metrics: SwitcherMetrics,
) {
    /**
     * How far up the grid has to show as it opens: to the top of [tabId]'s card, the active tab's without one, or to
     * its group's when the card is in the group's top row, whose header would otherwise wait out of reach behind the
     * controls above.
     */
    fun openingOn(tabId: String? = null): Int {
        val card =
            places.firstOrNull {
                it is SwitcherPlace.Card && if (tabId == null) it.card.isActive else it.card.id == tabId
            } as? SwitcherPlace.Card ?: return 0
        val group =
            places.firstOrNull { it is SwitcherPlace.Group && it.group.id == card.groupId } ?: return -card.bounds.top
        return if (card.bounds.top == group.bounds.top + metrics.header) -group.bounds.top else -card.bounds.top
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
 * Lays [entries] out from the bottom left, to the right and then upward: loose cards in rows, and each group across the
 * whole width with its own cards in as many columns, by the same rule below its header. What follows a group starts a
 * row of its own. A row that is not full, the top one or one below a group, has its gap at the right.
 */
internal fun switcherPlan(
    entries: List<SwitcherEntry>,
    metrics: SwitcherMetrics,
): SwitcherPlan {
    val (width, columns, gap, inset, header) = metrics
    val step = (width + gap) / columns.toFloat()
    val innerStep = (width - inset) / columns.toFloat()
    // One height for a whole row, whatever pixel its columns differ by.
    val cardHeight = ((step - gap) / CARD_ASPECT).roundToInt()
    val innerHeight = ((innerStep - inset) / CARD_ASPECT).roundToInt()
    val places = mutableListOf<SwitcherPlace>()
    var bottom = 0
    var column = 0

    fun endRow() {
        if (column > 0) bottom -= cardHeight + gap
        column = 0
    }

    for (entry in entries) {
        when (entry) {
            is SwitcherEntry.Single -> {
                val left = (column * step).roundToInt()
                val right = ((column + 1) * step).roundToInt() - gap
                places += SwitcherPlace.Card(entry.card, IntRect(left, bottom - cardHeight, right, bottom))
                if (++column == columns) endRow()
            }

            is SwitcherEntry.Group -> {
                endRow()
                val rows = (entry.cards.size + columns - 1) / columns
                val top = bottom - header - rows * (innerHeight + inset)
                places += SwitcherPlace.Group(entry.group, entry.tabIds, IntRect(0, top, width, bottom))
                entry.cards.forEachIndexed { index, card ->
                    val start = inset + (index % columns * innerStep).roundToInt()
                    val end = ((index % columns + 1) * innerStep).roundToInt()
                    val foot = bottom - inset - index / columns * (innerHeight + inset)
                    places += SwitcherPlace.Card(card, IntRect(start, foot - innerHeight, end, foot), entry.group.id)
                }
                bottom = top - gap
            }
        }
    }
    val height = -(places.minOfOrNull { it.bounds.top } ?: 0)
    return SwitcherPlan(places.sortedWith(compareBy({ it.bounds.top }, { it.bounds.left })), height, metrics)
}

/** Taller than wide, like the phone page each card pictures. */
private const val CARD_ASPECT = 0.74f
