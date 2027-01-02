package org.iloni.fetch.core.data.bookmarks

import kotlinx.coroutines.flow.Flow

/**
 * A saved page. [folderId] is null for bookmarks outside any folder. [position] is its place among the bookmarks
 * in that folder, lowest first; only the order counts, as there are gaps.
 */
data class Bookmark(
    val id: Long,
    val title: String,
    val url: String,
    val folderId: Long?,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
    val position: Int = 0,
)

/**
 * A folder of bookmarks and other folders. [parentId] is null at the top level. Folders beside each
 * other may share a name, and one kept from an old version or a file may have none. [position] is its place
 * among them, as a [Bookmark]'s is among its own.
 */
data class BookmarkFolder(
    val id: Long,
    val name: String,
    val parentId: Long?,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
    val position: Int = 0,
)

/** How the folders, and then the bookmarks, in a folder are sorted. */
enum class BookmarkOrder {
    /** As the user put them: what is added, moved or imported goes last. */
    Own,

    /** By name, ignoring case. The user's own order is kept meanwhile. */
    Name,
}

/**
 * Bookmarks, in nested folders. Local-only in v1; callers depend on this interface so a
 * sync-backed implementation can replace the Room one (spec: Data). Every change is atomic, and
 * a folder that is gone by the time something is put in it stands for the top level. What is put in a folder, in
 * whatever way, goes after all that is there.
 */
interface BookmarkRepository {
    /** Bookmarks in any folder whose title or URL contains [query] (case-insensitive; empty matches all), by title. */
    fun bookmarks(query: String = ""): Flow<List<Bookmark>>

    /** Every folder and bookmark, always from the same moment, in the user's own order. */
    fun tree(): Flow<BookmarkTree>

    /** Whether any bookmark points at exactly [url], for the menu's bookmark toggle. */
    fun isBookmarked(url: String): Flow<Boolean>

    /** Adds a bookmark and returns its id. */
    suspend fun add(
        title: String,
        url: String,
        folderId: Long? = null,
    ): Long

    /** Changes a bookmark's title, URL and folder, in which it keeps its place; does nothing if [id] is gone. */
    suspend fun update(
        id: Long,
        title: String,
        url: String,
        folderId: Long?,
    )

    suspend fun delete(id: Long)

    /** Adds a folder in [parentId] and returns its id. [name] must not be blank. */
    suspend fun addFolder(
        name: String,
        parentId: Long? = null,
    ): Long

    /**
     * Renames a folder and moves it into [parentId], with everything in it. Returns false, having
     * changed nothing, if it is gone or [parentId] is the folder itself or one inside it.
     */
    suspend fun updateFolder(
        id: Long,
        name: String,
        parentId: Long?,
    ): Boolean

    /** Deletes a folder with all the folders and bookmarks in it, at any depth. */
    suspend fun deleteFolder(id: Long)

    /**
     * Moves folders, with everything in them, and bookmarks into [parentId], all at once. What is there
     * already stays as it is, and so does a folder that [parentId] is or is in. What is in a folder that moves
     * goes with it, and stays in it though it is named too.
     */
    suspend fun moveAll(
        folderIds: List<Long>,
        bookmarkIds: List<Long>,
        parentId: Long?,
    )

    /**
     * Puts the folders in [parentId] in the order of [ids], all at once. One that came or went since [ids] was read is
     * neither lost nor brought back: those named trade places among themselves, and any other keeps its own.
     */
    suspend fun reorderFolders(
        parentId: Long?,
        ids: List<Long>,
    )

    /** The same for the bookmarks in [folderId]. */
    suspend fun reorderBookmarks(
        folderId: Long?,
        ids: List<Long>,
    )

    /** Deletes folders, with everything in them, and bookmarks, all at once. */
    suspend fun deleteAll(
        folderIds: List<Long>,
        bookmarkIds: List<Long>,
    )

    /**
     * Adds what a file holds to what is there, all or nothing: into the folders of the same names, and but
     * for bookmarks whose folder has their address already. What is new goes last in its folder, in the file's order.
     */
    suspend fun import(imported: ImportedBookmarks): BookmarkImportSummary
}
