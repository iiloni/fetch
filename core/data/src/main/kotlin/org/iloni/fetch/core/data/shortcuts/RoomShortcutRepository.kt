package org.iloni.fetch.core.data.shortcuts

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Entity(tableName = "pinned_shortcuts", indices = [Index("position")])
internal data class PinnedShortcutEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val url: String,
    val position: Int,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

@Dao
internal abstract class PinnedShortcutDao {
    @Query("SELECT * FROM pinned_shortcuts ORDER BY position, id")
    abstract fun observeAll(): Flow<List<PinnedShortcutEntity>>

    @Query("SELECT COALESCE(MAX(position) + 1, 0) FROM pinned_shortcuts")
    protected abstract suspend fun nextPosition(): Int

    @Insert
    protected abstract suspend fun insert(entity: PinnedShortcutEntity): Long

    @Query("DELETE FROM pinned_shortcuts WHERE id = :id")
    abstract suspend fun delete(id: Long)

    @Query("DELETE FROM pinned_shortcuts WHERE url = :url")
    abstract suspend fun deleteUrl(url: String)

    @Query("SELECT EXISTS(SELECT 1 FROM pinned_shortcuts WHERE url = :url)")
    protected abstract suspend fun isPinned(url: String): Boolean

    @Transaction
    open suspend fun append(
        title: String,
        url: String,
        createdAt: Long,
    ): Long = insert(PinnedShortcutEntity(title = title, url = url, position = nextPosition(), createdAt = createdAt))

    @Transaction
    open suspend fun appendIfAbsent(
        title: String,
        url: String,
        createdAt: Long,
    ) {
        if (!isPinned(url)) append(title, url, createdAt)
    }
}

internal class RoomShortcutRepository(
    private val dao: PinnedShortcutDao,
    private val clock: () -> Long = System::currentTimeMillis,
) : ShortcutRepository {
    override fun shortcuts(): Flow<List<PinnedShortcut>> =
        dao.observeAll().map { rows ->
            rows.map { PinnedShortcut(id = it.id, title = it.title, url = it.url, position = it.position) }
        }

    override suspend fun pin(
        title: String,
        url: String,
    ): Long = dao.append(title, url, clock())

    override suspend fun unpin(id: Long) = dao.delete(id)

    override suspend fun setPinned(
        title: String,
        url: String,
        pinned: Boolean,
    ) {
        if (pinned) dao.appendIfAbsent(title, url, clock()) else dao.deleteUrl(url)
    }
}
