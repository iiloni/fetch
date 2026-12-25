package org.iloni.fetch.browser

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.iloni.fetch.core.data.sites.siteOrigin
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Sites' icons, one per origin, for the tab strip, the tab switcher, Bookmarks and History.
 * Regular browsing's are files in [directory] (the app's cache, which Android may clear), at
 * most [maxFiles] of them, those visited or read longest ago going first, with the ones in use decoded in
 * memory. Those of the origins in [pinned], the new tab page's shortcuts, outlast both that limit and [clear].
 *
 * Private browsing's are apart: only in memory, never written, gone with the last private tab
 * ([clearPrivate]). Neither side ever answers for the other, so a private tab leaves no trace
 * in what regular browsing shows, not even which icons were used last.
 *
 * A missing icon is simply not shown. Files are named by a hash of the origin, and all file
 * work runs on [io].
 */
class FaviconStore(
    private val directory: File,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val maxFiles: Int = MAX_FILES,
    private val pinned: suspend () -> Collection<String> = { emptyList() },
    private val clock: () -> Long = System::currentTimeMillis,
    private val onError: (String, Throwable) -> Unit = ::logBrowserError,
) {
    private val regular = LruCache<String, Bitmap>(MAX_IN_MEMORY)
    private val private = LruCache<String, Bitmap>(MAX_IN_MEMORY)

    /** The origins whose regular icon was in memory in this run, and is a file still as far as is known. */
    private val known = ConcurrentHashMap.newKeySet<String>()

    /** Keeps reading, writing and clearing files apart, so a cleared icon cannot come back. */
    private val files = Mutex()

    private val mutableChanges = MutableStateFlow(0L)

    /** Counts up whenever an icon is added, replaced or removed, for the UI to look again. */
    val changes: StateFlow<Long> = mutableChanges.asStateFlow()

    /** The icon of [url]'s site if it is in memory: at once, for a first frame without a flash. */
    fun cached(
        url: String,
        isPrivate: Boolean,
    ): Bitmap? = siteOrigin(url)?.let { memory(isPrivate).get(it) }

    /**
     * Whether [url]'s site has an icon that only has to be read back ([trimMemory]), so that nothing need stand
     * in for it meanwhile. Always false when [isPrivate]: those are in memory or nowhere.
     */
    fun isAwaited(
        url: String,
        isPrivate: Boolean,
    ): Boolean = !isPrivate && siteOrigin(url)?.let { it in known && regular.get(it) == null } == true

    /** The icon of [url]'s site, or null if there is none. */
    suspend fun load(
        url: String,
        isPrivate: Boolean,
    ): Bitmap? {
        val origin = siteOrigin(url) ?: return null
        memory(isPrivate).get(origin)?.let { return it }
        if (isPrivate) return null
        return files.withLock {
            regular.get(origin)?.let { return@withLock it }
            val icon = read(origin)
            if (icon == null) {
                known.remove(origin)
            } else {
                regular.put(origin, icon)
                known.add(origin)
            }
            icon
        }
    }

    /** Keeps [icon] for [url]'s site: in memory alone when [isPrivate]. */
    suspend fun save(
        url: String,
        isPrivate: Boolean,
        icon: Bitmap,
    ) {
        val origin = siteOrigin(url) ?: return
        icon.setHasMipMap(true)
        if (isPrivate) {
            private.put(origin, icon)
            changed()
            return
        }
        files.withLock {
            val before = regular.get(origin)
            regular.put(origin, icon)
            known.add(origin)
            if (before == null || !before.sameAs(icon)) {
                changed()
                write(origin, icon)
            } else if (!touch(origin)) {
                // Android cleared the cache under us.
                write(origin, icon)
            }
        }
    }

    /**
     * Forgets regular browsing's icons, files included, when the user clears browsing data;
     * those of the sites in [keepFor], the tabs still open, and of the [pinned] ones stay.
     */
    suspend fun clear(keepFor: Collection<String> = emptyList()) {
        val kept = keepFor.mapNotNull(::siteOrigin).toSet() + pinned()
        files.withLock {
            known.retainAll(kept)
            regular.snapshot().keys.forEach { if (it !in kept) regular.remove(it) }
            val names = kept.map(::fileName).toSet()
            withContext(io) { directory.listFiles()?.forEach { if (it.name !in names) it.delete() } }
        }
        changed()
    }

    /** Forgets every private icon, when the last private tab closes. */
    fun clearPrivate() {
        if (private.size() == 0) return
        private.evictAll()
        changed()
    }

    /** Drops the decoded icons that can be read back; private ones have nowhere to come from. */
    fun trimMemory() = regular.evictAll()

    private fun memory(isPrivate: Boolean) = if (isPrivate) private else regular

    private suspend fun read(origin: String): Bitmap? =
        withContext(io) {
            val file = File(directory, fileName(origin))
            if (!file.exists()) return@withContext null
            BitmapFactory.decodeFile(file.path)?.also {
                it.setHasMipMap(true)
                file.setLastModified(clock())
            }
        }

    /** Marks [origin]'s file as just used: its site was visited. False when it is gone. */
    private suspend fun touch(origin: String): Boolean =
        withContext(io) { File(directory, fileName(origin)).setLastModified(clock()) }

    private suspend fun write(
        origin: String,
        icon: Bitmap,
    ) = withContext(NonCancellable + io) {
        try {
            directory.mkdirs()
            val file = File(directory, fileName(origin))
            val partial = File(directory, file.name + PARTIAL_SUFFIX)
            partial.outputStream().use { out ->
                if (!icon.compress(Bitmap.CompressFormat.PNG, 100, out)) throw IOException("Not encoded")
            }
            if (!partial.renameTo(file)) throw IOException("Could not move the icon into place")
            file.setLastModified(clock())
            prune()
        } catch (e: IOException) {
            onError("Could not save a favicon", e)
        }
    }

    private suspend fun prune() {
        val stored = directory.listFiles().orEmpty()
        if (stored.size <= maxFiles) return
        val kept = pinned().map(::fileName).toSet()
        stored
            .filter { it.name !in kept }
            .sortedBy { it.lastModified() }
            .take(stored.size - maxFiles)
            .forEach { it.delete() }
    }

    /** A hash, so any origin makes a safe name and the directory does not list the sites visited. */
    private fun fileName(origin: String): String =
        MessageDigest.getInstance("SHA-256").digest(origin.toByteArray()).toHexString() + EXTENSION

    private fun changed() = mutableChanges.update { it + 1 }

    private companion object {
        /** A few kilobytes each. */
        const val MAX_FILES = 500
        const val MAX_IN_MEMORY = 100
        const val EXTENSION = ".png"
        const val PARTIAL_SUFFIX = ".partial"
    }
}
