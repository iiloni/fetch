package org.iloni.fetch.browser

/**
 * One of the two panes of the split view: the left and the right one side by side, never mirrored in a
 * right-to-left layout, or the upper and the lower one above each other.
 */
enum class SplitSlot {
    First,
    Second,
    ;

    val opposite: SplitSlot get() = if (this == First) Second else First
}

/**
 * Two tabs of one set on screen together, side by side or one above the other (ADR 0003): which of the
 * two is up to the window, so a fold keeps the pair. Which of them has the focus is not here: that is
 * the set's stage tab, so everything that acts on it, the bar above all, acts on the focused pane.
 */
data class SplitPair(
    val firstId: String,
    val secondId: String,
    /** The first pane's share of the width or height. */
    val ratio: Float = EVEN,
) {
    init {
        require(firstId != secondId) { "A tab cannot be beside itself" }
    }

    operator fun contains(id: String): Boolean = id == firstId || id == secondId

    fun at(slot: SplitSlot): String = if (slot == SplitSlot.First) firstId else secondId

    fun slotOf(id: String): SplitSlot? =
        when (id) {
            firstId -> SplitSlot.First
            secondId -> SplitSlot.Second
            else -> null
        }

    fun other(id: String): String? = slotOf(id)?.let { at(it.opposite) }

    /** The tabs trade places, each keeping its size. */
    fun swapped(): SplitPair = SplitPair(secondId, firstId, 1f - ratio)

    companion object {
        const val EVEN = 0.5f

        fun of(
            id: String,
            slot: SplitSlot,
            other: String,
            ratio: Float = EVEN,
        ): SplitPair = if (slot == SplitSlot.First) SplitPair(id, other, ratio) else SplitPair(other, id, ratio)
    }
}

// State transitions, pure.

/** The pair of the regular or private set, whether or not it is on screen, or there is room for it. */
internal fun BrowserTabsState.splitOf(isPrivate: Boolean): SplitPair? = if (isPrivate) privateSplit else normalSplit

internal fun BrowserTabsState.withSplit(
    isPrivate: Boolean,
    pair: SplitPair?,
): BrowserTabsState {
    // A tab goes from its window into a pane, never into both.
    val left =
        if (floatingOf(isPrivate)?.let { pair?.contains(it.tabId) } ==
            true
        ) {
            withFloating(isPrivate, null)
        } else {
            this
        }
    return if (isPrivate) left.copy(privateSplit = pair) else left.copy(normalSplit = pair)
}

/** Where a tab goes that is to be beside the stage's: the pane without the focus, or the second one where there are none. */
internal val BrowserTabsState.slotBeside: SplitSlot
    get() = stageTabId?.let { split?.slotOf(it) }?.opposite ?: SplitSlot.Second

/**
 * [tabId] put in [slot] and given the focus: beside the stage's tab, or in the place of the pane there
 * when two are showing. The stage's tab itself goes there with [companion] beside it.
 * Null when nothing would change, or when the tab is not of the set showing: a regular and a private
 * tab are never on screen together.
 */
internal fun BrowserTabsState.splitWith(
    tabId: String,
    slot: SplitSlot,
    companion: String? = null,
): BrowserTabsState? {
    val stage = stageTabId ?: return null
    if (tabs.none { it.id == tabId }) return null
    val current = split
    val pair =
        when {
            current != null && tabId in current -> {
                if (current.at(slot) == tabId) return null
                current.swapped()
            }

            current != null -> {
                SplitPair.of(tabId, slot, current.at(slot.opposite), current.ratio)
            }

            tabId != stage -> {
                SplitPair.of(tabId, slot, stage)
            }

            else -> {
                val beside = companion?.takeIf { id -> id != tabId && tabs.any { it.id == id } } ?: return null
                SplitPair.of(tabId, slot, beside)
            }
        }
    return withSplit(isPrivate, pair).focusing(tabId)
}

/**
 * The tabs [firstId] and [secondId] as their set's pair, in the place of any other it had, with that set on
 * screen and the first one focused. Null unless they are two open tabs of one set.
 */
internal fun BrowserTabsState.pairing(
    firstId: String,
    secondId: String,
): BrowserTabsState? {
    val first = find(firstId) ?: return null
    val second = find(secondId) ?: return null
    if (first.id == second.id || first.isPrivate != second.isPrivate) return null
    return withSplit(first.isPrivate, SplitPair(first.id, second.id)).showing(first)
}

/** The state with [tabId], of the set showing, on the stage and with the focus. */
internal fun BrowserTabsState.focusing(tabId: String): BrowserTabsState =
    find(tabId)?.takeIf { it.isPrivate == isPrivate }?.let(::showing) ?: this
