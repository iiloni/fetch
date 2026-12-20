package org.iloni.fetch.browser

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Pictures of tabs for the tab switcher. A regular tab's picture is a file in [directory]
 * (the app's cache, which Android may clear; a missing picture is simply not shown). A
 * private tab's picture lives only in memory and is gone the moment the tab closes: nothing
 * of a private tab is ever written to disk.
 */
class TabThumbnailStore(
    private val directory: File,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val onError: (String, Throwable) -> Unit = ::logBrowserError,
) {
    private val memory = ConcurrentHashMap<String, Bitmap>()
    private val saved = ConcurrentHashMap.newKeySet<String>()

    private val mutableChanges = MutableStateFlow(0L)

    /** Counts up whenever a picture is added or removed, for the switcher to redraw. */
    val changes: StateFlow<Long> = mutableChanges.asStateFlow()

    /** The file of a regular tab's saved picture, or null if there is none. */
    fun savedPath(tabId: String): String? = if (tabId in saved) fileFor(tabId)?.path else null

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
            saved += tabId
            changed()
        }
    }

    /** A tab's picture: from memory for a private tab, decoded from its file for a regular one. */
    suspend fun load(tabId: String): Bitmap? {
        memory[tabId]?.let { return it }
        val path = savedPath(tabId) ?: return null
        return withContext(io) { BitmapFactory.decodeFile(path) }
    }

    /** Forgets a closed tab's picture, deleting its file. */
    suspend fun remove(tabId: String) {
        val inMemory = memory.remove(tabId) != null
        val onDisk = saved.remove(tabId)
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
                    else -> saved += id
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
        val SAFE_ID = Regex("[A-Za-z0-9-]{1,64}")
    }
}
