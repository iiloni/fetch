package org.iloni.fetch.core.data.history

import kotlinx.coroutines.flow.Flow

/**
 * One visited URL. Revisiting it updates [visitedAtEpochMs] to the latest visit and counts
 * up [visitCount], so history lists each page once, at its most recent visit.
 */
data class HistoryEntry(
    val id: Long,
    val url: String,
    val title: String,
    val visitedAtEpochMs: Long,
    val visitCount: Int,
)

/**
 * Browsing history of regular tabs; private tabs never record visits (spec: Engine and
 * privacy). Local-only in v1, behind this interface so sync can be added later.
 */
interface HistoryRepository {
    /**
     * Entries whose title or URL contains [query] (case-insensitive; empty matches all),
     * most recent first, at most [limit] of them.
     */
    fun entries(
        query: String = "",
        limit: Int = DEFAULT_LIMIT,
    ): Flow<List<HistoryEntry>>

    /** Records a visit to [url]; a blank [title] keeps the title already known. */
    suspend fun recordVisit(
        url: String,
        title: String,
        visitedAtEpochMs: Long? = null,
    )

    /** Sets the title of [url]'s entry, for titles that arrive after the visit. */
    suspend fun updateTitle(
        url: String,
        title: String,
    )

    suspend fun delete(id: Long)

    /** Deletes every entry last visited at or after [epochMs]. */
    suspend fun clearSince(epochMs: Long)

    suspend fun clearAll()

    companion object {
        const val DEFAULT_LIMIT = 500
    }
}
