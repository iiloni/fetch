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
)

/** Where one thing stands in the grid, from its top left corner. */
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

/** The grid laid out: its [places] in the tabs' order, each group before its cards, and how tall it is. */
internal class SwitcherPlan(
    val places: List<SwitcherPlace>,
    val height: Int,
    private val metrics: SwitcherMetrics,
) {
    /**
     * How far down the grid opens: at the active tab's card, or its group's top when the card is in the
     * group's first row, whose header would otherwise wait out of reach behind the controls above.
     */
    val opening: Int
        get() {
            val active =
                places.firstOrNull { it is SwitcherPlace.Card && it.card.isActive } as? SwitcherPlace.Card ?: return 0
            val group =
                places.firstOrNull { it is SwitcherPlace.Group && it.group.id == active.groupId }
                    ?: return active.bounds.top
            return if (active.bounds.top == group.bounds.top + metrics.header) group.bounds.top else active.bounds.top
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
 * Lays [entries] out in columns, each where there is room highest up, and leftmost of those: loose
 * cards fill rows, and beside a tall group they and other groups pile up as in masonry. In two columns
 * a group takes the whole width.
 */
internal fun switcherPlan(
    entries: List<SwitcherEntry>,
    metrics: SwitcherMetrics,
): SwitcherPlan {
    val (width, columns, gap, inset, header) = metrics
    val step = (width + gap) / columns.toFloat()

    fun left(column: Int): Int = (column * step).roundToInt()

    fun right(column: Int): Int = left(column + 1) - gap
    // One height for all, or a pixel's difference between columns would shuffle the rows.
    val cardHeight = ((step - gap) / CARD_ASPECT).roundToInt()
    val filled = IntArray(columns)
    val places = mutableListOf<SwitcherPlace>()

    /** Takes [span] columns, [height] tall, and says where. */
    fun take(
        span: Int,
        height: Int,
    ): IntRect {
        val column = (0..columns - span).minBy { start -> (start until start + span).maxOf { filled[it] } }
        val taken = column until column + span
        val top = taken.maxOf { filled[it] }
        taken.forEach { filled[it] = top + height + gap }
        return IntRect(left(column), top, right(column + span - 1), top + height)
    }

    for (entry in entries) {
        when (entry) {
            is SwitcherEntry.Single -> {
                places += SwitcherPlace.Card(entry.card, take(1, cardHeight))
            }

            is SwitcherEntry.Group -> {
                // By all its tabs, so that folding a group leaves its header where it is.
                val span = groupSpan(entry.tabIds.size, columns)
                val innerStep = (span * step - gap - inset) / span
                val innerHeight = ((innerStep - inset) / CARD_ASPECT).roundToInt()
                val rows = (entry.cards.size + span - 1) / span
                val bounds = take(span, header + rows * (innerHeight + inset))
                places += SwitcherPlace.Group(entry.group, entry.tabIds, bounds)
                entry.cards.forEachIndexed { index, card ->
                    val start = bounds.left + inset + (index % span * innerStep).roundToInt()
                    val end = bounds.left + ((index % span + 1) * innerStep).roundToInt()
                    val top = bounds.top + header + index / span * (innerHeight + inset)
                    places += SwitcherPlace.Card(card, IntRect(start, top, end, top + innerHeight), entry.group.id)
                }
            }
        }
    }
    return SwitcherPlan(places, (filled.max() - gap).coerceAtLeast(0), metrics)
}

/**
 * How many of the grid's [columns] a group of [tabs] takes: all of a phone's two, and with more of
 * them one for a single tab, two for most groups and all for a large one.
 */
internal fun groupSpan(
    tabs: Int,
    columns: Int,
): Int =
    when {
        columns <= 2 || tabs > LARGE_GROUP -> columns
        tabs == 1 -> 1
        else -> 2
    }

private const val LARGE_GROUP = 6

/** Taller than wide, like the phone page each card pictures. */
private const val CARD_ASPECT = 0.74f
