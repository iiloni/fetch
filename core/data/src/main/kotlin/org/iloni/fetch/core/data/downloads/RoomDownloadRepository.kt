package org.iloni.fetch.core.data.downloads

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Entity(tableName = "download_records", indices = [Index("system_download_id")])
internal data class DownloadRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "system_download_id") val systemDownloadId: Long?,
    val url: String,
    @ColumnInfo(name = "file_name") val fileName: String,
    @ColumnInfo(name = "mime_type") val mimeType: String,
    @ColumnInfo(name = "destination_uri") val destinationUri: String?,
    @ColumnInfo(name = "total_bytes") val totalBytes: Long,
    /** A [DownloadStatus] name; stored as text so reordering the enum cannot corrupt rows. */
    val status: String,
    @ColumnInfo(name = "created_at") val createdAtEpochMs: Long,
)

@Dao
internal interface DownloadRecordDao {
    @Query("SELECT * FROM download_records ORDER BY created_at DESC, id DESC")
    fun observeAll(): Flow<List<DownloadRecordEntity>>

    @Query("SELECT * FROM download_records WHERE id = :id")
    suspend fun get(id: Long): DownloadRecordEntity?

    @Query("SELECT * FROM download_records WHERE system_download_id = :systemDownloadId LIMIT 1")
    suspend fun findBySystemId(systemDownloadId: Long): DownloadRecordEntity?

    @Insert
    suspend fun insert(entity: DownloadRecordEntity): Long

    @Update
    suspend fun update(entity: DownloadRecordEntity)

    @Query("DELETE FROM download_records WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM download_records WHERE status IN (:statuses)")
    suspend fun deleteWithStatus(statuses: List<String>)
}

internal class RoomDownloadRepository(
    private val dao: DownloadRecordDao,
    private val clock: () -> Long = System::currentTimeMillis,
) : DownloadRepository {
    override fun downloads(): Flow<List<DownloadRecord>> = dao.observeAll().map { rows -> rows.map { it.toRecord() } }

    override suspend fun get(id: Long): DownloadRecord? = dao.get(id)?.toRecord()

    override suspend fun findBySystemId(systemDownloadId: Long): DownloadRecord? =
        dao.findBySystemId(systemDownloadId)?.toRecord()

    override suspend fun add(
        url: String,
        fileName: String,
        mimeType: String,
        totalBytes: Long,
        systemDownloadId: Long?,
        destinationUri: String?,
        status: DownloadStatus,
    ): Long =
        dao.insert(
            DownloadRecordEntity(
                systemDownloadId = systemDownloadId,
                url = url,
                fileName = fileName,
                mimeType = mimeType,
                destinationUri = destinationUri,
                totalBytes = totalBytes,
                status = status.name,
                createdAtEpochMs = clock(),
            ),
        )

    override suspend fun update(record: DownloadRecord) = dao.update(record.toEntity())

    override suspend fun delete(id: Long) = dao.delete(id)

    override suspend fun clearFinished() =
        dao.deleteWithStatus(
            DownloadStatus.entries
                .filter {
                    it.isFinished
                }.map { it.name },
        )

    private fun DownloadRecordEntity.toRecord() =
        DownloadRecord(
            id = id,
            systemDownloadId = systemDownloadId,
            url = url,
            fileName = fileName,
            mimeType = mimeType,
            destinationUri = destinationUri,
            totalBytes = totalBytes,
            // A status written by a newer version reads as Failed: the list can still show
            // and clear it, and nothing tries to resume it.
            status = DownloadStatus.entries.firstOrNull { it.name == status } ?: DownloadStatus.Failed,
            createdAtEpochMs = createdAtEpochMs,
        )

    private fun DownloadRecord.toEntity() =
        DownloadRecordEntity(
            id = id,
            systemDownloadId = systemDownloadId,
            url = url,
            fileName = fileName,
            mimeType = mimeType,
            destinationUri = destinationUri,
            totalBytes = totalBytes,
            status = status.name,
            createdAtEpochMs = createdAtEpochMs,
        )
}
