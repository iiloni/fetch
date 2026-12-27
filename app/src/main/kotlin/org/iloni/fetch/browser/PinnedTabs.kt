package org.iloni.fetch.browser

// Pinned tabs (ADR 0009): they stand before all others of their set, in no group, and are not closed along with the
// others. State transitions, pure. `tidied` and the transitions of groups keep to the same.

/** How many tabs are pinned. They are the first ones. */
internal val List<TabModel>.pinnedCount: Int get() = count { it.isPinned }

/**
 * The tabs with [ids], all of one set, pinned after those that are already, and out of any group. Null when nothing
 * changes.
 */
internal fun BrowserTabsState.pinning(ids: Set<String>): BrowserTabsState? {
    val isPrivate = isPrivateSetOf(ids) ?: return null
    val (moved, others) = tabsOf(isPrivate).partition { it.id in ids && !it.isPinned }
    if (moved.isEmpty()) return null
    val pinned = moved.map { it.copy(isPinned = true, groupId = null) }
    val position = others.pinnedCount
    return withTabs(isPrivate, others.take(position) + pinned + others.drop(position))
}

/**
 * The tabs with [ids] no longer pinned, in the order they had: the first of the others, or the last ones for the
 * switcher ([asLast]), where those stand next to the pinned tabs. Null when nothing changes.
 */
internal fun BrowserTabsState.unpinning(
    ids: Set<String>,
    asLast: Boolean = false,
): BrowserTabsState? {
    val isPrivate = isPrivateSetOf(ids) ?: return null
    val (moved, others) = tabsOf(isPrivate).partition { it.id in ids && it.isPinned }
    if (moved.isEmpty()) return null
    val position = if (asLast) others.size else others.pinnedCount
    val tabs = others.take(position) + moved.map { it.copy(isPinned = false) } + others.drop(position)
    return withTabs(isPrivate, tabs)
}

/**
 * Of these tabs of one set, those that Close all closes. Pinned ones stay, but not among private tabs, which
 * are closed to have nothing left of them.
 */
internal fun List<TabModel>.closedByCloseAll(isPrivate: Boolean): List<TabModel> =
    if (isPrivate) this else filterNot { it.isPinned }
