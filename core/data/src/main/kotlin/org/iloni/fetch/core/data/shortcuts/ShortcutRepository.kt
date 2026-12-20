package org.iloni.fetch.core.data.shortcuts

import kotlinx.coroutines.flow.Flow

/** A site pinned to the new tab page. */
data class PinnedShortcut(
    val id: Long,
    val title: String,
    val url: String,
    val position: Int,
)

/**
 * The new tab page's pinned shortcuts. Data is local-only in v1; callers depend on this
 * interface so a sync-backed implementation can replace [RoomShortcutRepository] later
 * without touching them (spec: Data).
 */
interface ShortcutRepository {
    /** Shortcuts in display order, updated as they change. */
    fun shortcuts(): Flow<List<PinnedShortcut>>

    /** Pins [url] after the existing shortcuts and returns its id. */
    suspend fun pin(
        title: String,
        url: String,
    ): Long

    suspend fun unpin(id: Long)
}
