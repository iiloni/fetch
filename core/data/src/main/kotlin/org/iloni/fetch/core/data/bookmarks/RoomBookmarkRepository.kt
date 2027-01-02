package org.iloni.fetch.core.data.bookmarks

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.iloni.fetch.core.data.FetchDatabase
import org.iloni.fetch.core.data.likePattern
import org.iloni.fetch.core.data.shortcuts.inOrder

// Deleting a folder never cascades or orphans by itself: the default foreign key action refuses it
// while anything is inside, so only `deleteFolder`, which removes the contents first, can.

@Entity(
    tableName = "bookmark_folders",
    foreignKeys = [
        ForeignKey(entity = BookmarkFolderEntity::class, parentColumns = ["id"], childColumns = ["parent_id"]),
    ],
    indices = [Index("parent_id")],
)
internal data class BookmarkFolderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    @ColumnInfo(name = "parent_id") val parentId: Long?,
    @ColumnInfo(name = "created_at") val createdAtEpochMs: Long,
    @ColumnInfo(name = "updated_at") val updatedAtEpochMs: Long,
    /** Its place among those beside it. There are gaps. */
    @ColumnInfo(defaultValue = "0") val position: Int = 0,
)

@Entity(
    tableName = "bookmarks",
    foreignKeys = [
        ForeignKey(entity = BookmarkFolderEntity::class, parentColumns = ["id"], childColumns = ["folder_id"]),
    ],
    indices = [Index("url"), Index("folder_id")],
)
internal data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val url: String,
    @ColumnInfo(name = "folder_id") val folderId: Long?,
    @ColumnInfo(name = "created_at") val createdAtEpochMs: Long,
    @ColumnInfo(name = "updated_at") val updatedAtEpochMs: Long,
    /** Its place among those beside it. There are gaps. */
    @ColumnInfo(defaultValue = "0") val position: Int = 0,
)

@Dao
internal abstract class BookmarkDao(
    private val database: FetchDatabase,
) {
    @Query(
        """
        SELECT * FROM bookmarks
        WHERE title LIKE :pattern ESCAPE '\' OR url LIKE :pattern ESCAPE '\'
        ORDER BY title COLLATE NOCASE, id
        """,
    )
    abstract fun observe(pattern: String): Flow<List<BookmarkEntity>>

    @Query("SELECT EXISTS(SELECT 1 FROM bookmarks WHERE url = :url)")
    abstract fun observeExists(url: String): Flow<Boolean>

    @Query("SELECT * FROM bookmark_folders")
    protected abstract suspend fun allFolders(): List<BookmarkFolderEntity>

    @Query("SELECT * FROM bookmarks")
    protected abstract suspend fun allBookmarks(): List<BookmarkEntity>

    /** Both tables in one transaction, so no bookmark is ever seen without its folder. */
    @Transaction
    open suspend fun everything(): Pair<List<BookmarkFolderEntity>, List<BookmarkEntity>> =
        allFolders() to allBookmarks()

    /** [everything], again after each change to either table. */
    fun observeEverything(): Flow<Pair<List<BookmarkFolderEntity>, List<BookmarkEntity>>> =
        database.invalidationTracker.createFlow("bookmark_folders", "bookmarks").map { everything() }

    @Insert
    protected abstract suspend fun insert(entity: BookmarkEntity): Long

    @Insert
    protected abstract suspend fun insert(entities: List<BookmarkEntity>)

    @Query(
        "UPDATE bookmarks SET title = :title, url = :url, updated_at = :updatedAt WHERE id = :id",
    )
    protected abstract suspend fun change(
        id: Long,
        title: String,
        url: String,
        updatedAt: Long,
    )

    /** Leaves one that is there already where it is. */
    @Query(
        "UPDATE bookmarks SET folder_id = :folderId, updated_at = :updatedAt, " +
            "position = (SELECT COALESCE(MAX(position) + 1, 0) FROM bookmarks WHERE folder_id IS :folderId) " +
            "WHERE id = :id AND folder_id IS NOT :folderId",
    )
    protected abstract suspend fun move(
        id: Long,
        folderId: Long?,
        updatedAt: Long,
    )

    @Query("SELECT COALESCE(MAX(position) + 1, 0) FROM bookmarks WHERE folder_id IS :folderId")
    protected abstract suspend fun nextPosition(folderId: Long?): Int

    @Query("SELECT id, position FROM bookmarks WHERE folder_id IS :folderId ORDER BY position, id")
    protected abstract suspend fun places(folderId: Long?): List<Place>

    @Query("UPDATE bookmarks SET position = :position WHERE id = :id")
    protected abstract suspend fun place(
        id: Long,
        position: Int,
    )

    @Query("DELETE FROM bookmarks WHERE id = :id")
    abstract suspend fun delete(id: Long)

    @Query("SELECT EXISTS(SELECT 1 FROM bookmark_folders WHERE id = :id)")
    protected abstract suspend fun folderExists(id: Long): Boolean

    /** Whether [id] is [folderId] or a folder in it, at any depth. */
    @Query("SELECT :id IN $FOLDER_AND_INSIDE")
    protected abstract suspend fun isWithin(
        id: Long,
        folderId: Long,
    ): Boolean

    @Insert
    protected abstract suspend fun insertFolder(entity: BookmarkFolderEntity): Long

    @Query("UPDATE bookmark_folders SET name = :name, updated_at = :updatedAt WHERE id = :id")
    protected abstract suspend fun changeFolder(
        id: Long,
        name: String,
        updatedAt: Long,
    )

    /** Leaves one that is there already where it is. */
    @Query(
        "UPDATE bookmark_folders SET parent_id = :parentId, updated_at = :updatedAt, " +
            "position = (SELECT COALESCE(MAX(position) + 1, 0) FROM bookmark_folders WHERE parent_id IS :parentId) " +
            "WHERE id = :id AND parent_id IS NOT :parentId",
    )
    protected abstract suspend fun moveFolder(
        id: Long,
        parentId: Long?,
        updatedAt: Long,
    )

    @Query("SELECT COALESCE(MAX(position) + 1, 0) FROM bookmark_folders WHERE parent_id IS :parentId")
    protected abstract suspend fun nextFolderPosition(parentId: Long?): Int

    @Query("SELECT id, position FROM bookmark_folders WHERE parent_id IS :parentId ORDER BY position, id")
    protected abstract suspend fun folderPlaces(parentId: Long?): List<Place>

    @Query("UPDATE bookmark_folders SET position = :position WHERE id = :id")
    protected abstract suspend fun placeFolder(
        id: Long,
        position: Int,
    )

    @Query("DELETE FROM bookmarks WHERE folder_id IN $FOLDER_AND_INSIDE")
    protected abstract suspend fun deleteBookmarksWithin(folderId: Long)

    /** One statement, so the folders' references to each other are only checked once all are gone. */
    @Query("DELETE FROM bookmark_folders WHERE id IN $FOLDER_AND_INSIDE")
    protected abstract suspend fun deleteFoldersWithin(folderId: Long)

    /** The folder, or the top level if it is gone. */
    private suspend fun Long?.ifExists(): Long? = this?.takeIf { folderExists(it) }

    @Transaction
    open suspend fun add(entity: BookmarkEntity): Long {
        val folderId = entity.folderId.ifExists()
        return insert(entity.copy(folderId = folderId, position = nextPosition(folderId)))
    }

    @Transaction
    open suspend fun update(
        id: Long,
        title: String,
        url: String,
        folderId: Long?,
        updatedAt: Long,
    ) {
        move(id, folderId.ifExists(), updatedAt)
        change(id, title, url, updatedAt)
    }

    @Transaction
    open suspend fun addFolder(entity: BookmarkFolderEntity): Long {
        val parentId = entity.parentId.ifExists()
        return insertFolder(entity.copy(parentId = parentId, position = nextFolderPosition(parentId)))
    }

    @Transaction
    open suspend fun updateFolder(
        id: Long,
        name: String,
        parentId: Long?,
        updatedAt: Long,
    ): Boolean {
        if (!folderExists(id) || (parentId != null && isWithin(parentId, folderId = id))) return false
        moveFolder(id, parentId.ifExists(), updatedAt)
        changeFolder(id, name, updatedAt)
        return true
    }

    @Transaction
    open suspend fun deleteFolder(id: Long) {
        deleteBookmarksWithin(id)
        deleteFoldersWithin(id)
    }

    @Transaction
    open suspend fun moveAll(
        folderIds: List<Long>,
        bookmarkIds: List<Long>,
        parentId: Long?,
        updatedAt: Long,
    ) {
        val into = parentId.ifExists()
        val parents = allFolders().associate { it.id to it.parentId }

        fun around(folderId: Long?) = generateSequence(folderId) { parents[it] }
        val moving = folderIds.toSet() - around(into).toSet()
        for (id in moving) {
            if (around(parents[id]).none { it in moving }) moveFolder(id, into, updatedAt)
        }
        if (bookmarkIds.isEmpty()) return
        // As they were before the folders moved, which changes nothing about what is in those.
        val places = allBookmarks().associate { it.id to it.folderId }
        for (id in bookmarkIds) {
            if (around(places[id]).none { it in moving }) move(id, into, updatedAt)
        }
    }

    @Transaction
    open suspend fun reorderFolders(
        parentId: Long?,
        ids: List<Long>,
    ) = folderPlaces(parentId).inOrder(ids) { it.id }.forEachIndexed { position, folder ->
        if (folder.position != position) placeFolder(folder.id, position)
    }

    @Transaction
    open suspend fun reorderBookmarks(
        folderId: Long?,
        ids: List<Long>,
    ) = places(folderId).inOrder(ids) { it.id }.forEachIndexed { position, bookmark ->
        if (bookmark.position != position) place(bookmark.id, position)
    }

    @Transaction
    open suspend fun deleteAll(
        folderIds: List<Long>,
        bookmarkIds: List<Long>,
    ) {
        bookmarkIds.forEach { delete(it) }
        folderIds.forEach { deleteFolder(it) }
    }

    @Transaction
    open suspend fun addAll(
        imported: ImportedBookmarks,
        now: Long,
    ): BookmarkImportSummary {
        // A file's dates are only kept if they can be true.
        fun date(epochMs: Long?): Long? = epochMs?.takeIf { it in 1..now }

        // By place and name, in the order they were made: of several with one name, each is used once. An
        // HTML file does not keep the spaces in a name, so without an exact match they do not count.
        val byName = HashMap<Pair<Long?, String>, ArrayDeque<Long>>()
        val byText = HashMap<Pair<Long?, String>, ArrayDeque<Long>>()
        allFolders().sortedBy { it.id }.forEach { folder ->
            byName.getOrPut(folder.parentId to folder.name) { ArrayDeque() }.add(folder.id)
            byText.getOrPut(folder.parentId to collapseSpaces(folder.name)) { ArrayDeque() }.add(folder.id)
        }
        val joined = HashSet<Long>()

        fun ArrayDeque<Long>?.next(): Long? {
            while (true) {
                val id = this?.removeFirstOrNull() ?: return null
                if (joined.add(id)) return id
            }
        }
        val folderIds = ArrayList<Long>(imported.folders.size)
        val nextFolder = HashMap<Long?, Int>()
        var foldersAdded = 0

        fun idOf(place: Int): Long? = if (place == ImportedBookmarks.TOP) null else folderIds[place]
        for (folder in imported.folders) {
            val parentId = idOf(folder.parent)
            folderIds +=
                byName[parentId to folder.name].next()
                    ?: byText[parentId to collapseSpaces(folder.name)].next()
                    ?: run {
                        foldersAdded++
                        val createdAt = date(folder.createdAtEpochMs) ?: now
                        val position = nextFolder[parentId] ?: nextFolderPosition(parentId)
                        nextFolder[parentId] = position + 1
                        insertFolder(
                            BookmarkFolderEntity(
                                name = folder.name,
                                parentId = parentId,
                                createdAtEpochMs = createdAt,
                                updatedAtEpochMs = date(folder.updatedAtEpochMs) ?: createdAt,
                                position = position,
                            ),
                        )
                    }
        }

        val saved = HashSet<Pair<Long?, String>>()
        val next = HashMap<Long?, Int>()
        for (bookmark in allBookmarks()) {
            saved += bookmark.folderId to bookmark.url
            next[bookmark.folderId] = maxOf(next[bookmark.folderId] ?: 0, bookmark.position + 1)
        }
        val added =
            imported.bookmarks.mapNotNull { page ->
                val folderId = idOf(page.folder)
                if (!saved.add(folderId to page.url)) return@mapNotNull null
                val createdAt = date(page.createdAtEpochMs) ?: now
                val position = next[folderId] ?: 0
                next[folderId] = position + 1
                BookmarkEntity(
                    title = page.title,
                    url = page.url,
                    folderId = folderId,
                    createdAtEpochMs = createdAt,
                    updatedAtEpochMs = date(page.updatedAtEpochMs) ?: createdAt,
                    position = position,
                )
            }
        // In parts, so that cancelling does not have to wait for all of them.
        added.chunked(IMPORT_CHUNK).forEach { insert(it) }
        return BookmarkImportSummary(
            added = added.size,
            foldersAdded = foldersAdded,
            alreadySaved = imported.bookmarks.size - added.size,
            unsupported = imported.unsupported,
        )
    }

    /** Where a folder or bookmark is among those beside it. */
    data class Place(
        val id: Long,
        val position: Int,
    )

    private companion object {
        const val IMPORT_CHUNK = 500
        const val FOLDER_AND_INSIDE =
            "(WITH RECURSIVE inside(id) AS (SELECT :folderId UNION " +
                "SELECT child.id FROM bookmark_folders AS child JOIN inside ON child.parent_id = inside.id) " +
                "SELECT id FROM inside)"
    }
}

internal class RoomBookmarkRepository(
    private val dao: BookmarkDao,
    private val clock: () -> Long = System::currentTimeMillis,
) : BookmarkRepository {
    // Off the caller's thread, which is the main one for the interface: an import can bring thousands.
    override fun bookmarks(query: String): Flow<List<Bookmark>> =
        dao
            .observe(likePattern(query))
            .map { rows -> rows.map { it.toBookmark() } }
            .flowOn(Dispatchers.Default)

    override fun tree(): Flow<BookmarkTree> =
        dao
            .observeEverything()
            .map { (folders, bookmarks) ->
                BookmarkTree(folders.map { it.toFolder() }, bookmarks.map { it.toBookmark() })
            }.flowOn(Dispatchers.Default)

    override fun isBookmarked(url: String): Flow<Boolean> = dao.observeExists(url)

    override suspend fun add(
        title: String,
        url: String,
        folderId: Long?,
    ): Long {
        val now = clock()
        return dao.add(
            BookmarkEntity(
                title = title.trim(),
                url = url.trim(),
                folderId = folderId,
                createdAtEpochMs = now,
                updatedAtEpochMs = now,
            ),
        )
    }

    override suspend fun update(
        id: Long,
        title: String,
        url: String,
        folderId: Long?,
    ) = dao.update(id, title.trim(), url.trim(), folderId, clock())

    override suspend fun delete(id: Long) = dao.delete(id)

    override suspend fun addFolder(
        name: String,
        parentId: Long?,
    ): Long {
        val now = clock()
        return dao.addFolder(
            BookmarkFolderEntity(
                name = folderName(name),
                parentId = parentId,
                createdAtEpochMs = now,
                updatedAtEpochMs = now,
            ),
        )
    }

    override suspend fun updateFolder(
        id: Long,
        name: String,
        parentId: Long?,
    ): Boolean = dao.updateFolder(id, folderName(name), parentId, clock())

    override suspend fun deleteFolder(id: Long) = dao.deleteFolder(id)

    override suspend fun moveAll(
        folderIds: List<Long>,
        bookmarkIds: List<Long>,
        parentId: Long?,
    ) = dao.moveAll(folderIds, bookmarkIds, parentId, clock())

    override suspend fun reorderFolders(
        parentId: Long?,
        ids: List<Long>,
    ) = dao.reorderFolders(parentId, ids)

    override suspend fun reorderBookmarks(
        folderId: Long?,
        ids: List<Long>,
    ) = dao.reorderBookmarks(folderId, ids)

    override suspend fun deleteAll(
        folderIds: List<Long>,
        bookmarkIds: List<Long>,
    ) = dao.deleteAll(folderIds, bookmarkIds)

    override suspend fun import(imported: ImportedBookmarks): BookmarkImportSummary =
        withContext(Dispatchers.Default) { dao.addAll(imported, clock()) }

    private fun folderName(name: String): String =
        name.trim().also { require(it.isNotEmpty()) { "A folder needs a name" } }

    private fun BookmarkEntity.toBookmark() =
        Bookmark(
            id = id,
            title = title,
            url = url,
            folderId = folderId,
            createdAtEpochMs = createdAtEpochMs,
            updatedAtEpochMs = updatedAtEpochMs,
            position = position,
        )

    private fun BookmarkFolderEntity.toFolder() =
        BookmarkFolder(
            id = id,
            name = name,
            parentId = parentId,
            createdAtEpochMs = createdAtEpochMs,
            updatedAtEpochMs = updatedAtEpochMs,
            position = position,
        )
}
