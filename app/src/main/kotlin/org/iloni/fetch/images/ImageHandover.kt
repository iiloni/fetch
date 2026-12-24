package org.iloni.fetch.images

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.iloni.fetch.R
import org.iloni.fetch.core.engine.DownloadRequest
import org.iloni.fetch.core.engine.ImageProblem
import org.iloni.fetch.downloads.FileTypes
import org.iloni.fetch.downloads.sanitizeFileName
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

/** A picture another app can be let read, and nothing but it, at [uri]. */
data class HeldImage(
    val uri: Uri,
    val fileName: String,
    val mimeType: String,
    val isPrivate: Boolean,
)

/** What became of a picture meant for another app. */
sealed interface HandoverResult {
    data class Ready(
        val image: HeldImage,
    ) : HandoverResult

    data class Failed(
        val problem: ImageProblem,
    ) : HandoverResult
}

/**
 * Shares the pictures copied or shared from regular tabs, read-only and only from their own cache
 * directory (`res/xml/image_file_paths.xml`), apart from the self-updater's.
 */
class ImageFileProvider : FileProvider(R.xml.image_file_paths)

/**
 * Holds pictures for the apps the user copies or shares them to. Android hands over an address, which
 * the other app reads whenever it gets to it: a paste may come much later. So a regular tab's picture is
 * a file in [directory] for [KEPT_MS], or until browsing data is cleared, and a private tab's is only in
 * memory ([PrivateImages]) until private browsing ends. No app can read either unless Android was asked
 * to let it, for that one address.
 */
class ImageHandover(
    private val context: Context,
    private val directory: File = File(context.cacheDir, DIRECTORY),
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val types: FileTypes = FileTypes.Android,
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxBytes: Int = MAX_BYTES,
    private val timeoutMs: Long = TIMEOUT_MS,
    /** The address [ImageFileProvider] gives a file. */
    private val addressOf: (File) -> Uri = { sharedAddress(context, it) },
) {
    /** Takes in all of [request], which is closed whatever comes of it. A failure leaves nothing behind. */
    suspend fun hold(request: DownloadRequest): HandoverResult {
        val place = if (request.isPrivate) MemoryPlace() else FilePlace(File(directory, UUID.randomUUID().toString()))
        // Not a child of this coroutine: a read that is waiting for the engine cannot be ended, only left.
        val reading = CoroutineScope(io).async { place.take(request) }
        var result: HandoverResult = HandoverResult.Failed(ImageProblem.Unreachable)
        try {
            result = withTimeoutOrNull(timeoutMs) { reading.await() } ?: result
        } finally {
            if (result !is HandoverResult.Ready) {
                reading.cancel()
                request.close()
                CoroutineScope(io).launch {
                    reading.join()
                    place.discard()
                }
            }
        }
        return result
    }

    private fun Place.take(request: DownloadRequest): HandoverResult =
        try {
            val name = sanitizeFileName(request.fileName, request.mimeType, types)
            val body = request.body ?: throw IOException("The response has no body")
            when {
                request.contentLength > maxBytes -> {
                    HandoverResult.Failed(ImageProblem.TooLarge)
                }

                else -> {
                    val size = open(name, request.contentLength).use { body.copyAtMost(maxBytes, it) }
                    when {
                        size == null -> HandoverResult.Failed(ImageProblem.TooLarge)
                        size < request.contentLength -> HandoverResult.Failed(ImageProblem.Unreachable)
                        else -> HandoverResult.Ready(finish(name, request.mimeType))
                    }
                }
            }
        } catch (e: Exception) {
            // The site, the engine or a full disk; none has more to tell the user.
            Log.w(LOG_TAG, "Could not take in an image", e)
            HandoverResult.Failed(ImageProblem.Unreachable)
        } catch (e: OutOfMemoryError) {
            // A private tab's picture is one large allocation, and the browser's tabs are worth more.
            Log.w(LOG_TAG, "No memory for an image", e)
            HandoverResult.Failed(ImageProblem.TooLarge)
        } finally {
            request.close()
        }

    /** Deletes the files of pictures handed over more than [KEPT_MS] ago. */
    suspend fun tidy() =
        withContext(io) {
            val oldest = clock() - KEPT_MS
            directory
                .listFiles()
                .orEmpty()
                .filter { it.lastModified() < oldest }
                .forEach(File::deleteRecursively)
        }

    /** Deletes every file: they tell where the user has been. */
    suspend fun clear() {
        withContext(io) { directory.deleteRecursively() }
    }

    /** Private browsing ended, and its pictures with it. */
    fun forgetPrivate() = PrivateImages.clear()

    /** Where a picture goes while it is held. */
    private interface Place {
        /** [length] is what the site says is coming, negative when it does not. */
        fun open(
            name: String,
            length: Long,
        ): OutputStream

        fun finish(
            name: String,
            mimeType: String,
        ): HeldImage

        fun discard()
    }

    private inner class FilePlace(
        private val folder: File,
    ) : Place {
        private fun file(name: String) = File(folder, name)

        override fun open(
            name: String,
            length: Long,
        ): OutputStream {
            if (!folder.mkdirs()) throw IOException("No place for the image")
            return file(name).outputStream()
        }

        override fun finish(
            name: String,
            mimeType: String,
        ): HeldImage {
            // Its age counts from here, whatever clock the file system keeps.
            folder.setLastModified(clock())
            return HeldImage(addressOf(file(name)), name, mimeType, isPrivate = false)
        }

        override fun discard() {
            folder.deleteRecursively()
        }
    }

    private inner class MemoryPlace : Place {
        private var picture = PictureBytes(0)
        private var id: String? = null

        override fun open(
            name: String,
            length: Long,
        ): OutputStream = PictureBytes(length.coerceIn(0, maxBytes.toLong()).toInt()).also { picture = it }

        override fun finish(
            name: String,
            mimeType: String,
        ): HeldImage {
            val id = PrivateImages.add(PrivateImages.Image(name, mimeType, picture.whole())).also { this.id = it }
            val authority = PrivateImageProvider.authority(context.packageName)
            return HeldImage("content://$authority/$id".toUri(), name, mimeType, isPrivate = true)
        }

        // It may have been finished as private browsing ended.
        override fun discard() {
            id?.let(PrivateImages::remove)
        }
    }

    companion object {
        /** The cache directory [ImageFileProvider] shares. */
        const val DIRECTORY = "shared_images"

        /** Larger pictures can be saved; a private tab's has to fit in memory. */
        const val MAX_BYTES = 32 * 1_024 * 1_024
        const val KEPT_MS = 24 * 60 * 60 * 1_000L

        /** From the first bytes of the picture to the last. */
        const val TIMEOUT_MS = 60_000L

        private const val LOG_TAG = "FetchImages"

        fun authority(packageName: String): String = "$packageName.images"

        fun sharedAddress(
            context: Context,
            file: File,
        ): Uri = FileProvider.getUriForFile(context, authority(context.packageName), file)
    }
}

/** Bytes with room for [size], which are handed over without another copy when that is what came. */
private class PictureBytes(
    size: Int,
) : ByteArrayOutputStream(size) {
    fun whole(): ByteArray = if (count == buf.size) buf else toByteArray()
}

/** Copies everything to [output] and says how much that was, or null once it is more than [limit]. */
private fun InputStream.copyAtMost(
    limit: Int,
    output: OutputStream,
): Int? {
    val block = ByteArray(BLOCK_BYTES)
    var size = 0
    while (true) {
        val count = read(block)
        if (count < 0) return size
        size += count
        if (size > limit) return null
        output.write(block, 0, count)
    }
}

private const val BLOCK_BYTES = 64 * 1_024
