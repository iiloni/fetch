package org.iloni.fetch.downloads

import android.app.DownloadManager
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.FileNotFoundException

/** Where a system download stands. [Missing] means the system no longer knows it. */
enum class SystemDownloadState { Pending, Running, Paused, Successful, Failed, Missing }

data class SystemDownloadInfo(
    val state: SystemDownloadState,
    val bytesSoFar: Long = 0,
    /** -1 while unknown. */
    val totalBytes: Long = -1,
    /** Where the file is, once it has a place. */
    val localUri: String? = null,
)

/**
 * Android's `DownloadManager`, for the downloads earlier versions of Fetch handed to it: they
 * finish, cancel and open as they did, and can be deleted. Fetch saves new ones itself ([DownloadStorage]). An
 * interface so the bookkeeping around it ([FetchDownloadManager]) is tested without the system
 * service. Every call is a blocking IPC to the downloads provider: call it off the main thread.
 */
interface SystemDownloadManager {
    /** Where each of [ids] stands; an id the system forgot is [SystemDownloadState.Missing]. */
    fun query(ids: Collection<Long>): Map<Long, SystemDownloadInfo>

    /**
     * Has the system forget a download and deletes what it saved, a finished file too. False if it knew none.
     */
    fun remove(id: Long): Boolean

    /** Whether the finished download's file is still there. */
    fun hasFile(id: Long): Boolean

    /** A `content://` address another app can be granted to read the finished file, or null. */
    fun fileUri(id: Long): Uri?

    /** The finished file's type as the system recorded it, or null. */
    fun fileMimeType(id: Long): String?
}

/** [SystemDownloadManager] over the platform service. */
class AndroidSystemDownloadManager(
    context: Context,
) : SystemDownloadManager {
    private val manager = context.applicationContext.getSystemService(DownloadManager::class.java)

    override fun query(ids: Collection<Long>): Map<Long, SystemDownloadInfo> {
        if (ids.isEmpty()) return emptyMap()
        val found = mutableMapOf<Long, SystemDownloadInfo>()
        manager.query(DownloadManager.Query().setFilterById(*ids.toLongArray()))?.use { cursor ->
            while (cursor.moveToNext()) {
                found[cursor.long(DownloadManager.COLUMN_ID)] = cursor.toInfo()
            }
        }
        return ids.associateWith { found[it] ?: SystemDownloadInfo(SystemDownloadState.Missing) }
    }

    override fun remove(id: Long): Boolean = manager.remove(id) > 0

    override fun hasFile(id: Long): Boolean =
        try {
            manager.openDownloadedFile(id).close()
            true
        } catch (_: FileNotFoundException) {
            false
        }

    override fun fileUri(id: Long): Uri? = manager.getUriForDownloadedFile(id)

    override fun fileMimeType(id: Long): String? = manager.getMimeTypeForDownloadedFile(id)

    private fun Cursor.toInfo(): SystemDownloadInfo =
        SystemDownloadInfo(
            state =
                when (int(DownloadManager.COLUMN_STATUS)) {
                    DownloadManager.STATUS_PENDING -> SystemDownloadState.Pending
                    DownloadManager.STATUS_RUNNING -> SystemDownloadState.Running
                    DownloadManager.STATUS_PAUSED -> SystemDownloadState.Paused
                    DownloadManager.STATUS_SUCCESSFUL -> SystemDownloadState.Successful
                    else -> SystemDownloadState.Failed
                },
            bytesSoFar = long(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR),
            totalBytes = long(DownloadManager.COLUMN_TOTAL_SIZE_BYTES),
            localUri = string(DownloadManager.COLUMN_LOCAL_URI),
        )
}

// The provider fills every column it lists; a column it lacks reads as unknown.
private fun Cursor.long(column: String): Long = getColumnIndex(column).let { if (it < 0) -1 else getLong(it) }

private fun Cursor.int(column: String): Int = getColumnIndex(column).let { if (it < 0) -1 else getInt(it) }

private fun Cursor.string(column: String): String? = getColumnIndex(column).let { if (it < 0) null else getString(it) }
