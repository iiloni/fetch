package org.iloni.fetch.downloads

import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.iloni.fetch.core.data.downloads.DownloadRecord
import org.iloni.fetch.core.data.downloads.DownloadRepository
import org.iloni.fetch.core.data.downloads.DownloadStatus
import org.iloni.fetch.core.engine.DownloadRequest

/** A download as the Downloads list shows it. */
data class DownloadItem(
    /** The record's id; negative for a private download, which has no record. */
    val id: Long,
    val fileName: String,
    val mimeType: String,
    val status: DownloadStatus,
    /** -1 while unknown. */
    val totalBytes: Long,
    /** What has arrived so far, while Fetch is watching; -1 when not known. */
    val bytesSoFar: Long = -1,
    val isPrivate: Boolean = false,
    val createdAtEpochMs: Long = 0,
    internal val systemDownloadId: Long? = null,
)

/** What the screen tells the user after a download was asked for. */
sealed interface DownloadNotice {
    val fileName: String

    data class Started(
        override val fileName: String,
    ) : DownloadNotice

    /** The system refused it (no storage, a disabled download manager). */
    data class Failed(
        override val fileName: String,
    ) : DownloadNotice

    /** Not a web address (`blob:`, `data:`): the system cannot fetch it. */
    data class Unsupported(
        override val fileName: String,
    ) : DownloadNotice
}

/**
 * Fetch's downloads (spec: Downloads): asks the user before a page's download starts, hands it
 * to Android's `DownloadManager` ([system]), and keeps the Downloads list in step with it.
 *
 * A regular tab's download is recorded in [repository]. A private tab's is kept only in
 * memory, until [forgetPrivate] at the end of private browsing, so Fetch writes nothing about
 * it; its file, like any download, stays in the Downloads folder, and the system's own
 * download list knows its address.
 *
 * The system reports progress to whoever asks, so the list asks: [refresh] when it is shown
 * and on launch, and every second while it stays open ([track]). Methods must be called on
 * the main thread; [scope] runs there too.
 */
class FetchDownloadManager(
    private val system: SystemDownloadManager,
    private val repository: DownloadRepository,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val types: FileTypes = FileTypes.Android,
    private val clock: () -> Long = System::currentTimeMillis,
    private val onError: (String, Throwable) -> Unit = { message, error -> Log.w(LOG_TAG, message, error) },
) {
    private val waiting = ArrayDeque<DownloadRequest>()
    private val mutablePending = MutableStateFlow<DownloadRequest?>(null)

    /** The oldest download waiting for the user to confirm it, or null. */
    val pending: StateFlow<DownloadRequest?> = mutablePending.asStateFlow()

    private val mutableNotices =
        MutableSharedFlow<DownloadNotice>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Short confirmations for the screen to show, such as a download starting. */
    val notices: SharedFlow<DownloadNotice> = mutableNotices.asSharedFlow()

    private val privateItems = MutableStateFlow<List<DownloadItem>>(emptyList())
    private var nextPrivateId = -1L
    private val progress = MutableStateFlow<Map<Long, Long>>(emptyMap())
    private val refreshLock = Mutex()

    /** Every download, newest first, private ones included while private browsing lasts. */
    val items: Flow<List<DownloadItem>> =
        combine(repository.downloads(), privateItems, progress) { records, privates, arrived ->
            (privates + records.map { it.toItem() })
                .map { item -> item.systemDownloadId?.let(arrived::get)?.let { item.copy(bytesSoFar = it) } ?: item }
                .sortedWith(compareByDescending<DownloadItem> { it.createdAtEpochMs }.thenByDescending { it.id })
        }

    /**
     * A page asked to download [suggested]. Its name is made safe first, so the user confirms
     * the name that will be saved. It waits for the user unless the page already asked them;
     * no more than [MAX_WAITING] requests wait at once, and never the same address twice. A
     * download the system cannot fetch is refused at once.
     */
    fun request(suggested: DownloadRequest) {
        val request = suggested.cleaned()
        if (!request.isFetchable) {
            mutableNotices.tryEmit(DownloadNotice.Unsupported(request.fileName))
            return
        }
        if (request.skipConfirmation) {
            start(request)
            return
        }
        if (waiting.size >= MAX_WAITING || waiting.any { it.url == request.url }) return
        waiting.addLast(request)
        publish()
    }

    /** The user chose to download [request]. */
    fun confirm(request: DownloadRequest) {
        if (!waiting.remove(request)) return
        publish()
        start(request)
    }

    /** The user declined [request]. */
    fun decline(request: DownloadRequest) {
        if (waiting.remove(request)) publish()
    }

    /** Private browsing ended: its downloads leave the list (their files stay). */
    fun forgetPrivate() {
        waiting.removeAll { it.isPrivate }
        publish()
        privateItems.value = emptyList()
    }

    /**
     * Brings every unfinished download up to date with the system: progress, completion,
     * failure, or a download the user removed from the system's list, which counts as
     * cancelled.
     */
    suspend fun refresh() {
        refreshLock.withLock {
            val records =
                try {
                    repository.downloads().first().filter { !it.status.isFinished && it.systemDownloadId != null }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onError("Could not read downloads", e)
                    emptyList()
                }
            val privates = privateItems.value.filter { !it.status.isFinished && it.systemDownloadId != null }
            val ids = records.mapNotNull { it.systemDownloadId } + privates.mapNotNull { it.systemDownloadId }
            if (ids.isEmpty()) {
                progress.value = emptyMap()
                return
            }
            val infos =
                try {
                    withContext(io) { system.query(ids) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onError("Could not query downloads", e)
                    return
                }
            progress.value =
                infos.filterValues { it.state != SystemDownloadState.Missing && it.bytesSoFar >= 0 }.mapValues {
                    it.value.bytesSoFar
                }
            for (record in records) {
                val info = infos[record.systemDownloadId] ?: continue
                val updated = record.updatedWith(info)
                if (updated != record) write { repository.update(updated) }
            }
            privateItems.update { items ->
                items.map { item ->
                    val info = item.systemDownloadId?.let(infos::get)
                    if (info == null || item.status.isFinished) item else item.updatedWith(info)
                }
            }
        }
    }

    /** Keeps the list current while it is shown: run it for as long as the list is open. */
    suspend fun track(intervalMs: Long = TRACK_INTERVAL_MS) {
        while (true) {
            refresh()
            delay(intervalMs)
        }
    }

    /**
     * Stops an unfinished download and deletes what it saved; the entry stays as cancelled. A
     * download that finished meanwhile is kept, and shows as done.
     */
    fun cancel(item: DownloadItem) {
        if (item.status.isFinished) return
        scope.launch {
            // Under the refresh's lock, so a refresh already running cannot write the old state back.
            refreshLock.withLock { setStatus(item, stopSystemDownload(item)) }
        }
    }

    /**
     * Removes [item] from the list. An unfinished download is cancelled first; a finished
     * file stays in the Downloads folder, since it is the user's.
     */
    fun remove(item: DownloadItem) {
        scope.launch {
            refreshLock.withLock {
                if (!item.status.isFinished) stopSystemDownload(item)
                if (item.isPrivate) {
                    privateItems.update { items -> items.filterNot { it.id == item.id } }
                } else {
                    write { repository.delete(item.id) }
                }
            }
        }
    }

    /**
     * An intent that opens [item]'s finished file in the app the user picks for its type, or
     * null when the file is not there any more.
     */
    suspend fun openIntent(item: DownloadItem): Intent? {
        val id = item.systemDownloadId ?: return null
        if (item.status != DownloadStatus.Completed) return null
        val (uri, type) =
            try {
                withContext(io) { system.fileUri(id) to system.fileMimeType(id) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError("Could not find a downloaded file", e)
                return null
            }
        if (uri == null) return null
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, type ?: item.mimeType)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** [this] with a name safe to save and the best type for it. */
    private fun DownloadRequest.cleaned(): DownloadRequest {
        val name = sanitizeFileName(fileName, mimeType, types)
        return copy(fileName = name, mimeType = resolveMimeType(mimeType, name, types))
    }

    private fun start(request: DownloadRequest) {
        val fileName = request.fileName
        val mimeType = request.mimeType
        val spec = SystemDownloadSpec(request.url, fileName, mimeType, request.requestHeaders)
        scope.launch {
            val systemId =
                try {
                    withContext(io) { system.enqueue(spec) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onError("The system refused a download", e)
                    mutableNotices.tryEmit(DownloadNotice.Failed(fileName))
                    return@launch
                }
            if (request.isPrivate) {
                val item =
                    DownloadItem(
                        id = nextPrivateId--,
                        fileName = fileName,
                        mimeType = mimeType,
                        status = DownloadStatus.Pending,
                        totalBytes = request.contentLength,
                        isPrivate = true,
                        createdAtEpochMs = clock(),
                        systemDownloadId = systemId,
                    )
                privateItems.update { listOf(item) + it }
            } else {
                write {
                    repository.add(
                        url = request.url,
                        fileName = fileName,
                        mimeType = mimeType,
                        totalBytes = request.contentLength,
                        systemDownloadId = systemId,
                    )
                }
            }
            mutableNotices.tryEmit(DownloadNotice.Started(fileName))
        }
    }

    /**
     * Removes [item]'s unfinished download from the system and returns its new status:
     * cancelled, or completed if it finished since the list last looked, in which case it is
     * left alone, since removing a finished download deletes its file.
     */
    private suspend fun stopSystemDownload(item: DownloadItem): DownloadStatus {
        val id = item.systemDownloadId ?: return DownloadStatus.Cancelled
        return try {
            withContext(io) {
                if (system.query(listOf(id))[id]?.state == SystemDownloadState.Successful) {
                    DownloadStatus.Completed
                } else {
                    system.remove(id)
                    DownloadStatus.Cancelled
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError("Could not cancel a download", e)
            DownloadStatus.Cancelled
        }
    }

    private suspend fun setStatus(
        item: DownloadItem,
        status: DownloadStatus,
    ) {
        if (item.isPrivate) {
            privateItems.update { items -> items.map { if (it.id == item.id) it.copy(status = status) else it } }
        } else {
            write { repository.get(item.id)?.let { repository.update(it.copy(status = status)) } }
        }
    }

    private suspend fun write(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError("Could not save the downloads list", e)
        }
    }

    private fun publish() {
        mutablePending.value = waiting.firstOrNull()
    }

    companion object {
        /** Requests a page can have waiting for the user at once; more are dropped. */
        const val MAX_WAITING = 3
        const val TRACK_INTERVAL_MS = 1_000L
        private const val LOG_TAG = "FetchDownloads"
    }
}

/** The list's status for a system state; a download the system forgot was cancelled. */
internal fun SystemDownloadState.toStatus(): DownloadStatus =
    when (this) {
        SystemDownloadState.Pending -> DownloadStatus.Pending
        SystemDownloadState.Running -> DownloadStatus.Running
        SystemDownloadState.Paused -> DownloadStatus.Paused
        SystemDownloadState.Successful -> DownloadStatus.Completed
        SystemDownloadState.Failed -> DownloadStatus.Failed
        SystemDownloadState.Missing -> DownloadStatus.Cancelled
    }

private fun DownloadRecord.updatedWith(info: SystemDownloadInfo): DownloadRecord =
    copy(
        status = info.state.toStatus(),
        totalBytes = info.totalBytes.takeIf { it >= 0 } ?: totalBytes,
        destinationUri = info.localUri ?: destinationUri,
    )

private fun DownloadItem.updatedWith(info: SystemDownloadInfo): DownloadItem =
    copy(status = info.state.toStatus(), totalBytes = info.totalBytes.takeIf { it >= 0 } ?: totalBytes)

private fun DownloadRecord.toItem(): DownloadItem =
    DownloadItem(
        id = id,
        fileName = fileName,
        mimeType = mimeType,
        status = status,
        totalBytes = totalBytes,
        createdAtEpochMs = createdAtEpochMs,
        systemDownloadId = systemDownloadId,
    )
