package org.iloni.fetch.core.data.tabs

import kotlinx.coroutines.flow.Flow

/**
 * A regular tab as saved for restoring after the process dies. [id] is the tab's own
 * stable id from the tab manager. [sessionStateJson] is the engine's opaque session state
 * (back/forward history, scroll, form data); [thumbnailPath] is a file in the app's cache.
 *
 * Private tabs have no saved form: they are never written to disk (spec: Engine and privacy).
 */
data class SavedTab(
    val id: String,
    val url: String,
    val title: String,
    val position: Int,
    val isActive: Boolean,
    val sessionStateJson: String?,
    val thumbnailPath: String?,
    val updatedAtEpochMs: Long,
    /** The [SavedTabGroup] it is in, if any. */
    val groupId: String? = null,
    /** The user pinned it: it stands before the others and is not closed along with them. */
    val isPinned: Boolean = false,
)

/**
 * A group of regular tabs as saved with them. [id] is stable for the group's lifetime. Which tabs are
 * in it is theirs to say ([SavedTab.groupId]), and its place in the strip follows from them. Private
 * tabs' groups have no saved form either.
 */
data class SavedTabGroup(
    val id: String,
    /** As the user named it; empty for a group without a name. */
    val name: String,
    val color: TabGroupColor,
    val isCollapsed: Boolean,
    val updatedAtEpochMs: Long,
)

/** The colors a group can have. Stored by name: never rename one. The shades are the design system's. */
enum class TabGroupColor {
    Blue,
    Teal,
    Green,
    Amber,
    Rose,
    Slate,
    ;

    companion object {
        /** The color stored as [name]; [Slate] for one this version does not know. */
        fun of(name: String): TabGroupColor = entries.firstOrNull { it.name == name } ?: Slate
    }
}

/**
 * The regular tabs and their groups, kept together so a write never leaves a tab in a group that is
 * not there. Local-only; callers depend on this interface so a sync-backed implementation can
 * replace the Room one (spec: Data).
 */
interface SavedTabRepository {
    /** The saved tabs in strip order. */
    fun tabs(): Flow<List<SavedTab>>

    /** The saved tabs in strip order, read once, for restoring at launch. */
    suspend fun restore(): List<SavedTab>

    /** The saved groups, in no particular order. */
    fun groups(): Flow<List<SavedTabGroup>>

    /** The saved groups, read once, for restoring at launch. */
    suspend fun restoreGroups(): List<SavedTabGroup>

    /**
     * Replaces the saved set with [tabs] and their [groups] in one transaction. The tabs' list order
     * becomes their position; at most one may be active, and each one's group must be in [groups].
     */
    suspend fun replaceAll(
        tabs: List<SavedTab>,
        groups: List<SavedTabGroup>,
    )

    /** Saves one tab's latest state, inserting it if new and keeping the others. */
    suspend fun save(tab: SavedTab)

    /** Saves one group's latest state, inserting it if new and keeping the others. */
    suspend fun saveGroup(group: SavedTabGroup)

    suspend fun remove(id: String)

    /** Forgets every tab and group. */
    suspend fun clear()
}
