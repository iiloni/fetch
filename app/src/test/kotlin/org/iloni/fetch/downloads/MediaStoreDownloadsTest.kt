package org.iloni.fetch.downloads

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.time.LocalDateTime

@RunWith(AndroidJUnit4::class)
class MediaStoreDownloadsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val downloads = MediaStoreDownloads(context, TestFileTypes) { LocalDateTime.of(2026, 12, 22, 1, 18) }
    private lateinit var provider: FakeMediaProvider

    @Before
    fun registerProvider() {
        provider = Robolectric.setupContentProvider(FakeMediaProvider::class.java, MediaStore.AUTHORITY)
        provider.folder = folder.root
    }

    @Test
    fun aFileIsPendingInDownloadsUntilItIsPublished() {
        val uri = downloads.create("report.pdf")

        val row = provider.rows.values.single()
        assertEquals("content://media/external_primary/downloads", provider.insertedInto.toString())
        assertEquals("report.pdf", row.getAsString(MediaStore.Downloads.DISPLAY_NAME))
        assertEquals("application/pdf", row.getAsString(MediaStore.Downloads.MIME_TYPE))
        assertEquals("Download", row.getAsString(MediaStore.Downloads.RELATIVE_PATH))
        assertEquals(1, row.getAsInteger(MediaStore.Downloads.IS_PENDING))

        downloads.open(uri).use { it.write("hello".toByteArray()) }
        assertNull("an unfinished file cannot be opened", downloads.sizeOf(uri))

        assertEquals("report.pdf", downloads.publish(uri))
        assertEquals(0, row.getAsInteger(MediaStore.Downloads.IS_PENDING))
        assertEquals(5L, downloads.sizeOf(uri))
    }

    @Test
    fun aNameMediaStoreHasNoNumberLeftForGetsTheDate() {
        val names =
            listOf("export.csv", "LICENSE").map { name ->
                provider.exhausted = name
                downloads.publish(downloads.create(name))
            }

        assertEquals(listOf("export 2026-12-22 011800.csv", "LICENSE 2026-12-22 011800"), names)
        assertTrue(provider.rows.values.all { it.getAsInteger(MediaStore.Downloads.IS_PENDING) == 0 })
    }

    @Test
    fun aNameKeepsItsExtensionWhateverTypeTheSiteGave() {
        downloads.create("setup.unknown")
        downloads.create("LICENSE")
        downloads.create("PHOTO.PNG")

        assertEquals(
            listOf("application/octet-stream", "application/octet-stream", "image/png"),
            provider.rows.values.map { it.getAsString(MediaStore.Downloads.MIME_TYPE) },
        )
    }

    @Test
    fun aRefusedOrVanishedFileThrows() {
        val uri = downloads.create("a.txt")
        downloads.delete(uri)

        assertThrows(FileNotFoundException::class.java) { downloads.publish(uri) }
        provider.refuses = true
        assertThrows(IOException::class.java) { downloads.create("b.txt") }
    }

    @Test
    fun aFileDeletedOrTrashedByTheUserHasNoSize() {
        val deleted = downloads.create("a.txt").also { downloads.open(it).close() }
        val trashed = downloads.create("b.txt").also { downloads.open(it).close() }
        listOf(deleted, trashed).forEach(downloads::publish)
        assertEquals(0L, downloads.sizeOf(deleted))

        provider.fileOf(deleted).delete()
        provider.rows.getValue(ContentUris.parseId(trashed)).put(MediaStore.Downloads.IS_TRASHED, 1)

        assertNull("its row outlived it", downloads.sizeOf(deleted))
        assertNull(downloads.sizeOf(trashed))
        assertNull(downloads.sizeOf(ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, 99)))
    }

    private fun saved(
        name: String,
        content: String = "hello",
    ): ListedFile {
        val uri = downloads.create(name)
        downloads.open(uri).use { it.write(content.toByteArray()) }
        downloads.publish(uri)
        return ListedFile(uri, name, content.length.toLong(), ADDED_AT_MS)
    }

    private fun row(file: ListedFile) = provider.rows.getValue(ContentUris.parseId(file.uri))

    @Test
    fun aFinishedFileIsDeletedOnce() {
        val file = saved("a.txt")
        val other = saved("a (1).txt")

        assertTrue(downloads.deleteFinished(file))
        assertFalse("there is nothing left to delete", downloads.deleteFinished(file))

        assertEquals(setOf(ContentUris.parseId(other.uri)), provider.rows.keys)
    }

    @Test
    fun anotherFileAtTheSameAddressIsLeftAlone() {
        val notFetchs =
            saved(
                "a.txt",
            ).also { row(it).put(MediaStore.Downloads.OWNER_PACKAGE_NAME, "com.example.other") }
        val nobodys = saved("b.txt").also { row(it).putNull(MediaStore.Downloads.OWNER_PACKAGE_NAME) }
        val trashed = saved("c.txt").also { row(it).put(MediaStore.Downloads.IS_TRASHED, 1) }
        val unfinished = saved("d.txt").also { row(it).put(MediaStore.Downloads.IS_PENDING, 1) }
        val another = saved("e.txt").copy(name = "report.pdf", size = 3)
        val gone = saved("f.txt").also { provider.fileOf(it.uri).delete() }
        val elsewhere =
            saved("g.txt").let {
                it.copy(
                    uri =
                        it.uri
                            .buildUpon()
                            .authority("downloads")
                            .build(),
                )
            }

        for (file in listOf(notFetchs, nobodys, trashed, unfinished, another, gone, elsewhere)) {
            assertFalse(file.name, downloads.deleteFinished(file))
            assertNull(file.name, downloads.rename(file, "new.txt"))
        }
        assertEquals(7, provider.rows.size)
        assertTrue(provider.rows.values.none { it.getAsString(MediaStore.Downloads.DISPLAY_NAME) == "new.txt" })
    }

    @Test
    fun aFileRenamedOrEditedInAnotherAppIsStillTheSame() {
        val renamed = saved("a.txt").copy(name = "before.txt")
        val edited = saved("b.txt").copy(size = 1)

        assertTrue(downloads.isThere(renamed))
        assertTrue(downloads.deleteFinished(renamed))
        assertTrue(downloads.deleteFinished(edited))
    }

    @Test
    fun anotherFileOfTheSameSizeIsLeftAlone() {
        val january = saved("february.bin").copy(name = "january.bin", savedAtEpochMs = ADDED_AT_MS - 3_600_000)

        assertFalse(downloads.isThere(january))
        assertFalse(downloads.deleteFinished(january))
        assertNull(downloads.rename(january, "new.bin"))
        assertEquals("february.bin", row(january).getAsString(MediaStore.Downloads.DISPLAY_NAME))
    }

    @Test
    fun aFileThatIsThereButStaysThrows() {
        val file = saved("a.txt")
        provider.refuses = true

        assertThrows(IOException::class.java) { downloads.deleteFinished(file) }
        assertEquals(1, provider.rows.size)
    }

    @Test
    fun aRenamedFileHasItsNewNamesType() {
        val file = saved("a.pdf")

        assertEquals("b.txt", downloads.rename(file, "b.txt"))

        assertEquals("b.txt", row(file).getAsString(MediaStore.Downloads.DISPLAY_NAME))
        assertEquals("text/plain", row(file).getAsString(MediaStore.Downloads.MIME_TYPE))
        assertEquals(0, row(file).getAsInteger(MediaStore.Downloads.IS_PENDING))
        provider.exhausted = "c.txt"
        assertThrows(NameTakenException::class.java) { downloads.rename(file.copy(name = "b.txt"), "c.txt") }
    }

    @Test
    fun aNameCanChangeInItsCaseAlone() {
        val file = saved("photo.png")

        assertEquals("Photo.PNG", downloads.rename(file, "Photo.PNG"))
        provider.exhausted = "photo.png"
        assertThrows(NameTakenException::class.java) { downloads.rename(file.copy(name = "Photo.PNG"), "photo.png") }

        assertEquals("it is as before", "Photo.PNG", row(file).getAsString(MediaStore.Downloads.DISPLAY_NAME))
        assertEquals("image/png", row(file).getAsString(MediaStore.Downloads.MIME_TYPE))
    }

    @Test
    fun onlyFetchsOwnPendingFilesAreSweptAway() {
        downloads.deleteUnfinished()

        val (uri, extras) = provider.sweeps.single()
        assertEquals("content://media/external_primary/downloads", uri.toString())
        assertEquals(MediaStore.MATCH_ONLY, extras.getInt(MediaStore.QUERY_ARG_MATCH_PENDING))
        assertEquals("owner_package_name = ?", extras.getString(ContentResolver.QUERY_ARG_SQL_SELECTION))
        assertArrayEquals(
            arrayOf(context.packageName),
            extras.getStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS),
        )
    }

    /** As much of MediaStore as Fetch uses: rows, and files in [folder]. */
    class FakeMediaProvider : ContentProvider() {
        lateinit var folder: File
        val rows = linkedMapOf<Long, ContentValues>()
        val sweeps = mutableListOf<Pair<Uri, Bundle>>()
        var insertedInto: Uri? = null
        var refuses = false

        /** A name taken, with every number MediaStore would give it. */
        var exhausted: String? = null

        fun fileOf(uri: Uri) = File(folder, ContentUris.parseId(uri).toString())

        override fun onCreate() = true

        override fun insert(
            uri: Uri,
            values: ContentValues?,
        ): Uri? {
            if (refuses) return null
            insertedInto = uri
            val id = rows.size + 1L
            rows[id] =
                ContentValues(values).apply { put(MediaStore.Downloads.OWNER_PACKAGE_NAME, context?.packageName) }
            return ContentUris.withAppendedId(uri, id)
        }

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int {
            val row = rows[ContentUris.parseId(uri)] ?: return 0
            val name =
                values?.getAsString(MediaStore.Downloads.DISPLAY_NAME)
                    ?: row.getAsString(MediaStore.Downloads.DISPLAY_NAME)
            check(name != exhausted) { "Failed to build unique file" }
            val before = row.getAsString(MediaStore.Downloads.DISPLAY_NAME)
            row.putAll(values)
            // The same path to it, which it does not move the file to.
            if (name.equals(before, ignoreCase = true)) row.put(MediaStore.Downloads.DISPLAY_NAME, before)
            return 1
        }

        override fun delete(
            uri: Uri,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = if (refuses || rows.remove(ContentUris.parseId(uri)) == null) 0 else 1

        override fun delete(
            uri: Uri,
            extras: Bundle?,
        ): Int {
            if (extras?.containsKey(MediaStore.QUERY_ARG_MATCH_PENDING) != true) return super.delete(uri, extras)
            sweeps += uri to extras
            return 0
        }

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor {
            val columns = projection.orEmpty()
            return MatrixCursor(columns).apply {
                rows[ContentUris.parseId(uri)]?.let { row ->
                    addRow(
                        columns.map {
                            when (it) {
                                MediaStore.Downloads.DISPLAY_NAME, MediaStore.Downloads.OWNER_PACKAGE_NAME -> {
                                    row.getAsString(it)
                                }

                                MediaStore.Downloads.DATE_ADDED -> {
                                    ADDED_AT_MS / 1_000
                                }

                                else -> {
                                    row.getAsInteger(it) ?: 0
                                }
                            }
                        },
                    )
                }
            }
        }

        override fun openFile(
            uri: Uri,
            mode: String,
        ): ParcelFileDescriptor = ParcelFileDescriptor.open(fileOf(uri), ParcelFileDescriptor.parseMode(mode))

        override fun getType(uri: Uri): String? = null
    }

    private companion object {
        /** When every file was made, to the second as MediaStore has it. */
        const val ADDED_AT_MS = 1_798_000_000_000L
    }
}
