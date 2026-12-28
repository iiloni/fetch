package org.iloni.fetch.downloads

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.net.toUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.iloni.fetch.core.data.downloads.DownloadRecord
import org.iloni.fetch.core.data.downloads.DownloadRepository
import org.iloni.fetch.core.data.downloads.DownloadStatus
import org.iloni.fetch.core.engine.DownloadRequest
import java.io.IOException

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
    /** Where the file is, once it has a place. */
    internal val destinationUri: String? = null,
    /** Set on a download an earlier version left to Android's `DownloadManager`. */
    internal val systemDownloadId: Long? = null,
) {
    /** Only a finished download has a file. The user may have deleted it since. */
    val hasFile: Boolean get() = status == DownloadStatus.Completed

    /** Android has no way to rename what its `DownloadManager` saved. */
    val canBeRenamed: Boolean get() = hasFile && systemDownloadId == null
}

/** A finished file another app can be let read. */
data class SharedFile(
    val uri: Uri,
    val mimeType: String,
)

/** What did not go as asked in deleting downloads. All others are off the list, and their files deleted. */
data class DeletionResult(
    /** Off the list, but there was no file of theirs any more to delete. */
    val missing: List<DownloadItem> = emptyList(),
    /** Still in the list, as their files could not be deleted. */
    val kept: List<DownloadItem> = emptyList(),
    /** Their files are gone, but the list could not be written, so they are still in it. */
    val stillListed: List<DownloadItem> = emptyList(),
)

/** What came of renaming a download. */
sealed interface RenameResult {
    /** Its file has this name now: a number is added to one that was taken. */
    data class Renamed(
        val fileName: String,
    ) : RenameResult

    data object NameTaken : RenameResult

    /** The file is not there any more. */
    data object Missing : RenameResult

    data object Failed : RenameResult
}

/** What the screen tells the user after a download was asked for. */
sealed interface DownloadNotice {
    val fileName: String

    /** The private browsing it belongs to ([FetchDownloadManager.isOver]), or null for a regular tab's. */
    val privateSession: Int? get() = null

    data class Started(
        override val fileName: String,
        override val privateSession: Int? = null,
    ) : DownloadNotice

    /** The file is whole, in the Downloads folder. */
    data class Completed(
        val item: DownloadItem,
        override val privateSession: Int? = null,
    ) : DownloadNotice {
        override val fileName: String get() = item.fileName
    }

    /** It could not be saved (no storage left), or the site stopped sending it. */
    data class Failed(
        override val fileName: String,
        override val privateSession: Int? = null,
    ) : DownloadNotice
}

/**
 * Fetch's downloads (spec: Downloads): asks the user before a page's download starts, writes the
 * response the engine already has into the public Downloads folder ([storage]), and keeps the
 * Downloads list. Nothing is fetched again, so a download behind a sign-in or a form, a `blob:`
 * and a `data:` address save like any other. It runs for as long as Fetch's process does, which
 * [DownloadService] sees to while [isSaving]: one cut short all the same is shown as failed the
 * next time.
 *
 * A regular tab's download is recorded in [repository]. A private tab's is kept only in
 * memory, until [forgetPrivate] at the end of private browsing, so Fetch writes nothing about
 * it; its finished file, like any download, stays in the Downloads folder.
 *
 * Downloads that earlier versions handed to Android's `DownloadManager` ([system]) stay in the
 * list. The system reports on those to whoever asks, so the list asks: [refresh] on launch, and
 * every second while it is shown and one is unfinished ([track]).
 *
 * Every [DownloadRequest] given to [request] is closed here, whatever becomes of it. Methods must
 * be called on the main thread; [scope] runs there too.
 */
class FetchDownloadManager(
    private val storage: DownloadStorage,
    private val system: SystemDownloadManager,
    private val repository: DownloadRepository,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val types: FileTypes = FileTypes.Android,
    private val clock: () -> Long = System::currentTimeMillis,
    private val onError: (String, Throwable) -> Unit = { message, error -> Log.w(LOG_TAG, message, error) },
) {
    private val waiting = ArrayDeque<Waiting>()
    private val mutablePending = MutableStateFlow<DownloadRequest?>(null)

    /** The oldest download waiting for the user to confirm it, or null. */
    val pending: StateFlow<DownloadRequest?> = mutablePending.asStateFlow()

    private val mutableNotices =
        MutableSharedFlow<DownloadNotice>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    private val mutableDeleted =
        MutableSharedFlow<DownloadItem>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Finished downloads whose files the user has just deleted. */
    val deleted: SharedFlow<DownloadItem> = mutableDeleted.asSharedFlow()

    private val mutableRenamed =
        MutableSharedFlow<DownloadItem>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Downloads the user has just renamed, as they are now. */
    val renamed: SharedFlow<DownloadItem> = mutableRenamed.asSharedFlow()

    /** Short confirmations for the screen to show, such as a download starting. */
    val notices: SharedFlow<DownloadNotice> = mutableNotices.asSharedFlow()

    private val privateItems = MutableStateFlow<List<DownloadItem>>(emptyList())
    private var nextPrivateId = -1L

    /** Counts private browsing's ends, to tell what a later one has nothing to do with. */
    private var privateSession = 0
    private val refreshLock = Mutex()

    /** Bytes so far, by the system's id: downloads left to `DownloadManager`. */
    private val systemProgress = MutableStateFlow<Map<Long, Long>>(emptyMap())

    /** Bytes so far, by the item's id: downloads being saved now, and no others. */
    private val progress = MutableStateFlow<Map<Long, Long>>(emptyMap())

    /** Downloads being saved, from the user's go-ahead until nothing of them is left to do. */
    private val saving = mutableListOf<Saving>()
    private val mutableIsSaving = MutableStateFlow(false)

    /** Whether any download is being saved, from the user's go-ahead until the last is settled. */
    val isSaving: StateFlow<Boolean> = mutableIsSaving.asStateFlow()

    private val mutableBegun = MutableStateFlow(0)

    /** How many downloads this run has begun to save: unlike [isSaving], it changes with every one. */
    val begun: StateFlow<Int> = mutableBegun.asStateFlow()

    private val mutableListRequests = Channel<Unit>(Channel.CONFLATED)

    /** The user asked for the Downloads list from outside the browser. Kept until a screen takes it. */
    val listRequests: Flow<Unit> = mutableListRequests.receiveAsFlow()

    fun requestList() {
        mutableListRequests.trySend(Unit)
    }

    /** Every download, newest first, private ones included while private browsing lasts. */
    val items: Flow<List<DownloadItem>> =
        combine(
            repository.downloads(),
            privateItems,
            systemProgress,
            progress.paced(PROGRESS_INTERVAL_MS),
        ) { records, privates, bySystemId, byId ->
            (privates + records.map { it.toItem() })
                .map { item -> item.withProgress(item.systemDownloadId?.let(bySystemId::get) ?: byId[item.id]) }
                .sortedWith(compareByDescending<DownloadItem> { it.createdAtEpochMs }.thenByDescending { it.id })
        }

    /** Tidies up after the last run; no download starts before it is done. */
    private val recovery: Job = scope.launch { recover() }

    init {
        scope.coroutineContext[Job]?.invokeOnCompletion { waiting.forEach { it.request.close() } }
    }

    /**
     * A page asked to download [suggested]. Its name is made safe first, so the user confirms
     * the name that will be saved. It waits for the user unless the page already asked them;
     * no more than [MAX_WAITING] requests wait at once, and never the same address twice.
     * [onSettled] is called once it has started or is known not to, whoever decided that, unless private
     * browsing or this manager ends first.
     */
    fun request(
        suggested: DownloadRequest,
        onSettled: () -> Unit = {},
    ) {
        val request = suggested.cleaned()
        if (request.body == null) {
            tell(DownloadNotice.Failed(request.fileName, request.session()))
            onSettled()
            return
        }
        if (request.skipConfirmation) {
            start(request)
            onSettled()
            return
        }
        if (waiting.size >= MAX_WAITING || waiting.any { it.request.url == request.url }) {
            request.close()
            onSettled()
            return
        }
        waiting.addLast(Waiting(request, onSettled))
        publish()
    }

    /** The user chose to download [request]. */
    fun confirm(request: DownloadRequest) {
        val asked = takeWaiting(request) ?: return
        publish()
        start(request)
        asked.onSettled()
    }

    /** The user declined [request]. */
    fun decline(request: DownloadRequest) {
        val asked = takeWaiting(request) ?: return
        request.close()
        publish()
        asked.onSettled()
    }

    private fun takeWaiting(request: DownloadRequest): Waiting? =
        waiting.firstOrNull { it.request == request }?.also(waiting::remove)

    /**
     * Private browsing ended: its downloads leave the list. Finished files stay; what is still
     * arriving stops and is deleted, as nothing would show it any more.
     */
    fun forgetPrivate() {
        privateSession++
        waiting.filter { it.request.isPrivate }.forEach { it.request.close() }
        waiting.removeAll { it.request.isPrivate }
        publish()
        saving.filter { it.request.isPrivate }.forEach { it.job.cancel() }
        privateItems.value = emptyList()
    }

    /** Whether [notice] is about private browsing that has ended since: nothing may show it any more. */
    fun isOver(notice: DownloadNotice): Boolean = notice.privateSession.let { it != null && it != privateSession }

    private fun tell(notice: DownloadNotice) {
        if (!isOver(notice)) mutableNotices.tryEmit(notice)
    }

    private fun DownloadRequest.session(): Int? = if (isPrivate) privateSession else null

    /**
     * Brings the unfinished downloads earlier versions left to the system up to date with it:
     * progress, completion, failure, or a download the user removed from the system's list,
     * which counts as cancelled. Returns whether any may still be unfinished.
     */
    suspend fun refresh(): Boolean =
        refreshLock.withLock {
            val records = unfinishedRecords().filter { it.systemDownloadId != null }
            val ids = records.mapNotNull { it.systemDownloadId }
            if (ids.isEmpty()) {
                systemProgress.value = emptyMap()
                return false
            }
            val infos =
                try {
                    withContext(io) { system.query(ids) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onError("Could not query downloads", e)
                    return true
                }
            systemProgress.value =
                infos.filterValues { it.state != SystemDownloadState.Missing && it.bytesSoFar >= 0 }.mapValues {
                    it.value.bytesSoFar
                }
            for (record in records) {
                val info = infos[record.systemDownloadId] ?: continue
                val updated = record.updatedWith(info)
                if (updated != record) write { repository.update(updated) }
            }
            infos.values.any { !it.state.toStatus().isFinished }
        }

    /**
     * Keeps the list current while it is shown: run it for as long as the list is open. It ends
     * by itself once the system has nothing left to finish; Fetch's own downloads report as they go.
     */
    suspend fun track(intervalMs: Long = TRACK_INTERVAL_MS) {
        while (refresh()) delay(intervalMs)
    }

    /**
     * Stops an unfinished download and deletes what it saved; the entry stays as cancelled. A
     * download that finished meanwhile is kept, and shows as done.
     */
    fun cancel(item: DownloadItem) {
        if (item.status.isFinished) return
        scope.launch { stop(item) }
    }

    /** Stops those of [ids] that are still being saved, as [cancel] does. */
    fun cancelSaving(ids: Set<Long>) {
        saving.filter { it.id in ids }.forEach { it.job.cancel() }
    }

    /**
     * Deletes the files of those of [items] that have one, and takes them all off the list. Files cannot be brought
     * back: ask the user first. It goes on to its end even if whoever asked is gone meanwhile.
     */
    suspend fun delete(items: List<DownloadItem>): DeletionResult =
        scope
            .async {
                val missing = mutableListOf<DownloadItem>()
                val kept = mutableListOf<DownloadItem>()
                val stillListed = mutableListOf<DownloadItem>()
                for (item in items) {
                    // Under the refresh's lock, so a refresh already running cannot write to it after.
                    refreshLock.withLock {
                        // Off the list already, and whatever became of its file with it.
                        val now = current(item) ?: return@withLock
                        // An unfinished one is for [cancel], and one that has a file since was not what the user saw.
                        val deletion =
                            when {
                                now.status != item.status || !now.status.isFinished -> FileDeletion.Refused
                                now.hasFile -> deleteFile(now)
                                else -> FileDeletion.Deleted
                            }
                        when (deletion) {
                            FileDeletion.Deleted -> Unit
                            FileDeletion.Missing -> missing += now
                            FileDeletion.Refused -> kept += now
                        }
                        if (deletion != FileDeletion.Refused) {
                            if (!forget(now)) stillListed += now
                            if (now.hasFile) mutableDeleted.tryEmit(now)
                        }
                    }
                }
                DeletionResult(missing, kept, stillListed)
            }.await()

    private enum class FileDeletion { Deleted, Missing, Refused }

    private suspend fun deleteFile(item: DownloadItem): FileDeletion =
        try {
            withContext(io) {
                val systemId = item.systemDownloadId
                val isDeleted =
                    if (systemId != null && isFinishedInSystem(systemId)) {
                        val hadFile = system.hasFile(systemId)
                        if (!system.remove(systemId)) throw IOException("The system did not delete the file")
                        hadFile
                    } else {
                        item.listedFile()?.let(storage::deleteFinished) ?: false
                    }
                if (isDeleted) FileDeletion.Deleted else FileDeletion.Missing
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError("Could not delete a downloaded file", e)
            FileDeletion.Refused
        }

    private fun isFinishedInSystem(id: Long): Boolean =
        system.query(listOf(id))[id]?.state == SystemDownloadState.Successful

    /** [item] as it is now, or null once it is off the list. */
    private suspend fun current(item: DownloadItem): DownloadItem? =
        if (item.isPrivate) {
            privateItems.value.firstOrNull { it.id == item.id }
        } else {
            try {
                repository.get(item.id)?.toItem()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError("Could not read a download", e)
                item
            }
        }

    /** Takes [item] off the list. False if that could not be written down. */
    private suspend fun forget(item: DownloadItem): Boolean {
        if (!item.isPrivate) return write { repository.delete(item.id) }
        privateItems.update { items -> items.filterNot { it.id == item.id } }
        return true
    }

    /**
     * Gives [item]'s file the name the user [typed], made safe and with its extension kept ([renamedFileName]), and
     * the entry with it. Like [delete], it goes on to its end.
     */
    suspend fun rename(
        item: DownloadItem,
        typed: String,
    ): RenameResult =
        scope
            .async {
                val now = current(item) ?: return@async RenameResult.Missing
                val newName = renamedFileName(typed, now.fileName)
                if (newName == null || !now.canBeRenamed) return@async RenameResult.Failed
                val file = now.listedFile() ?: return@async RenameResult.Missing
                val name =
                    try {
                        withContext(io) { storage.rename(file, newName) } ?: return@async RenameResult.Missing
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: NameTakenException) {
                        return@async RenameResult.NameTaken
                    } catch (e: Exception) {
                        onError("Could not rename a downloaded file", e)
                        return@async RenameResult.Failed
                    }
                val isSameType = extensionOf(name).equals(extensionOf(now.fileName), ignoreCase = true)
                val type =
                    if (isSameType) now.mimeType else resolveMimeType(DownloadRequest.DEFAULT_MIME_TYPE, name, types)
                if (now.isPrivate) {
                    privateItems.update { items ->
                        items.map { if (it.id == now.id) it.copy(fileName = name, mimeType = type) else it }
                    }
                } else {
                    write {
                        repository.get(now.id)?.let { repository.update(it.copy(fileName = name, mimeType = type)) }
                    }
                }
                mutableRenamed.tryEmit(now.copy(fileName = name, mimeType = type))
                RenameResult.Renamed(name)
            }.await()

    /** The files of [items] another app can be granted to read, without those that are not there any more. */
    suspend fun files(items: List<DownloadItem>): List<SharedFile> = items.mapNotNull { fileOf(it) }

    /**
     * An intent that opens [item]'s finished file in the app the user picks for its type, or
     * null when the file is not there any more.
     */
    suspend fun openIntent(item: DownloadItem): Intent? {
        val (uri, type) = fileOf(item) ?: return null
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, type)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    private suspend fun fileOf(item: DownloadItem): SharedFile? {
        if (!item.hasFile) return null
        return try {
            withContext(io) { systemFile(item) ?: savedFile(item) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError("Could not find a downloaded file", e)
            null
        }
    }

    private fun systemFile(item: DownloadItem): SharedFile? {
        val id = item.systemDownloadId ?: return null
        val uri = system.fileUri(id) ?: return null
        return SharedFile(uri, system.fileMimeType(id) ?: item.mimeType)
    }

    /** Only a `content://` address can be shared; the system's own records may hold a `file://` one. */
    private fun savedFile(item: DownloadItem): SharedFile? {
        val file = item.listedFile() ?: return null
        return if (storage.isThere(file)) SharedFile(file.uri, item.mimeType) else null
    }

    private fun DownloadItem.listedFile(): ListedFile? =
        destinationUri
            ?.toUri()
            ?.takeIf { it.scheme == ContentResolver.SCHEME_CONTENT }
            ?.let { ListedFile(it, fileName, totalBytes, createdAtEpochMs) }

    /** [this] with a name safe to save and the best type for it. */
    private fun DownloadRequest.cleaned(): DownloadRequest {
        val name = sanitizeFileName(fileName, mimeType, types)
        return copy(fileName = name, mimeType = resolveMimeType(mimeType, name, types))
    }

    private fun start(request: DownloadRequest) {
        // Lazy, so the download is in [saving] before any of it runs.
        val download = Saving(request, request.session())
        download.job = scope.launch(start = CoroutineStart.LAZY) { save(download) }
        saving += download
        mutableIsSaving.value = true
        mutableBegun.update { it + 1 }
        // Whatever ends it, even before it began.
        download.job.invokeOnCompletion {
            request.close()
            saving -= download
            mutableIsSaving.value = saving.isNotEmpty()
        }
        download.job.start()
    }

    /**
     * Saves [download] from its first byte to its last. Cancelling its job stops it at once and
     * deletes what was saved, until the file is whole. The steps around the copy run to their end
     * regardless, so no file is left without an entry, or entry without its outcome.
     */
    private suspend fun save(download: Saving) {
        val request = download.request
        recovery.join()
        val place = withContext(NonCancellable) { open(download) } ?: return
        tell(DownloadNotice.Started(request.fileName, download.privateSession))
        var size: Long? = null
        var name = request.fileName
        val status =
            try {
                size = copy(request, place)
                withContext(NonCancellable) { withContext(io) { storage.publish(place.uri) } }?.let { name = it }
                DownloadStatus.Completed
            } catch (_: CancellationException) {
                DownloadStatus.Cancelled
            } catch (e: Exception) {
                onError("Could not save a download", e)
                DownloadStatus.Failed
            }
        withContext(NonCancellable) {
            if (status != DownloadStatus.Completed) discard(place.uri)
            settle(place, request.isPrivate, status, name, size)
        }
        progress.update { it - place.id }
        when (status) {
            DownloadStatus.Completed -> {
                tell(DownloadNotice.Completed(place.finished(request, name, size), download.privateSession))
            }

            DownloadStatus.Failed -> {
                tell(DownloadNotice.Failed(name, download.privateSession))
            }

            else -> {
                Unit
            }
        }
    }

    /** Gives [download] a file and an entry in the list. Null when it cannot have both, or was stopped first. */
    private suspend fun open(download: Saving): Place? {
        val request = download.request
        var uri: Uri? = null
        try {
            uri = withContext(io) { storage.create(request.fileName) }
            if (!download.job.isActive) {
                discard(uri)
                return null
            }
            val id = if (request.isPrivate) addPrivate(request, uri) else addRecord(request, uri)
            download.id = id
            progress.update { it + (id to 0L) }
            return Place(id, uri)
        } catch (e: Exception) {
            onError("Could not start a download", e)
            uri?.let { discard(it) }
            tell(DownloadNotice.Failed(request.fileName, download.privateSession))
            return null
        }
    }

    private fun addPrivate(
        request: DownloadRequest,
        uri: Uri,
    ): Long {
        val item =
            DownloadItem(
                id = nextPrivateId--,
                fileName = request.fileName,
                mimeType = request.mimeType,
                status = DownloadStatus.Running,
                totalBytes = request.contentLength,
                isPrivate = true,
                createdAtEpochMs = clock(),
                destinationUri = uri.toString(),
            )
        privateItems.update { listOf(item) + it }
        return item.id
    }

    private suspend fun addRecord(
        request: DownloadRequest,
        uri: Uri,
    ): Long =
        repository.add(
            url = request.addressToKeep(),
            fileName = request.fileName,
            mimeType = request.mimeType,
            totalBytes = request.contentLength,
            destinationUri = uri.toString(),
            status = DownloadStatus.Running,
        )

    /**
     * Copies the response into [place] and returns its size. One that ends short of the length it
     * announced was cut off, and fails: the engine reports that only for some connections, and ends
     * the rest like a whole file. More bytes than announced are no such sign, so they are kept.
     *
     * The engine's stream can sit in a read for minutes that neither closing it nor an interrupt
     * ends, so the copy is no child of this coroutine: cancelled, this returns at once, and the
     * read ends by itself with nowhere to go.
     */
    private suspend fun copy(
        request: DownloadRequest,
        place: Place,
    ): Long {
        val body = request.body ?: throw IOException("The response has no body")
        val copying =
            CoroutineScope(io).async {
                var size = 0L
                storage.open(place.uri).use { output ->
                    val block = ByteArray(BLOCK_BYTES)
                    while (true) {
                        val count = body.read(block)
                        ensureActive()
                        if (count < 0) break
                        output.write(block, 0, count)
                        size += count
                        progress.update { if (place.id in it) it + (place.id to size) else it }
                    }
                }
                if (size < request.contentLength) {
                    throw IOException("The response ended after $size of ${request.contentLength} bytes")
                }
                size
            }
        try {
            return copying.await()
        } catch (e: CancellationException) {
            copying.cancel()
            request.close()
            throw e
        }
    }

    /** Writes down how the download at [place] ended, unless it left the list meanwhile. */
    private suspend fun settle(
        place: Place,
        isPrivate: Boolean,
        status: DownloadStatus,
        name: String,
        size: Long?,
    ) {
        val destination = place.uri.toString().takeIf { status == DownloadStatus.Completed }
        if (isPrivate) {
            privateItems.update { items ->
                items.map {
                    if (it.id != place.id) return@map it
                    it.copy(
                        fileName = name,
                        status = status,
                        totalBytes = size ?: it.totalBytes,
                        destinationUri = destination,
                    )
                }
            }
        } else {
            write {
                repository.get(place.id)?.let {
                    repository.update(
                        it.copy(
                            fileName = name,
                            status = status,
                            totalBytes = size ?: it.totalBytes,
                            destinationUri = destination,
                        ),
                    )
                }
            }
        }
    }

    private fun Place.finished(
        request: DownloadRequest,
        name: String,
        size: Long?,
    ) = DownloadItem(
        id = id,
        fileName = name,
        mimeType = request.mimeType,
        status = DownloadStatus.Completed,
        totalBytes = size ?: request.contentLength,
        isPrivate = request.isPrivate,
        destinationUri = uri.toString(),
    )

    private suspend fun discard(uri: Uri) {
        try {
            withContext(io) { storage.delete(uri) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError("Could not delete an unfinished download", e)
        }
    }

    /** Settles what the last run was still saving when it ended, and deletes the pieces. */
    private suspend fun recover() {
        for (record in unfinishedRecords()) if (record.systemDownloadId == null) reconcile(record)
        try {
            withContext(io) { storage.deleteUnfinished() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError("Could not delete unfinished downloads", e)
        }
    }

    /** Corrects [record], which nothing is saving: done if its file was finished after all, or failed. */
    private suspend fun reconcile(record: DownloadRecord) {
        write {
            val size = record.destinationUri?.let { withContext(io) { finishedSize(it.toUri()) } }
            repository.update(
                if (size != null) {
                    record.copy(status = DownloadStatus.Completed, totalBytes = size)
                } else {
                    record.copy(status = DownloadStatus.Failed, destinationUri = null)
                },
            )
        }
    }

    /** A file Fetch may not look at is as good as gone. */
    private fun finishedSize(uri: Uri): Long? =
        try {
            storage.sizeOf(uri)
        } catch (e: Exception) {
            onError("Could not look for a downloaded file", e)
            null
        }

    private suspend fun stop(item: DownloadItem) {
        val systemId = item.systemDownloadId
        if (systemId != null) {
            // Under the refresh's lock, so a refresh already running cannot write the old state back.
            refreshLock.withLock {
                val status = stopSystemDownload(systemId)
                write { repository.get(item.id)?.let { repository.update(it.copy(status = status)) } }
            }
            return
        }
        val download = saving.firstOrNull { it.id == item.id }
        if (download != null) {
            download.job.cancelAndJoin()
        } else {
            unfinishedRecords().firstOrNull { it.id == item.id }?.let { reconcile(it) }
        }
    }

    /**
     * Removes an unfinished download from the system and returns its new status: cancelled, or
     * completed if it finished since the list last looked, in which case it is left alone, since
     * removing a finished download deletes its file.
     */
    private suspend fun stopSystemDownload(id: Long): DownloadStatus =
        try {
            withContext(io) {
                if (isFinishedInSystem(id)) {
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

    private suspend fun unfinishedRecords(): List<DownloadRecord> =
        try {
            repository.downloads().first().filter { !it.status.isFinished }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError("Could not read downloads", e)
            emptyList()
        }

    /** Whether [block] could write to the list. */
    private suspend fun write(block: suspend () -> Unit): Boolean =
        try {
            block()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError("Could not save the downloads list", e)
            false
        }

    private fun publish() {
        mutablePending.value = waiting.firstOrNull()?.request
    }

    /** A download the user is still to be asked about. */
    private class Waiting(
        val request: DownloadRequest,
        val onSettled: () -> Unit,
    )

    /** A download on its way into the Downloads folder. */
    private class Saving(
        val request: DownloadRequest,
        val privateSession: Int?,
    ) {
        lateinit var job: Job

        /** Its item's id, once it is in the list. */
        var id: Long? = null
    }

    /** A download's entry in the list and its file. */
    private class Place(
        val id: Long,
        val uri: Uri,
    )

    companion object {
        /** Requests a page can have waiting for the user at once; more are dropped. */
        const val MAX_WAITING = 3
        const val TRACK_INTERVAL_MS = 1_000L

        /** How often the list hears of progress, however fast the bytes come. */
        internal const val PROGRESS_INTERVAL_MS = 100L
        private const val BLOCK_BYTES = 64 * 1024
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

/** With the [bytes] that have arrived; a total they have passed was wrong, so it is dropped. */
private fun DownloadItem.withProgress(bytes: Long?): DownloadItem {
    if (bytes == null || status.isFinished) return this
    return copy(bytesSoFar = bytes, totalBytes = if (bytes > totalBytes) DownloadRequest.UNKNOWN_LENGTH else totalBytes)
}

/** The address for the list. A `data:` one is the file itself, too large for a row and no use there. */
private fun DownloadRequest.addressToKeep(): String =
    if (url.startsWith("data:", ignoreCase = true)) "data:$mimeType" else url

/** The latest value at once, then at most one every [intervalMs], skipping the rest. */
internal fun <T> Flow<T>.paced(intervalMs: Long): Flow<T> =
    conflate().transform {
        emit(it)
        delay(intervalMs)
    }

private fun DownloadRecord.toItem(): DownloadItem =
    DownloadItem(
        id = id,
        fileName = fileName,
        mimeType = mimeType,
        status = status,
        totalBytes = totalBytes,
        createdAtEpochMs = createdAtEpochMs,
        destinationUri = destinationUri,
        systemDownloadId = systemDownloadId,
    )
