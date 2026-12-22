package org.iloni.fetch.core.data.downloads

import kotlinx.coroutines.flow.Flow

enum class DownloadStatus {
    Pending,
    Running,
    Paused,
    Completed,
    Failed,
    Cancelled,
    ;

    /** Whether the download has stopped for good, so the list may forget it. */
    val isFinished: Boolean get() = this == Completed || this == Failed || this == Cancelled
}

/**
 * A download (spec: Engine and privacy). [destinationUri] is where its file is, `content://` for
 * one Fetch saved itself, or null while it has no place; [totalBytes] is -1 while unknown.
 * [systemDownloadId] is only set on downloads that earlier versions handed to Android's
 * `DownloadManager`: its id for them.
 */
data class DownloadRecord(
    val id: Long,
    val systemDownloadId: Long?,
    val url: String,
    val fileName: String,
    val mimeType: String,
    val destinationUri: String?,
    val totalBytes: Long,
    val status: DownloadStatus,
    val createdAtEpochMs: Long,
)

/** The in-app Downloads list. Local-only; the files themselves are the user's. */
interface DownloadRepository {
    /** Every download, newest first. */
    fun downloads(): Flow<List<DownloadRecord>>

    suspend fun get(id: Long): DownloadRecord?

    suspend fun findBySystemId(systemDownloadId: Long): DownloadRecord?

    /** Records a new download and returns its id. */
    suspend fun add(
        url: String,
        fileName: String,
        mimeType: String,
        totalBytes: Long = UNKNOWN_SIZE,
        systemDownloadId: Long? = null,
        destinationUri: String? = null,
        status: DownloadStatus = DownloadStatus.Pending,
    ): Long

    /** Saves [record]'s current state; does nothing if it was deleted meanwhile. */
    suspend fun update(record: DownloadRecord)

    suspend fun delete(id: Long)

    /** Forgets every download that has finished, failed or been cancelled. */
    suspend fun clearFinished()

    companion object {
        const val UNKNOWN_SIZE = -1L
    }
}
