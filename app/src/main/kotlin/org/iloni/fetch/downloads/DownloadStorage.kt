package org.iloni.fetch.downloads

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import org.iloni.fetch.core.engine.DownloadRequest
import java.io.FileNotFoundException
import java.io.IOException
import java.io.OutputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * A finished file as the Downloads list has it: where it is, its name and size (-1 if unknown) when last seen, and
 * when Fetch began to save it.
 */
data class ListedFile(
    val uri: Uri,
    val name: String,
    val size: Long,
    val savedAtEpochMs: Long,
)

/** The Downloads folder has other files under a name and every number that could tell it apart. */
class NameTakenException : IOException("The name is taken")

/**
 * The public Downloads folder as Fetch writes to it, behind an interface so the bookkeeping
 * around it ([FetchDownloadManager]) is tested without the platform's. A file stays out of other
 * apps' sight from [create] until [publish]. Every call blocks: make it off the main thread. Any
 * may throw, a full disk being the likeliest reason.
 */
interface DownloadStorage {
    /** Makes room for a file called [fileName], which must be safe to save, and returns its address. */
    fun create(fileName: String): Uri

    /** Where to write the bytes of the unfinished file at [uri]. */
    fun open(uri: Uri): OutputStream

    /**
     * The file at [uri] is whole: other apps may see it. Returns the name it ended up with, another
     * than asked for if that was taken, or null if unknown. Throws if the file is gone.
     */
    fun publish(uri: Uri): String?

    /** Deletes the unfinished file at [uri]. */
    fun delete(uri: Uri)

    /** Deletes every unfinished file, which only a run of Fetch that ended early leaves behind. */
    fun deleteUnfinished()

    /** The size of the finished file at [uri], or null if there is none any more. */
    fun sizeOf(uri: Uri): Long?

    /** Whether [file] is still there and the file Fetch saved, not another that has its address now. */
    fun isThere(file: ListedFile): Boolean

    /**
     * Deletes the finished [file] for good. False if it is not there any more, or what is there is not the file
     * Fetch saved. Throws if it is, but stays.
     */
    fun deleteFinished(file: ListedFile): Boolean

    /**
     * Calls the finished [file] [newName], which must be safe to save. Returns the name it ended up with, numbered if
     * that was taken, or null if it is not there any more, as for [deleteFinished]. Throws [NameTakenException] when
     * there is no number left either.
     */
    fun rename(
        file: ListedFile,
        newName: String,
    ): String?
}

/**
 * [DownloadStorage] over `MediaStore`, which needs no permission for files Fetch itself made. The
 * system deletes a pending file that is a week old, should Fetch never get to.
 */
class MediaStoreDownloads(
    context: Context,
    private val types: FileTypes = FileTypes.Android,
    private val now: () -> LocalDateTime = LocalDateTime::now,
) : DownloadStorage {
    private val resolver = context.applicationContext.contentResolver
    private val packageName = context.packageName
    private val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    override fun create(fileName: String): Uri {
        val values =
            ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, typeOf(fileName))
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
        return resolver.insert(collection, values) ?: throw IOException("MediaStore refused the file")
    }

    /**
     * MediaStore adds an extension of its own when the type and the name disagree, so it is told the
     * name's type, not the site's: the user confirmed the name.
     */
    private fun typeOf(fileName: String): String =
        extensionOf(fileName)?.let { types.mimeTypeFor(it.lowercase(Locale.ROOT)) } ?: DownloadRequest.DEFAULT_MIME_TYPE

    override fun open(uri: Uri): OutputStream =
        resolver.openOutputStream(uri, "w") ?: throw IOException("MediaStore did not open the file")

    override fun publish(uri: Uri): String? {
        try {
            show(uri)
        } catch (e: IllegalStateException) {
            // MediaStore numbers a name that is taken, but gives up after " (31)".
            show(uri, datedName(nameOf(uri) ?: throw e))
        }
        return nameOf(uri)
    }

    private fun show(
        uri: Uri,
        newName: String? = null,
    ) {
        val values = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
        newName?.let { values.put(MediaStore.Downloads.DISPLAY_NAME, it) }
        if (resolver.update(uri, values, null, null) == 0) throw FileNotFoundException("The file is gone")
    }

    private fun nameOf(uri: Uri): String? =
        resolver.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null)?.use { row ->
            if (row.moveToFirst()) row.getString(0) else null
        }

    /** "export.csv" as "export 2026-12-22 011800.csv". */
    private fun datedName(name: String): String {
        val suffix = extensionOf(name)?.let { ".$it" }.orEmpty()
        return "${name.removeSuffix(suffix)} ${NAME_DATE.format(now())}$suffix"
    }

    override fun delete(uri: Uri) {
        resolver.delete(uri, null, null)
    }

    override fun deleteUnfinished() {
        val ownPending =
            Bundle().apply {
                putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_ONLY)
                putString(
                    ContentResolver.QUERY_ARG_SQL_SELECTION,
                    "${MediaStore.Downloads.OWNER_PACKAGE_NAME} = ?",
                )
                putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf(packageName))
            }
        resolver.delete(collection, ownPending)
    }

    override fun sizeOf(uri: Uri): Long? {
        val columns = arrayOf(MediaStore.Downloads.IS_PENDING, MediaStore.Downloads.IS_TRASHED)
        val isFinished =
            resolver.query(uri, columns, null, null)?.use { row ->
                row.moveToFirst() && row.getInt(0) == 0 && row.getInt(1) == 0
            } ?: false
        if (!isFinished) return null
        // The row can outlive its file, so the file itself is asked.
        return try {
            resolver.openFileDescriptor(uri, "r")?.use { it.statSize }
        } catch (_: FileNotFoundException) {
            null
        }
    }

    override fun deleteFinished(file: ListedFile): Boolean {
        if (!isThere(file)) return false
        if (resolver.delete(file.uri, null, null) == 0) throw IOException("MediaStore did not delete the file")
        return true
    }

    override fun rename(
        file: ListedFile,
        newName: String,
    ): String? {
        if (!isThere(file)) return null
        val oldName = nameOf(file.uri) ?: return null
        val isSameButForCase = newName != oldName && newName.equals(oldName, ignoreCase = true)
        // To MediaStore these are one name, and it would change nothing: the file goes by another in between.
        if (isSameButForCase && !call(file.uri, "~$newName")) return null
        try {
            if (!call(file.uri, newName)) return null
        } catch (e: Exception) {
            if (isSameButForCase) call(file.uri, oldName)
            throw e
        }
        return nameOf(file.uri) ?: newName
    }

    /** Gives the file at [uri] the name [name], or that with a number. False if it is gone. */
    private fun call(
        uri: Uri,
        name: String,
    ): Boolean {
        val values =
            ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, typeOf(name))
            }
        return try {
            resolver.update(uri, values, null, null) != 0
        } catch (e: IllegalStateException) {
            throw NameTakenException().apply { initCause(e) }
        }
    }

    /**
     * Addresses begin anew when Android has to rebuild its MediaStore, so one from before can lead to another file: it
     * must be a finished one of Fetch's own with the name it had. One the user renamed in another app is known by its
     * size and when it was made, as its size alone may be another's too.
     */
    override fun isThere(file: ListedFile): Boolean {
        val uri = file.uri
        if (uri.scheme != ContentResolver.SCHEME_CONTENT || uri.authority != MediaStore.AUTHORITY) return false
        val columns =
            arrayOf(
                MediaStore.Downloads.OWNER_PACKAGE_NAME,
                MediaStore.Downloads.DISPLAY_NAME,
                MediaStore.Downloads.DATE_ADDED,
            )
        val (name, addedAtEpochMs) =
            resolver.query(uri, columns, null, null)?.use { row ->
                if (!row.moveToFirst() || row.getString(0) != packageName) return@use null
                row.getString(1) to TimeUnit.SECONDS.toMillis(row.getLong(2))
            } ?: return false
        val size = sizeOf(uri) ?: return false
        return name == file.name ||
            (size == file.size && abs(addedAtEpochMs - file.savedAtEpochMs) <= MADE_WITHIN_MS)
    }

    private companion object {
        /** A file is made just before its entry in the list. */
        const val MADE_WITHIN_MS = 60_000L
        val NAME_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HHmmss", Locale.ROOT)
    }
}
