package org.iloni.fetch.core.data.bookmarks

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.iloni.fetch.core.data.likePattern

@Entity(tableName = "bookmarks", indices = [Index("url"), Index("folder_name")])
internal data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val url: String,
    @ColumnInfo(name = "folder_name") val folderName: String?,
    @ColumnInfo(name = "created_at") val createdAtEpochMs: Long,
    @ColumnInfo(name = "updated_at") val updatedAtEpochMs: Long,
)

@Dao
internal interface BookmarkDao {
    @Query(
        """
        SELECT * FROM bookmarks
        WHERE title LIKE :pattern ESCAPE '\' OR url LIKE :pattern ESCAPE '\'
        ORDER BY folder_name IS NOT NULL, folder_name COLLATE NOCASE, title COLLATE NOCASE, id
        """,
    )
    fun observe(pattern: String): Flow<List<BookmarkEntity>>

    @Query(
        "SELECT DISTINCT folder_name FROM bookmarks WHERE folder_name IS NOT NULL ORDER BY folder_name COLLATE NOCASE",
    )
    fun observeFolders(): Flow<List<String>>

    @Query("SELECT EXISTS(SELECT 1 FROM bookmarks WHERE url = :url)")
    fun observeExists(url: String): Flow<Boolean>

    @Insert
    suspend fun insert(entity: BookmarkEntity): Long

    @Query(
        "UPDATE bookmarks SET title = :title, url = :url, folder_name = :folderName, updated_at = :updatedAt WHERE id = :id",
    )
    suspend fun update(
        id: Long,
        title: String,
        url: String,
        folderName: String?,
        updatedAt: Long,
    )

    @Query("DELETE FROM bookmarks WHERE id = :id")
    suspend fun delete(id: Long)
}

internal class RoomBookmarkRepository(
    private val dao: BookmarkDao,
    private val clock: () -> Long = System::currentTimeMillis,
) : BookmarkRepository {
    override fun bookmarks(query: String): Flow<List<Bookmark>> =
        dao.observe(likePattern(query)).map { rows -> rows.map { it.toBookmark() } }

    override fun folders(): Flow<List<String>> = dao.observeFolders()

    override fun isBookmarked(url: String): Flow<Boolean> = dao.observeExists(url)

    override suspend fun add(
        title: String,
        url: String,
        folderName: String?,
    ): Long {
        val now = clock()
        return dao.insert(
            BookmarkEntity(
                title = title.trim(),
                url = url.trim(),
                folderName = folderName.normalizedFolder(),
                createdAtEpochMs = now,
                updatedAtEpochMs = now,
            ),
        )
    }

    override suspend fun update(
        id: Long,
        title: String,
        url: String,
        folderName: String?,
    ) = dao.update(id, title.trim(), url.trim(), folderName.normalizedFolder(), clock())

    override suspend fun delete(id: Long) = dao.delete(id)

    private fun String?.normalizedFolder(): String? = this?.trim()?.takeIf { it.isNotEmpty() }

    private fun BookmarkEntity.toBookmark() =
        Bookmark(
            id = id,
            title = title,
            url = url,
            folderName = folderName,
            createdAtEpochMs = createdAtEpochMs,
            updatedAtEpochMs = updatedAtEpochMs,
        )
}
