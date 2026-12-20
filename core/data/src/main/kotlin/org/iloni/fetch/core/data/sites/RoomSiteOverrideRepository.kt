package org.iloni.fetch.core.data.sites

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Entity(tableName = "site_overrides")
internal data class SiteOverrideEntity(
    @PrimaryKey val origin: String,
    @ColumnInfo(name = "desktop_mode") val desktopMode: Boolean?,
    @ColumnInfo(name = "updated_at") val updatedAtEpochMs: Long,
)

@Dao
internal interface SiteOverrideDao {
    @Query("SELECT * FROM site_overrides ORDER BY updated_at DESC, origin")
    fun observeAll(): Flow<List<SiteOverrideEntity>>

    @Query("SELECT * FROM site_overrides WHERE origin = :origin")
    fun observe(origin: String): Flow<SiteOverrideEntity?>

    @Upsert
    suspend fun upsert(entity: SiteOverrideEntity)

    @Query("DELETE FROM site_overrides WHERE origin = :origin")
    suspend fun delete(origin: String)

    @Query("DELETE FROM site_overrides")
    suspend fun deleteAll()
}

internal class RoomSiteOverrideRepository(
    private val dao: SiteOverrideDao,
    private val clock: () -> Long = System::currentTimeMillis,
) : SiteOverrideRepository {
    override fun overrides(): Flow<List<SiteOverride>> = dao.observeAll().map { rows -> rows.map { it.toOverride() } }

    override fun override(origin: String): Flow<SiteOverride?> = dao.observe(origin).map { it?.toOverride() }

    override suspend fun setDesktopMode(
        origin: String,
        desktopMode: Boolean?,
    ) {
        // desktop_mode is the only setting so far; once there are more, null clears just it.
        if (desktopMode == null) {
            dao.delete(origin)
        } else {
            dao.upsert(SiteOverrideEntity(origin = origin, desktopMode = desktopMode, updatedAtEpochMs = clock()))
        }
    }

    override suspend fun clear(origin: String) = dao.delete(origin)

    override suspend fun clearAll() = dao.deleteAll()

    private fun SiteOverrideEntity.toOverride() = SiteOverride(origin, desktopMode, updatedAtEpochMs)
}
