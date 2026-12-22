package org.iloni.fetch.core.data.sites

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Entity(tableName = "site_overrides")
internal data class SiteOverrideEntity(
    @PrimaryKey val origin: String,
    @ColumnInfo(name = "desktop_mode") val desktopMode: Boolean?,
    @ColumnInfo(name = "updated_at") val updatedAtEpochMs: Long,
    @ColumnInfo(name = "dark_pages") val darkPages: Boolean? = null,
    val camera: Boolean? = null,
    val microphone: Boolean? = null,
) {
    val hasChoice: Boolean
        get() = desktopMode != null || darkPages != null || camera != null || microphone != null
}

@Dao
internal interface SiteOverrideDao {
    @Query("SELECT * FROM site_overrides ORDER BY updated_at DESC, origin")
    fun observeAll(): Flow<List<SiteOverrideEntity>>

    @Query("SELECT * FROM site_overrides WHERE origin = :origin")
    fun observe(origin: String): Flow<SiteOverrideEntity?>

    @Query("SELECT * FROM site_overrides WHERE origin = :origin")
    suspend fun find(origin: String): SiteOverrideEntity?

    /** Changes one of [origin]'s choices and keeps the others; without any left, the row goes. */
    @Transaction
    suspend fun change(
        origin: String,
        updatedAtEpochMs: Long,
        change: (SiteOverrideEntity) -> SiteOverrideEntity,
    ) {
        val before = find(origin) ?: SiteOverrideEntity(origin, desktopMode = null, updatedAtEpochMs)
        val after = change(before).copy(updatedAtEpochMs = updatedAtEpochMs)
        if (after.hasChoice) upsert(after) else delete(origin)
    }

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
    ) = dao.change(origin, clock()) { it.copy(desktopMode = desktopMode) }

    override suspend fun setDarkPages(
        origin: String,
        darkPages: Boolean?,
    ) = dao.change(origin, clock()) { it.copy(darkPages = darkPages) }

    override suspend fun setCamera(
        origin: String,
        allowed: Boolean?,
    ) = dao.change(origin, clock()) { it.copy(camera = allowed) }

    override suspend fun setMicrophone(
        origin: String,
        allowed: Boolean?,
    ) = dao.change(origin, clock()) { it.copy(microphone = allowed) }

    override suspend fun clear(origin: String) = dao.delete(origin)

    override suspend fun clearAll() = dao.deleteAll()

    private fun SiteOverrideEntity.toOverride() =
        SiteOverride(origin, desktopMode, updatedAtEpochMs, darkPages, camera, microphone)
}
