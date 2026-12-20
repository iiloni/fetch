package org.iloni.fetch.core.data.history

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.iloni.fetch.core.data.likePattern

@Entity(
    tableName = "history_entries",
    indices = [Index("url", unique = true), Index("visited_at")],
)
internal data class HistoryEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val url: String,
    val title: String,
    @ColumnInfo(name = "visited_at") val visitedAtEpochMs: Long,
    @ColumnInfo(name = "visit_count") val visitCount: Int,
)

@Dao
internal abstract class HistoryDao {
    @Query(
        """
        SELECT * FROM history_entries
        WHERE title LIKE :pattern ESCAPE '\' OR url LIKE :pattern ESCAPE '\'
        ORDER BY visited_at DESC, id DESC
        LIMIT :limit
        """,
    )
    abstract fun observe(
        pattern: String,
        limit: Int,
    ): Flow<List<HistoryEntryEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun insertIfAbsent(entity: HistoryEntryEntity): Long

    @Query(
        """
        UPDATE history_entries
        SET visit_count = visit_count + 1,
            visited_at = MAX(visited_at, :visitedAt),
            title = CASE WHEN :title = '' THEN title ELSE :title END
        WHERE url = :url
        """,
    )
    protected abstract suspend fun revisit(
        url: String,
        title: String,
        visitedAt: Long,
    )

    @Query("UPDATE history_entries SET title = :title WHERE url = :url")
    abstract suspend fun updateTitle(
        url: String,
        title: String,
    )

    @Query("DELETE FROM history_entries WHERE id = :id")
    abstract suspend fun delete(id: Long)

    @Query("DELETE FROM history_entries WHERE visited_at >= :epochMs")
    abstract suspend fun deleteSince(epochMs: Long)

    @Query("DELETE FROM history_entries")
    abstract suspend fun deleteAll()

    @Transaction
    open suspend fun recordVisit(
        url: String,
        title: String,
        visitedAt: Long,
    ) {
        val inserted =
            insertIfAbsent(HistoryEntryEntity(url = url, title = title, visitedAtEpochMs = visitedAt, visitCount = 1))
        if (inserted == -1L) revisit(url, title, visitedAt)
    }
}

internal class RoomHistoryRepository(
    private val dao: HistoryDao,
    private val clock: () -> Long = System::currentTimeMillis,
) : HistoryRepository {
    override fun entries(
        query: String,
        limit: Int,
    ): Flow<List<HistoryEntry>> =
        dao.observe(likePattern(query), limit.coerceAtLeast(0)).map { rows ->
            rows.map { HistoryEntry(it.id, it.url, it.title, it.visitedAtEpochMs, it.visitCount) }
        }

    override suspend fun recordVisit(
        url: String,
        title: String,
        visitedAtEpochMs: Long?,
    ) = dao.recordVisit(url, title.trim(), visitedAtEpochMs ?: clock())

    override suspend fun updateTitle(
        url: String,
        title: String,
    ) {
        val trimmed = title.trim()
        if (trimmed.isNotEmpty()) dao.updateTitle(url, trimmed)
    }

    override suspend fun delete(id: Long) = dao.delete(id)

    override suspend fun clearSince(epochMs: Long) = dao.deleteSince(epochMs)

    override suspend fun clearAll() = dao.deleteAll()
}
