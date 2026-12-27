package org.iloni.fetch.browser

/** A side of the screen, never mirrored in a right-to-left layout. */
enum class ScreenSide {
    Left,
    Right,
    ;

    val opposite: ScreenSide get() = if (this == Left) Right else Left
}

/**
 * The tab of a set whose page stands in a window over the stage instead of filling the screen (ADR 0008). It
 * stays a tab like any other, in its place in the strip and its group. Never saved.
 */
data class FloatingTab(
    val tabId: String,
    /** Where its window stands when it stands at a side; on an upright phone it is at the top. */
    val side: ScreenSide,
    /** The user put its window away: a tab in the background, with a handle to bring it back. */
    val isParked: Boolean = false,
    /** The window was touched last, rather than the stage under it. */
    val hasFocus: Boolean = false,
)

// State transitions, pure. The stage's tab never floats: one page cannot be shown in two places.

/** The floating tab of the regular or private set, whether or not that set is showing. */
internal fun BrowserTabsState.floatingOf(isPrivate: Boolean): FloatingTab? =
    if (isPrivate) privateFloating else normalFloating

internal fun BrowserTabsState.withFloating(
    isPrivate: Boolean,
    floating: FloatingTab?,
): BrowserTabsState = if (isPrivate) copy(privateFloating = floating) else copy(normalFloating = floating)

/** Whether [id] floats over its set's stage, its window out or parked. */
internal fun BrowserTabsState.isFloating(id: String): Boolean =
    id == normalFloating?.tabId || id == privateFloating?.tabId

/** The tabs of a set that can be on its stage: all but the floating one. */
internal fun BrowserTabsState.stageTabsOf(isPrivate: Boolean): List<TabModel> =
    tabsOf(isPrivate).filterNot { it.id == floatingOf(isPrivate)?.tabId }

/** The tab [delta] places from the stage's, past the floating one, or null where the strip ends. */
internal fun BrowserTabsState.adjacentTab(delta: Int): TabModel? {
    val stops = stageTabsOf(isPrivate)
    val index = stops.indexOfFirst { it.id == stageTabId }
    return if (index < 0 || delta == 0) null else stops.getOrNull(index + delta)
}

/** Whether [floatingWith] would have [tabId] float. A new tab page has nothing to float. */
internal fun BrowserTabsState.canFloat(tabId: String): Boolean =
    hasRoomToFloat && find(tabId)?.isBlank == false && !isFloating(tabId)

/**
 * [tabId] in a window over its set's stage, with the focus unless the stage is to have it (not [hasFocus]), and that set
 * on screen. The one that floated before is an ordinary tab again, and can be the one [behind]. If [tabId] was on the
 * stage, the tab beside it in split view stays there alone, or else [behind] comes up. Null if it can't float
 * ([canFloat]), or would with nothing under it.
 */
internal fun BrowserTabsState.floatingWith(
    tabId: String,
    side: ScreenSide,
    behind: String?,
    hasFocus: Boolean = true,
): BrowserTabsState? {
    val tab = find(tabId)?.takeIf { canFloat(tabId) } ?: return null
    val list = tabsOf(tab.isPrivate)
    val pair = splitOf(tab.isPrivate)?.takeIf { tabId in it }
    val stage =
        stageOf(tab.isPrivate).takeUnless { it == tabId }
            ?: (pair?.other(tabId) ?: behind)?.takeIf { id -> id != tabId && list.any { it.id == id } }
            ?: return null
    return (if (pair != null) withSplit(tab.isPrivate, null) else this)
        .withFloating(tab.isPrivate, null)
        .showing(list.first { it.id == stage })
        .withFloating(tab.isPrivate, FloatingTab(tabId, side, hasFocus = hasFocus))
}

/** The window put away at its edge, and the focus back on the stage. */
internal fun BrowserTabsState.parkingFloating(): BrowserTabsState =
    withFloating(isPrivate, floating?.copy(isParked = true, hasFocus = false))

/** Whether floating [tabId] leaves the stage of its set empty, for a tab to come up there: it is alone on it. */
internal fun BrowserTabsState.leavesStage(tabId: String): Boolean {
    val tab = find(tabId) ?: return false
    return tabId == stageOf(tab.isPrivate) && splitOf(tab.isPrivate)?.contains(tabId) != true
}

/** The window on the other side of the screen. */
internal fun BrowserTabsState.flippingFloating(): BrowserTabsState =
    withFloating(isPrivate, floating?.let { it.copy(side = it.side.opposite) })

/**
 * The floating tab of a set as its stage's, alone. What it floated over goes behind it: a pair waits for one of its
 * tabs, as behind any other tab.
 */
internal fun BrowserTabsState.fillingWithFloating(isPrivate: Boolean): BrowserTabsState {
    val id = floatingOf(isPrivate)?.tabId ?: return this
    val left = withFloating(isPrivate, null)
    return if (isPrivate) left.copy(activePrivateTabId = id) else left.copy(activeNormalTabId = id)
}

/** The one of a set's stage tabs that was on screen last, by [shownOrder] with the latest at the end. */
internal fun BrowserTabsState.lastShown(
    isPrivate: Boolean,
    shownOrder: Collection<String>,
    except: String? = null,
): String? {
    val open = stageTabsOf(isPrivate).mapTo(mutableSetOf()) { it.id }
    return shownOrder.lastOrNull { it != except && it in open }
}
