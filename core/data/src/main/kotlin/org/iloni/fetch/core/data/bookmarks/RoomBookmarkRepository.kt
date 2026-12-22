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
import org.iloni.fetch.core.data.FetchDatabase
import org.iloni.fetch.core.data.likePattern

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

    @Query(
        "UPDATE bookmarks SET title = :title, url = :url, folder_id = :folderId, updated_at = :updatedAt WHERE id = :id",
    )
    protected abstract suspend fun change(
        id: Long,
        title: String,
        url: String,
        folderId: Long?,
        updatedAt: Long,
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

    @Query("UPDATE bookmark_folders SET name = :name, parent_id = :parentId, updated_at = :updatedAt WHERE id = :id")
    protected abstract suspend fun changeFolder(
        id: Long,
        name: String,
        parentId: Long?,
        updatedAt: Long,
    )

    @Query("DELETE FROM bookmarks WHERE folder_id IN $FOLDER_AND_INSIDE")
    protected abstract suspend fun deleteBookmarksWithin(folderId: Long)

    /** One statement, so the folders' references to each other are only checked once all are gone. */
    @Query("DELETE FROM bookmark_folders WHERE id IN $FOLDER_AND_INSIDE")
    protected abstract suspend fun deleteFoldersWithin(folderId: Long)

    /** The folder, or the top level if it is gone. */
    private suspend fun Long?.ifExists(): Long? = this?.takeIf { folderExists(it) }

    @Transaction
    open suspend fun add(entity: BookmarkEntity): Long = insert(entity.copy(folderId = entity.folderId.ifExists()))

    @Transaction
    open suspend fun update(
        id: Long,
        title: String,
        url: String,
        folderId: Long?,
        updatedAt: Long,
    ) = change(id, title, url, folderId.ifExists(), updatedAt)

    @Transaction
    open suspend fun addFolder(entity: BookmarkFolderEntity): Long =
        insertFolder(entity.copy(parentId = entity.parentId.ifExists()))

    @Transaction
    open suspend fun updateFolder(
        id: Long,
        name: String,
        parentId: Long?,
        updatedAt: Long,
    ): Boolean {
        if (!folderExists(id) || (parentId != null && isWithin(parentId, folderId = id))) return false
        changeFolder(id, name, parentId.ifExists(), updatedAt)
        return true
    }

    @Transaction
    open suspend fun deleteFolder(id: Long) {
        deleteBookmarksWithin(id)
        deleteFoldersWithin(id)
    }

    private companion object {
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
        )

    private fun BookmarkFolderEntity.toFolder() =
        BookmarkFolder(
            id = id,
            name = name,
            parentId = parentId,
            createdAtEpochMs = createdAtEpochMs,
            updatedAtEpochMs = updatedAtEpochMs,
        )
}
