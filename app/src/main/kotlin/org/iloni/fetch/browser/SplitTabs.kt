package org.iloni.fetch.browser

/** A side of the split view, as it is on the screen: never mirrored in a right-to-left layout. */
enum class SplitSide {
    Left,
    Right,
    ;

    val opposite: SplitSide get() = if (this == Left) Right else Left
}

/**
 * Two tabs of one set side by side in the Expanded tier (ADR 0003). Which of them has the focus is
 * not here: that is the set's active tab, so everything that acts on the active tab, the bar above
 * all, acts on the focused pane.
 */
data class SplitPair(
    val leftId: String,
    val rightId: String,
    /** The left pane's share of the width. */
    val ratio: Float = EVEN,
) {
    init {
        require(leftId != rightId) { "A tab cannot be beside itself" }
    }

    operator fun contains(id: String): Boolean = id == leftId || id == rightId

    fun at(side: SplitSide): String = if (side == SplitSide.Left) leftId else rightId

    fun sideOf(id: String): SplitSide? =
        when (id) {
            leftId -> SplitSide.Left
            rightId -> SplitSide.Right
            else -> null
        }

    fun other(id: String): String? = sideOf(id)?.let { at(it.opposite) }

    /** The tabs trade places, each keeping its width. */
    fun swapped(): SplitPair = SplitPair(rightId, leftId, 1f - ratio)

    companion object {
        const val EVEN = 0.5f

        fun of(
            id: String,
            side: SplitSide,
            other: String,
            ratio: Float = EVEN,
        ): SplitPair = if (side == SplitSide.Left) SplitPair(id, other, ratio) else SplitPair(other, id, ratio)
    }
}

// State transitions, pure.

/** The pair of the regular or private set, whether or not it is on screen. */
internal fun BrowserTabsState.splitOf(isPrivate: Boolean): SplitPair? = if (isPrivate) privateSplit else normalSplit

internal fun BrowserTabsState.withSplit(
    isPrivate: Boolean,
    pair: SplitPair?,
): BrowserTabsState = if (isPrivate) copy(privateSplit = pair) else copy(normalSplit = pair)

/**
 * [tabId] put on [side] of the screen and given the focus: beside the active tab, or in the place of
 * the pane there when two are showing. The active tab itself goes there with [companion] beside it.
 * Null when nothing would change, or when the tab is not of the set showing: a regular and a private
 * tab are never side by side.
 */
internal fun BrowserTabsState.splitWith(
    tabId: String,
    side: SplitSide,
    companion: String? = null,
): BrowserTabsState? {
    val active = activeTabId ?: return null
    if (tabs.none { it.id == tabId }) return null
    val current = split
    val pair =
        when {
            current != null && tabId in current -> {
                if (current.at(side) == tabId) return null
                current.swapped()
            }

            current != null -> {
                SplitPair.of(tabId, side, current.at(side.opposite), current.ratio)
            }

            tabId != active -> {
                SplitPair.of(tabId, side, active)
            }

            else -> {
                val beside = companion?.takeIf { id -> id != tabId && tabs.any { it.id == id } } ?: return null
                SplitPair.of(tabId, side, beside)
            }
        }
    return withSplit(isPrivate, pair).focusing(tabId)
}

/** The state with [tabId], of the set showing, as its active tab. */
internal fun BrowserTabsState.focusing(tabId: String): BrowserTabsState =
    if (isPrivate) copy(activePrivateTabId = tabId) else copy(activeNormalTabId = tabId)
