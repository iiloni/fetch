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
)

interface SavedTabRepository {
    /** The saved tabs in strip order. */
    fun tabs(): Flow<List<SavedTab>>

    /** The saved tabs in strip order, read once, for restoring at launch. */
    suspend fun restore(): List<SavedTab>

    /**
     * Replaces the saved set with [tabs] in one transaction. Their list order becomes their
     * position; at most one may be active.
     */
    suspend fun replaceAll(tabs: List<SavedTab>)

    /** Saves one tab's latest state, inserting it if new and keeping the others. */
    suspend fun save(tab: SavedTab)

    suspend fun remove(id: String)

    suspend fun clear()
}
