package org.iloni.fetch.browser

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Pictures of tabs for the tab switcher. A regular tab's picture is a file in [directory]
 * (the app's cache, which Android may clear; a missing picture is simply not shown). A
 * private tab's picture lives only in memory and is gone the moment the tab closes: nothing
 * of a private tab is ever written to disk.
 *
 * Regular tabs' pictures used last also stay decoded, at most [maxDecodedBytes] of them, so that a card
 * composed anew has its picture from its first frame ([cached]). They are as wide as the engine takes them
 * (480 px), about what a card covers. [trimMemory] lets go of them, but one that something still
 * shows is in memory anyway, and is found there until it no longer is.
 */
class TabThumbnailStore(
    private val directory: File,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    maxDecodedBytes: Int = MAX_DECODED_BYTES,
    private val onError: (String, Throwable) -> Unit = ::logBrowserError,
) {
    private val memory = ConcurrentHashMap<String, Bitmap>()

    /** The regular tabs with a file, each with a number of its own for every picture saved. */
    private val saved = ConcurrentHashMap<String, Long>()
    private val saves = AtomicLong()

    private val decoded =
        object : LruCache<String, Bitmap>(maxDecodedBytes) {
            override fun sizeOf(
                key: String,
                value: Bitmap,
            ): Int = value.allocationByteCount
        }

    /** What [decoded] holds now. */
    internal val decodedBytes: Int get() = decoded.size()

    /** The same, and those [decoded] had to let go of, for as long as something shows them. */
    private val shown = ConcurrentHashMap<String, WeakReference<Bitmap>>()

    private val mutableChanges = MutableStateFlow(0L)

    /** Counts up whenever a picture is added or removed, for the switcher to redraw. */
    val changes: StateFlow<Long> = mutableChanges.asStateFlow()

    /** The file of a regular tab's saved picture, or null if there is none. */
    fun savedPath(tabId: String): String? = if (saved.containsKey(tabId)) fileFor(tabId)?.path else null

    /** Whether [tabId] has a picture, though it may still have to be decoded. */
    fun has(tabId: String): Boolean = memory.containsKey(tabId) || saved.containsKey(tabId)

    /** A tab's picture if it is in memory: at once, for a first frame without a stand-in. */
    fun cached(tabId: String): Bitmap? =
        memory[tabId]
            ?: decoded.get(tabId)
            // In use again after [trimMemory], so kept again once nothing shows it.
            ?: shown[tabId]?.get()?.also { decoded.put(tabId, it) }

    suspend fun save(
        tabId: String,
        isPrivate: Boolean,
        picture: Bitmap,
    ) {
        if (isPrivate) {
            memory[tabId] = picture
            changed()
            return
        }
        val file = fileFor(tabId) ?: return
        val written =
            withContext(io) {
                try {
                    directory.mkdirs()
                    val partial = File(directory, file.name + PARTIAL_SUFFIX)
                    partial.outputStream().use { out ->
                        check(picture.compress(Bitmap.CompressFormat.WEBP_LOSSY, QUALITY, out)) { "Not encoded" }
                    }
                    if (!partial.renameTo(file)) throw IOException("Could not move the picture into place")
                    true
                } catch (e: IOException) {
                    onError("Could not save a tab picture", e)
                    false
                } catch (e: IllegalStateException) {
                    onError("Could not encode a tab picture", e)
                    false
                }
            }
        if (written) {
            saved[tabId] = saves.incrementAndGet()
            keepDecoded(tabId, picture)
            changed()
        }
    }

    /** A tab's picture: from memory, or decoded from its file for a regular tab. */
    suspend fun load(tabId: String): Bitmap? {
        cached(tabId)?.let { return it }
        val save = saved[tabId] ?: return null
        val path = savedPath(tabId) ?: return null
        val picture = withContext(io) { BitmapFactory.decodeFile(path) }
        // Replaced, or its tab closed, while it was read.
        if (saved[tabId] != save) return cached(tabId)
        if (picture == null) {
            // Android cleared the cache under us.
            saved.remove(tabId, save)
        } else {
            keepDecoded(tabId, picture)
        }
        return picture
    }

    /** Lets go of the decoded pictures that can be read back; private ones have nowhere to come from. */
    fun trimMemory() = decoded.evictAll()

    private fun keepDecoded(
        tabId: String,
        picture: Bitmap,
    ) {
        decoded.put(tabId, picture)
        shown[tabId] = WeakReference(picture)
    }

    /** Forgets a closed tab's picture, deleting its file. */
    suspend fun remove(tabId: String) {
        val inMemory = memory.remove(tabId) != null
        val onDisk = saved.remove(tabId) != null
        decoded.remove(tabId)
        shown.remove(tabId)
        val file = fileFor(tabId)
        if (file != null) withContext(io) { file.delete() }
        if (inMemory || onDisk) changed()
    }

    /** Drops every private tab's picture, when the last private tab closes. */
    fun clearPrivate(privateTabIds: Collection<String>) {
        if (privateTabIds.count { memory.remove(it) != null } > 0) changed()
    }

    /**
     * Keeps the pictures of [tabIds], the restored regular tabs, and deletes every other file:
     * pictures of tabs that closed while a deletion could not finish. A kept tab's picture
     * being written (a tab opened before restoring finished) is left to its save.
     */
    suspend fun retainOnly(tabIds: Set<String>) {
        withContext(io) {
            directory.listFiles()?.forEach { file ->
                val name = file.name.removeSuffix(PARTIAL_SUFFIX)
                val id = name.removeSuffix(EXTENSION)
                val kept = name.endsWith(EXTENSION) && id in tabIds && fileFor(id) != null
                when {
                    !kept -> file.delete()
                    name != file.name -> Unit
                    else -> saved.putIfAbsent(id, saves.incrementAndGet())
                }
            }
        }
        changed()
    }

    /** Ids are the tab manager's own UUIDs; anything else never becomes a path. */
    private fun fileFor(tabId: String): File? = tabId.takeIf(SAFE_ID::matches)?.let { File(directory, it + EXTENSION) }

    private fun changed() = mutableChanges.update { it + 1 }

    private companion object {
        const val EXTENSION = ".webp"
        const val PARTIAL_SUFFIX = ".partial"
        const val QUALITY = 80

        /** About sixteen pictures of a phone's page: what the switcher has composed, and some more. */
        const val MAX_DECODED_BYTES = 32 * 1024 * 1024
        val SAFE_ID = Regex("[A-Za-z0-9-]{1,64}")
    }
}
