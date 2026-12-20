package org.iloni.fetch.downloads

import android.net.Uri
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import org.iloni.fetch.core.data.downloads.DownloadRecord
import org.iloni.fetch.core.data.downloads.DownloadRepository
import org.iloni.fetch.core.data.downloads.DownloadStatus

/** Android's download manager in memory: the test sets each download's state. */
class FakeSystemDownloadManager : SystemDownloadManager {
    val enqueued = mutableListOf<SystemDownloadSpec>()
    val removed = mutableListOf<Long>()
    val states = mutableMapOf<Long, SystemDownloadInfo>()
    var refuse: Exception? = null
    var queries = 0
        private set
    private var nextId = 100L

    override fun enqueue(spec: SystemDownloadSpec): Long {
        refuse?.let { throw it }
        enqueued += spec
        return nextId++.also { states[it] = SystemDownloadInfo(SystemDownloadState.Pending) }
    }

    override fun query(ids: Collection<Long>): Map<Long, SystemDownloadInfo> {
        queries++
        return ids.associateWith { states[it] ?: SystemDownloadInfo(SystemDownloadState.Missing) }
    }

    override fun remove(id: Long) {
        removed += id
        states.remove(id)
    }

    override fun fileUri(id: Long): Uri? {
        val finished = states[id]?.state == SystemDownloadState.Successful
        return if (finished) Uri.parse("content://downloads/all_downloads/$id") else null
    }

    override fun fileMimeType(id: Long): String? = if (states[id] != null) "application/pdf" else null
}

/** The downloads list in memory, behaving like the Room repository. */
class InMemoryDownloadRepository(
    private val clock: () -> Long = { 0L },
) : DownloadRepository {
    val records = MutableStateFlow<List<DownloadRecord>>(emptyList())
    private var nextId = 1L

    override fun downloads(): Flow<List<DownloadRecord>> =
        records.map { list ->
            list.sortedWith(compareByDescending<DownloadRecord> { it.createdAtEpochMs }.thenByDescending { it.id })
        }

    override suspend fun get(id: Long): DownloadRecord? = records.value.firstOrNull { it.id == id }

    override suspend fun findBySystemId(systemDownloadId: Long): DownloadRecord? =
        records.value.firstOrNull { it.systemDownloadId == systemDownloadId }

    override suspend fun add(
        url: String,
        fileName: String,
        mimeType: String,
        totalBytes: Long,
        systemDownloadId: Long?,
        destinationUri: String?,
        status: DownloadStatus,
    ): Long {
        val id = nextId++
        records.update {
            it +
                DownloadRecord(
                    id,
                    systemDownloadId,
                    url,
                    fileName,
                    mimeType,
                    destinationUri,
                    totalBytes,
                    status,
                    clock(),
                )
        }
        return id
    }

    override suspend fun update(record: DownloadRecord) {
        records.update { list -> list.map { if (it.id == record.id) record else it } }
    }

    override suspend fun delete(id: Long) {
        records.update { list -> list.filterNot { it.id == id } }
    }

    override suspend fun clearFinished() {
        records.update { list -> list.filterNot { it.status.isFinished } }
    }
}

/** A small, fixed table of file types. */
object TestFileTypes : FileTypes {
    private val byType = mapOf("application/pdf" to "pdf", "image/png" to "png", "text/plain" to "txt")

    override fun extensionFor(mimeType: String): String? = byType[mimeType]

    override fun mimeTypeFor(extension: String): String? = byType.entries.firstOrNull { it.value == extension }?.key
}
