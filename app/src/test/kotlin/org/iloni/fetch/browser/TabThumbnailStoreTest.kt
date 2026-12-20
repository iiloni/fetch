package org.iloni.fetch.browser

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.testing.temporaryDirectory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class TabThumbnailStoreTest {
    private val directory = temporaryDirectory()

    @Test
    fun retainingKeepsTheKeptTabsPicturesAndTheOnesBeingWritten() =
        runTest {
            val store = TabThumbnailStore(directory, io = StandardTestDispatcher(testScheduler))
            listOf("kept.webp", "writing.webp.partial", "closed.webp", "closed.webp.partial", "stray.txt")
                .forEach { File(directory, it).writeText("x") }

            store.retainOnly(setOf("kept", "writing"))

            assertEquals(
                setOf("kept.webp", "writing.webp.partial"),
                directory
                    .listFiles()
                    .orEmpty()
                    .map { it.name }
                    .toSet(),
            )
            assertEquals(File(directory, "kept.webp").path, store.savedPath("kept"))
            assertNull("a picture still being written is not saved yet", store.savedPath("writing"))
        }
}
