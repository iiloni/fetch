package org.iloni.fetch.downloads

import android.net.Uri
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import org.iloni.fetch.core.data.downloads.DownloadRecord
import org.iloni.fetch.core.data.downloads.DownloadRepository
import org.iloni.fetch.core.data.downloads.DownloadStatus
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicInteger

/** Android's download manager, with what earlier versions left to it: the test sets each one's state. */
class FakeSystemDownloadManager : SystemDownloadManager {
    val removed = mutableListOf<Long>()

    /** Finished downloads whose files the user has deleted, and whether the system refuses to remove any. */
    val withoutFile = mutableSetOf<Long>()
    var refusesToRemove = false
    val states = mutableMapOf<Long, SystemDownloadInfo>()
    var queries = 0
        private set

    override fun query(ids: Collection<Long>): Map<Long, SystemDownloadInfo> {
        queries++
        return ids.associateWith { states[it] ?: SystemDownloadInfo(SystemDownloadState.Missing) }
    }

    override fun remove(id: Long): Boolean {
        if (refusesToRemove) return false
        removed += id
        return states.remove(id) != null
    }

    override fun hasFile(id: Long): Boolean = states[id] != null && id !in withoutFile

    override fun fileUri(id: Long): Uri? {
        val finished = states[id]?.state == SystemDownloadState.Successful
        return if (finished) Uri.parse("content://downloads/all_downloads/$id") else null
    }

    override fun fileMimeType(id: Long): String? = if (states[id] != null) "application/pdf" else null
}

/**
 * The Downloads folder in memory. Safe to use from the test's thread and those of several downloads
 * at once: like the real one, it never gives two files the same address.
 */
class FakeDownloadStorage : DownloadStorage {
    class SavedFile(
        var name: String,
    ) {
        val bytes = ByteArrayOutputStream()

        @Volatile var isPending = true
    }

    val files = ConcurrentHashMap<Uri, SavedFile>()
    var refuseToCreate: Exception? = null
    var refuseToPublish: Exception? = null
    var refuseToDelete: Exception? = null
    var refuseToRename: Exception? = null

    /** The name a published or renamed file ends up with, when not the one asked for. */
    var publishedName: String? = null

    /** Run in the middle of those calls, for what may happen meanwhile. */
    var onPublish: () -> Unit = {}
    var onSizeOf: () -> Unit = {}

    /** Writing past this many bytes fails, as on a full disk. */
    var capacity = Int.MAX_VALUE
    private val nextId = AtomicInteger(1)

    fun add(
        name: String,
        content: String,
        isPending: Boolean,
    ): Uri {
        val uri = Uri.parse("content://media/external_primary/downloads/${nextId.getAndIncrement()}")
        files[uri] = SavedFile(name).also { it.bytes.write(content.toByteArray()) }.also { it.isPending = isPending }
        return uri
    }

    override fun create(fileName: String): Uri {
        refuseToCreate?.let { throw it }
        return add(fileName, "", isPending = true)
    }

    override fun open(uri: Uri): OutputStream {
        val file = files[uri] ?: throw FileNotFoundException()
        return object : OutputStream() {
            override fun write(byte: Int) = write(byteArrayOf(byte.toByte()), 0, 1)

            override fun write(
                block: ByteArray,
                offset: Int,
                length: Int,
            ) {
                if (file.bytes.size() + length > capacity) throw IOException("No space left on device")
                file.bytes.write(block, offset, length)
            }
        }
    }

    override fun publish(uri: Uri): String? {
        refuseToPublish?.let { throw it }
        onPublish()
        (files[uri] ?: throw FileNotFoundException()).isPending = false
        return publishedName
    }

    override fun delete(uri: Uri) {
        files.remove(uri)
    }

    /** Files whose address leads to another by now. */
    val replaced = mutableSetOf<Uri>()

    override fun isThere(file: ListedFile): Boolean = sizeOf(file.uri) != null && file.uri !in replaced

    override fun deleteFinished(file: ListedFile): Boolean {
        refuseToDelete?.let { throw it }
        val isThere = files[file.uri]?.isPending == false && file.uri !in replaced
        if (isThere) files.remove(file.uri)
        return isThere
    }

    override fun rename(
        file: ListedFile,
        newName: String,
    ): String? {
        refuseToRename?.let { throw it }
        val saved = files[file.uri]?.takeUnless { it.isPending } ?: return null
        saved.name = publishedName ?: newName
        return saved.name
    }

    override fun deleteUnfinished() {
        files.values.removeIf { it.isPending }
    }

    override fun sizeOf(uri: Uri): Long? {
        onSizeOf()
        return files[uri]
            ?.takeUnless { it.isPending }
            ?.bytes
            ?.size()
            ?.toLong()
    }
}

/** A whole response's bytes, which says whether it was closed. */
class TestBody(
    content: String,
) : ByteArrayInputStream(content.toByteArray()) {
    @Volatile var isClosed = false
        private set

    override fun close() {
        isClosed = true
    }
}

/**
 * A response still arriving, with the engine's own habits: a read waits for bytes and closing the
 * stream does not wake it, an interrupt does nothing to it, and its single-byte `read()` is useless.
 */
class ArrivingBody : InputStream() {
    private val arrived = LinkedBlockingQueue<Any>()

    @Volatile var isClosed = false
        private set

    fun send(content: String) {
        arrived.put(content.toByteArray())
    }

    fun end() {
        arrived.put(END)
    }

    fun breakOff() {
        arrived.put(IOException("Unknown error"))
    }

    override fun read(): Int = error("the engine's read() does not return a byte")

    override fun read(
        block: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        if (isClosed) throw IOException("Stream is closed")
        val next = takeUninterrupted()
        if (next is IOException) throw next
        if (next === END) return -1
        val bytes = next as ByteArray
        check(bytes.size <= length)
        bytes.copyInto(block, offset)
        return bytes.size
    }

    private fun takeUninterrupted(): Any {
        while (true) {
            try {
                return arrived.take()
            } catch (_: InterruptedException) {
                // As the engine's stream does: back to waiting.
            }
        }
    }

    override fun close() {
        isClosed = true
    }

    private companion object {
        val END = Any()
    }
}

/** The downloads list in memory, behaving like the Room repository. */
class InMemoryDownloadRepository(
    private val clock: () -> Long = { 0L },
) : DownloadRepository {
    val records = MutableStateFlow<List<DownloadRecord>>(emptyList())
    private var nextId = 1L
    var refuseToDelete: Exception? = null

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
        refuseToDelete?.let { throw it }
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
