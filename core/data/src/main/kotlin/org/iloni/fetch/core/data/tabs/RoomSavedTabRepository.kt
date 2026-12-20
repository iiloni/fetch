package org.iloni.fetch.core.data.tabs

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Entity(tableName = "saved_tabs", indices = [Index("position")])
internal data class SavedTabEntity(
    @PrimaryKey val id: String,
    val url: String,
    val title: String,
    val position: Int,
    @ColumnInfo(name = "is_active") val isActive: Boolean,
    @ColumnInfo(name = "session_state_json") val sessionStateJson: String?,
    @ColumnInfo(name = "thumbnail_path") val thumbnailPath: String?,
    @ColumnInfo(name = "updated_at") val updatedAtEpochMs: Long,
)

@Dao
internal abstract class SavedTabDao {
    @Query("SELECT * FROM saved_tabs ORDER BY position, id")
    abstract fun observeAll(): Flow<List<SavedTabEntity>>

    @Query("SELECT * FROM saved_tabs ORDER BY position, id")
    abstract suspend fun getAll(): List<SavedTabEntity>

    @Upsert
    abstract suspend fun upsert(entity: SavedTabEntity)

    @Insert
    protected abstract suspend fun insertAll(entities: List<SavedTabEntity>)

    @Query("UPDATE saved_tabs SET is_active = 0 WHERE id != :id")
    protected abstract suspend fun deactivateAllBut(id: String)

    @Query("DELETE FROM saved_tabs WHERE id = :id")
    abstract suspend fun delete(id: String)

    @Query("DELETE FROM saved_tabs")
    abstract suspend fun deleteAll()

    @Transaction
    open suspend fun replaceAll(entities: List<SavedTabEntity>) {
        deleteAll()
        insertAll(entities)
    }

    @Transaction
    open suspend fun save(entity: SavedTabEntity) {
        upsert(entity)
        if (entity.isActive) deactivateAllBut(entity.id)
    }
}

internal class RoomSavedTabRepository(
    private val dao: SavedTabDao,
) : SavedTabRepository {
    override fun tabs(): Flow<List<SavedTab>> = dao.observeAll().map { rows -> rows.map { it.toTab() } }

    override suspend fun restore(): List<SavedTab> = dao.getAll().map { it.toTab() }

    override suspend fun replaceAll(tabs: List<SavedTab>) {
        require(tabs.count { it.isActive } <= 1) { "At most one saved tab may be active" }
        dao.replaceAll(tabs.mapIndexed { index, tab -> tab.copy(position = index).toEntity() })
    }

    override suspend fun save(tab: SavedTab) = dao.save(tab.toEntity())

    override suspend fun remove(id: String) = dao.delete(id)

    override suspend fun clear() = dao.deleteAll()

    private fun SavedTabEntity.toTab() =
        SavedTab(id, url, title, position, isActive, sessionStateJson, thumbnailPath, updatedAtEpochMs)

    private fun SavedTab.toEntity() =
        SavedTabEntity(id, url, title, position, isActive, sessionStateJson, thumbnailPath, updatedAtEpochMs)
}
