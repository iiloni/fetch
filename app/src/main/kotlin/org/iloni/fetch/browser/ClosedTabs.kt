package org.iloni.fetch.browser

// Putting back a tab the user closed (spec: Tabs). State transitions, pure.

/** A closed regular tab and where it stood, as it was when it closed. */
internal data class ClosedPlace(
    val tab: TabModel,
    /** The ids of its set in order, its own among them: the tabs around it may close or move meanwhile. */
    val order: List<String>,
    /** On its set's stage, or in a window over it: where the user saw it close. */
    val wasActive: Boolean,
    /** Its group, if that ended with it; one that lives on is found by the tab's [TabModel.groupId]. */
    val endedGroup: TabGroup?,
    /** The tabs its links opened, which return to it with Back. */
    val children: Set<String>,
    /** The split view it was in, which ended with it. */
    val split: SplitPair?,
)

/** Where on the screen a closed tab can come back instead of where it was ([BrowserController.reopenTabIn]). */
enum class ReopenPlace {
    /** In split view with the page on the stage. */
    Beside,

    /** In a window over it (ADR 0008). */
    Floating,
}

/** Where [tab] stands, for [reopening] to put it back there. */
internal fun BrowserTabsState.placeOf(tab: TabModel): ClosedPlace {
    val list = tabsOf(tab.isPrivate)
    return ClosedPlace(
        tab = tab,
        order = list.map { it.id },
        wasActive =
            tab.id == stageOf(tab.isPrivate) ||
                floatingOf(tab.isPrivate)?.let { it.tabId == tab.id && !it.isParked } == true,
        endedGroup = groupsOf(tab.isPrivate).firstOrNull { it.id == tab.groupId }.takeIf { list.isLastOfGroup(tab) },
        children = list.filter { it.parentId == tab.id }.mapTo(mutableSetOf()) { it.id },
        split = splitOf(tab.isPrivate)?.takeIf { tab.id in it },
    )
}

private fun List<TabModel>.isLastOfGroup(tab: TabModel): Boolean =
    tab.groupId != null && none { it.id != tab.id && it.groupId == tab.groupId }

/**
 * The state with the tab of [place] back beside the tabs it stood between, in its group unless the user
 * has dissolved that meanwhile, and on screen if it was. Its split view comes back too if its other tab
 * is still open, not floating now, and no other pair has formed. A tab that floated comes back as an ordinary one.
 */
internal fun BrowserTabsState.reopening(place: ClosedPlace): BrowserTabsState {
    val isPrivate = place.tab.isPrivate
    val open = groupsOf(isPrivate)
    val groups = open + listOfNotNull(place.endedGroup?.takeIf { ended -> open.none { it.id == ended.id } })
    val tab = place.tab.copy(groupId = place.tab.groupId?.takeIf { id -> groups.any { it.id == id } })
    val list =
        tabsOf(isPrivate).map {
            if (it.id in place.children && it.parentId == null) it.copy(parentId = tab.id) else it
        }
    val position = list.positionFor(tab, place.order)
    val tabs = (list.take(position) + tab + list.drop(position)).tidied(groups)
    val pair =
        place.split?.takeIf { pair ->
            val other = pair.other(tab.id)
            splitOf(isPrivate) == null && stageTabsOf(isPrivate).any { it.id == other }
        }
    val back = withTabs(isPrivate, tabs, groups).let { if (pair != null) it.withSplit(isPrivate, pair) else it }
    return if (place.wasActive) back.showing(tab) else back
}

/**
 * The same with the tab in split view with the stage's, and the focus: in the pane it had where that was its other tab,
 * else in the second one, or in the place of the pane without the focus. Null without room for two, or in private browsing.
 */
internal fun BrowserTabsState.reopeningBeside(place: ClosedPlace): BrowserTabsState? {
    if (isPrivate != place.tab.isPrivate || !hasRoomForTwo) return null
    val stage = stageTabId ?: return null
    val id = place.tab.id
    val back = reopening(place.copy(wasActive = false, split = place.split?.takeIf { it.other(id) == stage }))
    return if (back.split?.contains(id) == true) back.focusing(id) else back.splitWith(id, back.slotBeside)
}

/**
 * The same with the tab in a window over the stage, and the focus: on [side], or on that of the one it takes the place of.
 * Null where it can't float ([canFloat]), or in private browsing.
 */
internal fun BrowserTabsState.reopeningInWindow(
    place: ClosedPlace,
    side: ScreenSide,
): BrowserTabsState? {
    if (isPrivate != place.tab.isPrivate || stageTabId == null) return null
    // The split view it was in ended with it: its window can be over the other tab of that.
    val back = reopening(place.copy(wasActive = false, split = null))
    return back.floatingWith(place.tab.id, floating?.side ?: side, behind = null)
}

/**
 * Right after the nearest tab that stood before [tab] in [order], else before the nearest that stood
 * after it; among the tabs of its group while that has any, which it must not take along elsewhere.
 */
private fun List<TabModel>.positionFor(
    tab: TabModel,
    order: List<String>,
): Int {
    val peers = filter { tab.groupId != null && it.groupId == tab.groupId }.ifEmpty { this }
    val open = peers.mapTo(mutableSetOf()) { it.id }
    val at = order.indexOf(tab.id)
    order.take(at).lastOrNull { it in open }?.let { before -> return indexOfFirst { it.id == before } + 1 }
    order.drop(at + 1).firstOrNull { it in open }?.let { after -> return indexOfFirst { it.id == after } }
    return peers.lastOrNull()?.let { indexOf(it) + 1 } ?: size
}
