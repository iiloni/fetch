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
    @ColumnInfo(name = "group_id") val groupId: String?,
    @ColumnInfo(name = "is_pinned", defaultValue = "0") val isPinned: Boolean,
)

@Entity(tableName = "tab_groups")
internal data class TabGroupEntity(
    @PrimaryKey val id: String,
    val name: String,
    val color: String,
    @ColumnInfo(name = "is_collapsed") val isCollapsed: Boolean,
    @ColumnInfo(name = "updated_at") val updatedAtEpochMs: Long,
)

@Dao
internal abstract class SavedTabDao {
    @Query("SELECT * FROM saved_tabs ORDER BY position, id")
    abstract fun observeAll(): Flow<List<SavedTabEntity>>

    @Query("SELECT * FROM saved_tabs ORDER BY position, id")
    abstract suspend fun getAll(): List<SavedTabEntity>

    @Query("SELECT * FROM tab_groups ORDER BY id")
    abstract fun observeGroups(): Flow<List<TabGroupEntity>>

    @Query("SELECT * FROM tab_groups ORDER BY id")
    abstract suspend fun getGroups(): List<TabGroupEntity>

    @Upsert
    abstract suspend fun upsert(entity: SavedTabEntity)

    @Upsert
    abstract suspend fun upsertGroup(entity: TabGroupEntity)

    @Insert
    protected abstract suspend fun insertAll(entities: List<SavedTabEntity>)

    @Insert
    protected abstract suspend fun insertGroups(entities: List<TabGroupEntity>)

    @Query("UPDATE saved_tabs SET is_active = 0 WHERE id != :id")
    protected abstract suspend fun deactivateAllBut(id: String)

    @Query("DELETE FROM saved_tabs WHERE id = :id")
    abstract suspend fun delete(id: String)

    @Query("DELETE FROM saved_tabs")
    protected abstract suspend fun deleteTabs()

    @Query("DELETE FROM tab_groups")
    protected abstract suspend fun deleteGroups()

    @Transaction
    open suspend fun deleteAll() {
        deleteTabs()
        deleteGroups()
    }

    @Transaction
    open suspend fun replaceAll(
        entities: List<SavedTabEntity>,
        groups: List<TabGroupEntity>,
    ) {
        deleteAll()
        insertGroups(groups)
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

    override fun groups(): Flow<List<SavedTabGroup>> = dao.observeGroups().map { rows -> rows.map { it.toGroup() } }

    override suspend fun restoreGroups(): List<SavedTabGroup> = dao.getGroups().map { it.toGroup() }

    override suspend fun replaceAll(
        tabs: List<SavedTab>,
        groups: List<SavedTabGroup>,
    ) {
        require(tabs.count { it.isActive } <= 1) { "At most one saved tab may be active" }
        val known = groups.map { it.id }.toSet()
        require(tabs.all { it.groupId == null || it.groupId in known }) { "A saved tab's group must be saved with it" }
        dao.replaceAll(
            tabs.mapIndexed { index, tab -> tab.copy(position = index).toEntity() },
            groups.map { it.toEntity() },
        )
    }

    override suspend fun save(tab: SavedTab) = dao.save(tab.toEntity())

    override suspend fun saveGroup(group: SavedTabGroup) = dao.upsertGroup(group.toEntity())

    override suspend fun remove(id: String) = dao.delete(id)

    override suspend fun clear() = dao.deleteAll()

    private fun SavedTabEntity.toTab() =
        SavedTab(
            id = id,
            url = url,
            title = title,
            position = position,
            isActive = isActive,
            sessionStateJson = sessionStateJson,
            thumbnailPath = thumbnailPath,
            updatedAtEpochMs = updatedAtEpochMs,
            groupId = groupId,
            isPinned = isPinned,
        )

    private fun SavedTab.toEntity() =
        SavedTabEntity(
            id = id,
            url = url,
            title = title,
            position = position,
            isActive = isActive,
            sessionStateJson = sessionStateJson,
            thumbnailPath = thumbnailPath,
            updatedAtEpochMs = updatedAtEpochMs,
            groupId = groupId,
            isPinned = isPinned,
        )

    private fun TabGroupEntity.toGroup() =
        SavedTabGroup(id, name, TabGroupColor.of(color), isCollapsed, updatedAtEpochMs)

    private fun SavedTabGroup.toEntity() = TabGroupEntity(id, name, color.name, isCollapsed, updatedAtEpochMs)
}
