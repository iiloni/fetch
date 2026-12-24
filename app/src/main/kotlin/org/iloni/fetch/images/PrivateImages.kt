package org.iloni.fetch.images

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.provider.OpenableColumns
import java.io.FileNotFoundException
import java.util.UUID

/**
 * Pictures copied or shared from private tabs, in memory alone, for [PrivateImageProvider] to give out.
 * One per process, as Android makes the provider itself. Safe to use from any thread.
 */
internal object PrivateImages {
    class Image(
        val fileName: String,
        val mimeType: String,
        val bytes: ByteArray,
    )

    /** The oldest first. */
    private val images = LinkedHashMap<String, Image>()

    /** Keeps [image] and returns its id, letting go of the oldest while there are more than [MAX_BYTES] in all. */
    @Synchronized
    fun add(image: Image): String {
        val id = UUID.randomUUID().toString()
        images[id] = image
        while (images.size > 1 && images.values.sumOf { it.bytes.size.toLong() } > MAX_BYTES) {
            images.remove(images.keys.first())
        }
        return id
    }

    @Synchronized
    fun remove(id: String) {
        images.remove(id)
    }

    @Synchronized
    fun find(id: String): Image? = images[id]

    @Synchronized
    fun clear() = images.clear()

    const val MAX_BYTES = 48L * 1_024 * 1_024
}

/**
 * Lets the app a private tab's picture was handed to read it out of Fetch's memory. No file is made of
 * it, here or in a cache. Not exported: an app needs Android's grant for the one address.
 */
class PrivateImageProvider : ContentProvider() {
    private val reads by lazy { Handler(HandlerThread("private-images").apply { start() }.looper) }

    override fun onCreate(): Boolean = true

    private fun find(uri: Uri): PrivateImages.Image? = uri.lastPathSegment?.let(PrivateImages::find)

    override fun getType(uri: Uri): String? = find(uri)?.mimeType

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        val image = find(uri) ?: return null
        val values = mapOf(OpenableColumns.DISPLAY_NAME to image.fileName, OpenableColumns.SIZE to image.bytes.size)
        val columns = projection?.filter { it in values }?.toTypedArray() ?: values.keys.toTypedArray()
        return MatrixCursor(columns, 1).apply { addRow(columns.map(values::get)) }
    }

    override fun openFile(
        uri: Uri,
        mode: String,
    ): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("Only for reading")
        val image = find(uri) ?: throw FileNotFoundException("Private browsing has ended, or another image replaced it")
        val storage = checkNotNull(context).getSystemService(StorageManager::class.java)
        return storage.openProxyFileDescriptor(ParcelFileDescriptor.MODE_READ_ONLY, BytesCallback(image.bytes), reads)
    }

    override fun insert(
        uri: Uri,
        values: ContentValues?,
    ): Uri? = throw UnsupportedOperationException()

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = throw UnsupportedOperationException()

    override fun delete(
        uri: Uri,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = throw UnsupportedOperationException()

    companion object {
        fun authority(packageName: String): String = "$packageName.private_images"
    }
}

/** A file that is [bytes] and nowhere else. */
internal class BytesCallback(
    private val bytes: ByteArray,
) : ProxyFileDescriptorCallback() {
    override fun onGetSize(): Long = bytes.size.toLong()

    override fun onRead(
        offset: Long,
        size: Int,
        data: ByteArray,
    ): Int {
        if (offset >= bytes.size) return 0
        val count = minOf(size.toLong(), bytes.size - offset).toInt()
        bytes.copyInto(data, 0, offset.toInt(), offset.toInt() + count)
        return count
    }

    override fun onRelease() = Unit
}
