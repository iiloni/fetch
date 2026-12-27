package org.iloni.fetch.browser

import org.iloni.fetch.core.data.tabs.TabGroupColor

/**
 * A named, colored group of tabs of one set (ADR 0007). Its tabs say that they are in it
 * ([TabModel.groupId]) and always stand side by side in the set's order, so a group has a place in the
 * strip without storing one. It lasts as long as it has a tab.
 */
data class TabGroup(
    /** Stable for the group's lifetime, and the key of its saved form. */
    val id: String,
    /** As the user named it; empty for a group without a name. */
    val name: String,
    val color: TabGroupColor,
    /** Folded away in the switcher and the strip, all but its tabs on screen. */
    val isCollapsed: Boolean = false,
)

// State transitions, pure. Each keeps every group's tabs side by side.

internal fun BrowserTabsState.tabsOf(isPrivate: Boolean): List<TabModel> = if (isPrivate) privateTabs else normalTabs

internal fun BrowserTabsState.groupsOf(isPrivate: Boolean): List<TabGroup> =
    if (isPrivate) privateGroups else normalGroups

/** The regular or private set as [tabs], in [groups]. One that no tab is in is gone. */
internal fun BrowserTabsState.withTabs(
    isPrivate: Boolean,
    tabs: List<TabModel>,
    groups: List<TabGroup> = groupsOf(isPrivate),
): BrowserTabsState {
    val used = tabs.mapNotNullTo(mutableSetOf()) { it.groupId }
    val kept = groups.filter { it.id in used }
    return if (isPrivate) {
        copy(privateTabs = tabs, privateGroups = kept)
    } else {
        copy(normalTabs = tabs, normalGroups = kept)
    }
}

/** Whether [ids] are all private tabs, or all regular ones; null when there are none or they are mixed. */
internal fun BrowserTabsState.isPrivateSetOf(ids: Set<String>): Boolean? {
    if (ids.isEmpty()) return null
    val normal = normalTabs.count { it.id in ids }
    val private = privateTabs.count { it.id in ids }
    return when {
        normal == ids.size -> false
        private == ids.size -> true
        else -> null
    }
}

/**
 * The tabs with [ids] gathered into the new [group], where the first of them stands, or right after
 * the group that one was taken from if some of it stays on either side. Pinned ones no longer are, and stand after those
 * that still are. Null when nothing changes.
 */
internal fun BrowserTabsState.grouping(
    ids: Set<String>,
    group: TabGroup,
): BrowserTabsState? {
    val isPrivate = isPrivateSetOf(ids) ?: return null
    val list = tabsOf(isPrivate)
    val (moved, others) = list.partition { it.id in ids }
    var position = maxOf(list.indexOfFirst { it.id in ids }, others.pinnedCount)
    while (position in 1 until others.size && others[position].isGroupedWith(others[position - 1])) position++
    val tabs =
        others.take(position) + moved.map { it.copy(groupId = group.id, isPinned = false) } + others.drop(position)
    return withTabs(isPrivate, tabs, groupsOf(isPrivate) + group)
}

/**
 * The tabs with [ids] at the end of the group [groupId], which stays where it is, and no longer pinned. Null when
 * nothing changes.
 */
internal fun BrowserTabsState.addingToGroup(
    ids: Set<String>,
    groupId: String,
): BrowserTabsState? {
    val isPrivate = isPrivateSetOf(ids) ?: return null
    if (groupsOf(isPrivate).none { it.id == groupId }) return null
    val (moved, others) = tabsOf(isPrivate).partition { it.id in ids && it.groupId != groupId }
    if (moved.isEmpty()) return null
    val end = others.indexOfLast { it.groupId == groupId } + 1
    val joining = moved.map { it.copy(groupId = groupId, isPinned = false) }
    return withTabs(isPrivate, others.take(end) + joining + others.drop(end))
}

/**
 * The tabs with [ids] out of their groups, each right after the group it was in. Null when none was
 * in one.
 */
internal fun BrowserTabsState.removingFromGroups(ids: Set<String>): BrowserTabsState? {
    val isPrivate = isPrivateSetOf(ids) ?: return null
    val list = tabsOf(isPrivate)
    if (list.none { it.id in ids && it.groupId != null }) return null
    val tabs =
        list.runs().flatMap { run ->
            val (leaving, staying) = run.partition { it.id in ids }
            staying + leaving.map { it.copy(groupId = null) }
        }
    return withTabs(isPrivate, tabs)
}

/** The group [groupId] dissolved, its tabs open where they were. */
internal fun BrowserTabsState.ungrouping(groupId: String): BrowserTabsState? {
    val members = (normalTabs + privateTabs).filter { it.groupId == groupId }.mapTo(mutableSetOf()) { it.id }
    return removingFromGroups(members)
}

/** The group [groupId], of either set, after [change]. Null when it is gone or stays as it is. */
internal fun BrowserTabsState.changingGroup(
    groupId: String,
    change: (TabGroup) -> TabGroup,
): BrowserTabsState? {
    fun List<TabGroup>.changed() = map { if (it.id == groupId) change(it) else it }
    return copy(normalGroups = normalGroups.changed(), privateGroups = privateGroups.changed()).takeIf { it != this }
}

/**
 * The tabs as read back from disk, whatever became of them there: the pinned ones first and in no group, the others in
 * none that is not among [groups], and each group's side by side, where its first one stands.
 */
internal fun List<TabModel>.tidied(groups: List<TabGroup>): List<TabModel> {
    val known = groups.mapTo(mutableSetOf()) { it.id }
    val (pinned, others) =
        map { if (it.groupId == null || (it.groupId in known && !it.isPinned)) it else it.copy(groupId = null) }
            .partition { it.isPinned }
    val tabs = pinned + others
    val members = tabs.groupBy { it.groupId }
    val placed = mutableSetOf<String>()
    return tabs.flatMap { tab ->
        when (val id = tab.groupId) {
            null -> listOf(tab)
            else -> if (placed.add(id)) members.getValue(id) else emptyList()
        }
    }
}

/**
 * Where a tab opened from [parentId] goes: after it and the tabs it already opened beside it, in its group. One
 * opened from a pinned tab is not pinned itself, so that is after all of those that are.
 */
internal fun List<TabModel>.positionAfterChildrenOf(parentId: String): Int? {
    val parent = indexOfFirst { it.id == parentId }
    if (parent < 0) return null
    var position = maxOf(parent + 1, pinnedCount)
    // One since moved into another group, or out of this one, no longer stands with its opener.
    while (position < size && this[position].parentId == parentId && this[position].groupId == this[parent].groupId) {
        position++
    }
    return position
}

/**
 * What shows in the place of a closed tab of [group] that stood at [index]: the one after it, else the
 * one before, but sooner one of its own group than of another, and sooner any than one folded away.
 */
internal fun List<TabModel>.neighborOf(
    index: Int,
    group: String?,
    groups: List<TabGroup>,
): TabModel? =
    listOfNotNull(getOrNull(index), getOrNull(index - 1)).minByOrNull { tab ->
        when {
            group != null && tab.groupId == group -> 0
            groups.none { it.id == tab.groupId && it.isCollapsed } -> 1
            else -> 2
        }
    }

private fun TabModel.isGroupedWith(other: TabModel): Boolean = groupId != null && groupId == other.groupId

/** The tabs in their groups, in order; one outside any is a run of its own. */
private fun List<TabModel>.runs(): List<List<TabModel>> {
    val runs = mutableListOf<MutableList<TabModel>>()
    for (tab in this) {
        val last = runs.lastOrNull()
        if (last != null && tab.isGroupedWith(last.last())) last += tab else runs += mutableListOf(tab)
    }
    return runs
}
