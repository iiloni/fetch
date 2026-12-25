package org.iloni.fetch.browser

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.testing.temporaryDirectory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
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

    @Test
    fun aSavedPictureIsAtHandUntilItsTabCloses() =
        runTest {
            val store = TabThumbnailStore(directory, io = StandardTestDispatcher(testScheduler))
            val old = picture()
            val new = picture()
            store.save("tab", isPrivate = false, old)
            assertSame(old, store.cached("tab"))
            store.save("tab", isPrivate = false, new)
            assertSame(new, store.cached("tab"))

            store.remove("tab")
            assertNull(store.cached("tab"))
            assertFalse(store.has("tab"))
        }

    @Test
    fun decodedPicturesStayWithinTheirLimit() =
        runTest {
            val size = picture().allocationByteCount
            val store =
                TabThumbnailStore(
                    directory,
                    io = StandardTestDispatcher(testScheduler),
                    maxDecodedBytes = size * 2,
                )
            repeat(3) { store.save("tab-$it", isPrivate = false, picture()) }

            assertEquals(size * 2, store.decodedBytes)
            assertTrue("the one let go of is still in its file", store.has("tab-0"))
            assertNotNull(store.load("tab-0"))
            assertEquals(size * 2, store.decodedBytes)
        }

    @Test
    fun trimmingLetsGoOfAllButWhatIsStillShown() =
        runTest {
            val store = TabThumbnailStore(directory, io = StandardTestDispatcher(testScheduler))
            val shown = picture()
            store.save("shown", isPrivate = false, shown)
            store.save("private", isPrivate = true, picture())

            store.trimMemory()

            assertEquals(0, store.decodedBytes)
            assertSame(shown, store.cached("shown"))
            assertEquals("kept again, as it is in use", shown.allocationByteCount, store.decodedBytes)
            assertNotNull("a private picture has nowhere to come back from", store.cached("private"))
        }

    @Test
    fun aPrivatePictureIsNeverWrittenAndGoesWithItsTab() =
        runTest {
            val store = TabThumbnailStore(directory, io = StandardTestDispatcher(testScheduler))
            store.save("private", isPrivate = true, picture())
            assertTrue(directory.listFiles().orEmpty().isEmpty())
            assertEquals("not among the regular ones", 0, store.decodedBytes)

            store.clearPrivate(listOf("private"))
            assertNull(store.cached("private"))
            assertFalse(store.has("private"))
        }

    @Test
    fun aPictureThatAndroidClearedIsNoLongerAwaited() =
        runTest {
            val store = TabThumbnailStore(directory, io = StandardTestDispatcher(testScheduler))
            File(directory, "gone.webp").writeText("x")
            store.retainOnly(setOf("gone"))
            assertTrue(store.has("gone"))
            File(directory, "gone.webp").delete()

            assertNull(store.load("gone"))
            assertFalse(store.has("gone"))
        }

    private fun picture() = Bitmap.createBitmap(48, 96, Bitmap.Config.ARGB_8888)
}
