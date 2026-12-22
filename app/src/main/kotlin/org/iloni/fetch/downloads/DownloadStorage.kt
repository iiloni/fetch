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
        // MediaStore adds an extension of its own when the type and the name disagree, so it is
        // told the name's type, not the site's: the user confirmed the name.
        val type = extensionOf(fileName)?.let { types.mimeTypeFor(it.lowercase(Locale.ROOT)) }
        val values =
            ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, type ?: DownloadRequest.DEFAULT_MIME_TYPE)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
        return resolver.insert(collection, values) ?: throw IOException("MediaStore refused the file")
    }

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

    private companion object {
        val NAME_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HHmmss", Locale.ROOT)
    }
}
