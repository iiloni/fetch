package org.iloni.fetch.core.data.bookmarks

import kotlinx.coroutines.flow.Flow

/** A saved page. [folderName] is null for bookmarks outside any folder. */
data class Bookmark(
    val id: Long,
    val title: String,
    val url: String,
    val folderName: String?,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
)

/**
 * Bookmarks, in one level of named folders. Local-only in v1; callers depend on this
 * interface so a sync-backed implementation can replace the Room one (spec: Data).
 */
interface BookmarkRepository {
    /**
     * Bookmarks whose title or URL contains [query] (case-insensitive; empty matches all),
     * unfiled first, then by folder and title.
     */
    fun bookmarks(query: String = ""): Flow<List<Bookmark>>

    /** The folder names in use, sorted case-insensitively. */
    fun folders(): Flow<List<String>>

    /** Whether any bookmark points at exactly [url], for the menu's bookmark toggle. */
    fun isBookmarked(url: String): Flow<Boolean>

    /** Adds a bookmark and returns its id. A blank [folderName] files it outside any folder. */
    suspend fun add(
        title: String,
        url: String,
        folderName: String? = null,
    ): Long

    /** Changes a bookmark's title, URL and folder; does nothing if [id] is gone. */
    suspend fun update(
        id: Long,
        title: String,
        url: String,
        folderName: String?,
    )

    suspend fun delete(id: Long)
}
