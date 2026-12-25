package org.iloni.fetch.browser

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.testing.solidIcon
import org.iloni.fetch.testing.temporaryDirectory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

private const val PAGE = "https://example.com/a"
private const val OTHER = "https://other.example/"

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FaviconStoreTest {
    private val directory = temporaryDirectory()
    private var now = 1_000_000L

    /** A store on [directory]: a second one is the app's next run. */
    private fun TestScope.store(
        maxFiles: Int = 500,
        pinned: List<String> = emptyList(),
    ) = FaviconStore(
        directory,
        io = StandardTestDispatcher(testScheduler),
        maxFiles = maxFiles,
        pinned = { pinned },
        clock = { now },
        onError = { message, error -> throw AssertionError(message, error) },
    )

    private fun files() = directory.listFiles().orEmpty().toList()

    private fun Bitmap?.color() = this?.getPixel(width / 2, height / 2)

    @Test
    fun anIconServesItsWholeSiteAndNoOther() =
        runTest {
            val store = store()
            store.save(PAGE, isPrivate = false, solidIcon(Color.RED))
            assertEquals(Color.RED, store.load("https://example.com/another?q=1", isPrivate = false).color())
            assertNotNull("from the first frame", store.cached("https://EXAMPLE.com/", isPrivate = false))
            for (elsewhere in listOf(OTHER, "http://example.com/", "https://example.com:8443/", "about:blank", "")) {
                assertNull(elsewhere, store.load(elsewhere, isPrivate = false))
            }
        }

    @Test
    fun regularIconsAreThereInTheNextRun() =
        runTest {
            store().save(PAGE, isPrivate = false, solidIcon(Color.RED))
            val next = store()
            assertNull("only read when asked for", next.cached(PAGE, isPrivate = false))
            assertEquals(Color.RED, next.load(PAGE, isPrivate = false).color())
            assertNotNull(next.cached(PAGE, isPrivate = false))
            assertFalse("a file name does not say which site it is", files().any { "example" in it.name })
        }

    @Test
    fun aPrivateIconNeverReachesTheDiskOrRegularBrowsing() =
        runTest {
            val store = store()
            store.save(PAGE, isPrivate = true, solidIcon(Color.RED))
            assertEquals(Color.RED, store.load(PAGE, isPrivate = true).color())
            assertNull(store.load(PAGE, isPrivate = false))
            assertTrue(files().isEmpty())

            store.clearPrivate()
            assertNull(store.load(PAGE, isPrivate = true))
        }

    @Test
    fun aPrivateTabDoesNotReadRegularIcons() =
        runTest {
            val store = store()
            store.save(PAGE, isPrivate = false, solidIcon(Color.RED))
            val written = files().single().lastModified()
            now += 60_000
            assertNull(store.cached(PAGE, isPrivate = true))
            assertNull(store.load(PAGE, isPrivate = true))
            assertEquals("nor leave a sign that it looked", written, files().single().lastModified())
            store.clearPrivate()
            assertNotNull("ending private browsing leaves them", store.load(PAGE, isPrivate = false))
        }

    @Test
    fun aNewIconReplacesTheOldAndTheSameOneChangesNothing() =
        runTest {
            val store = store()
            store.save(PAGE, isPrivate = false, solidIcon(Color.RED))
            val version = store.changes.value
            store.save(PAGE, isPrivate = false, solidIcon(Color.RED))
            assertEquals(version, store.changes.value)
            store.save(PAGE, isPrivate = false, solidIcon(Color.BLUE))
            assertTrue(store.changes.value > version)
            assertEquals(Color.BLUE, store().load(PAGE, isPrivate = false).color())
            assertEquals(1, files().size)
        }

    @Test
    fun theLeastRecentlyUsedFilesGoFirst() =
        runTest {
            val first = store(maxFiles = 2)
            for (site in listOf("one", "two")) {
                first.save("https://$site.example/", isPrivate = false, solidIcon(Color.RED))
                now += 60_000
            }
            // The next run shows the older one, then keeps a third.
            val next = store(maxFiles = 2)
            next.load("https://one.example/", isPrivate = false)
            now += 60_000
            next.save("https://three.example/", isPrivate = false, solidIcon(Color.RED))

            assertEquals(2, files().size)
            val last = store()
            assertNotNull(last.load("https://one.example/", isPrivate = false))
            assertNull(last.load("https://two.example/", isPrivate = false))
        }

    @Test
    fun aSiteVisitedAgainKeepsItsFileThoughItsIconWasInMemory() =
        runTest {
            val store = store(maxFiles = 2)
            for (site in listOf("one", "two", "one", "three")) {
                store.save("https://$site.example/", isPrivate = false, solidIcon(Color.RED))
                now += 60_000
            }
            val next = store()
            assertNotNull(next.load("https://one.example/", isPrivate = false))
            assertNull(next.load("https://two.example/", isPrivate = false))
        }

    @Test
    fun anIconComesBackAfterAndroidClearsTheCache() =
        runTest {
            val store = store()
            store.save(PAGE, isPrivate = false, solidIcon(Color.RED))
            files().forEach { it.delete() }
            store.save(PAGE, isPrivate = false, solidIcon(Color.RED))
            assertEquals(1, files().size)
        }

    @Test
    fun clearingKeepsOnlyTheOpenTabsSites() =
        runTest {
            val store = store()
            store.save(PAGE, isPrivate = false, solidIcon(Color.RED))
            store.save(OTHER, isPrivate = false, solidIcon(Color.RED))
            store.save(OTHER, isPrivate = true, solidIcon(Color.RED))
            store.clear(keepFor = listOf(PAGE, "about:blank"))
            for (run in listOf(store, store())) {
                assertNotNull(run.load(PAGE, isPrivate = false))
                assertNull(run.load(OTHER, isPrivate = false))
            }
            assertNotNull("private browsing ends on its own", store.load(OTHER, isPrivate = true))
            store.clear()
            assertTrue(files().isEmpty())
        }

    @Test
    fun pinnedSitesOutlastTheLimitAndClearing() =
        runTest {
            val store = store(maxFiles = 2, pinned = listOf("https://example.com", "https://never.example"))
            store.save(PAGE, isPrivate = false, solidIcon(Color.RED))
            for (site in listOf("one", "two", "three")) {
                now += 60_000
                store.save("https://$site.example/", isPrivate = false, solidIcon(Color.RED))
            }
            assertEquals("the others still make room", 2, files().size)
            assertNotNull("though used longest ago", store().load(PAGE, isPrivate = false))
            assertNotNull(store().load("https://three.example/", isPrivate = false))

            store.clear()
            for (run in listOf(store, store())) {
                assertEquals(Color.RED, run.load(PAGE, isPrivate = false).color())
                assertNull(run.load("https://three.example/", isPrivate = false))
            }
        }

    @Test
    fun anIconToBeReadBackIsAwaitedUntilItIsThereOrFoundGone() =
        runTest {
            val store = store()
            store.save(PAGE, isPrivate = false, solidIcon(Color.RED))
            store.save(OTHER, isPrivate = true, solidIcon(Color.RED))
            assertFalse("in memory", store.isAwaited(PAGE, isPrivate = false))
            store.trimMemory()
            assertTrue(store.isAwaited(PAGE, isPrivate = false))
            assertFalse("private browsing is not told", store.isAwaited(PAGE, isPrivate = true))
            assertFalse("nor tells", store.isAwaited(OTHER, isPrivate = false))
            store.load(PAGE, isPrivate = false)
            assertFalse(store.isAwaited(PAGE, isPrivate = false))

            store.trimMemory()
            files().forEach { it.delete() }
            assertNull(store.load(PAGE, isPrivate = false))
            assertFalse("gone", store.isAwaited(PAGE, isPrivate = false))

            store.save(PAGE, isPrivate = false, solidIcon(Color.RED))
            store.trimMemory()
            store.clear()
            assertFalse("cleared", store.isAwaited(PAGE, isPrivate = false))
        }

    @Test
    fun trimmingMemoryDropsOnlyWhatCanBeReadBack() =
        runTest {
            val store = store()
            store.save(PAGE, isPrivate = false, solidIcon(Color.RED))
            store.save(PAGE, isPrivate = true, solidIcon(Color.BLUE))
            store.trimMemory()
            assertNull(store.cached(PAGE, isPrivate = false))
            assertEquals(Color.RED, store.load(PAGE, isPrivate = false).color())
            assertEquals(Color.BLUE, store.cached(PAGE, isPrivate = true).color())
        }
}
