package org.iloni.fetch.downloads

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.data.downloads.DownloadStatus
import org.iloni.fetch.core.engine.DownloadRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

@RunWith(AndroidJUnit4::class)
class DownloadNotificationsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val platform = context.getSystemService(NotificationManager::class.java)
    private val storage = FakeDownloadStorage()

    private val posted: List<Notification> get() = platform.activeNotifications.map { it.notification }
    private val Notification.title get() = extras.getString(Notification.EXTRA_TITLE)
    private val Notification.text get() = extras.getString(Notification.EXTRA_TEXT)
    private val Notification.progress get() = extras.getInt(Notification.EXTRA_PROGRESS)
    private val Notification.isIndeterminate get() = extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE)

    private val half = item(1, "slides.pdf", 1_000_000, 4_000_000)

    private fun item(
        id: Long,
        name: String,
        arrived: Long,
        total: Long,
    ) = DownloadItem(id, name, "application/pdf", DownloadStatus.Running, total, arrived)

    private fun request(
        name: String,
        body: String = "%PDF",
        isPrivate: Boolean = false,
    ) = DownloadRequest(
        "https://example.com/$name",
        name,
        "application/pdf",
        isPrivate = isPrivate,
        skipConfirmation = true,
        body = TestBody(body),
    )

    private fun TestScope.manager() =
        FetchDownloadManager(
            storage = storage,
            system = FakeSystemDownloadManager(),
            repository = InMemoryDownloadRepository(),
            scope = this,
            io = StandardTestDispatcher(testScheduler),
            types = TestFileTypes,
            onError = { _, _ -> },
        )

    private fun TestScope.notifications(manager: FetchDownloadManager = manager()) =
        DownloadNotifications(
            context,
            CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
            manager,
        )

    @Test
    fun oneDownloadShowsItsNameAndProgress() =
        runTest {
            val notification = notifications().progressOf(listOf(half))

            assertEquals("slides.pdf", notification.title)
            assertEquals("1.0 MB of 4.0 MB", notification.text)
            assertEquals(250, notification.progress)
            assertFalse(notification.isIndeterminate)
            assertEquals(listOf("Cancel"), notification.actions.map { it.title })
        }

    @Test
    fun severalDownloadsShareOneNotification() =
        runTest {
            val both = notifications().progressOf(listOf(half, item(2, "b.pdf", 2_000_000, 2_000_000)))
            assertEquals("Downloading 2 files", both.title)
            assertEquals("3.0 MB of 6.0 MB", both.text)
            assertEquals(500, both.progress)
            assertEquals(listOf("Cancel all"), both.actions.map { it.title })

            val unknown = notifications().progressOf(listOf(half, item(2, "b.pdf", 2_000_000, -1)))
            assertEquals("3.0 MB", unknown.text)
            assertTrue(unknown.isIndeterminate)
        }

    @Test
    fun cancelStopsTheDownloadsItWasShownFor() =
        runTest {
            val notification = notifications().progressOf(listOf(half, item(-2, "b.pdf", 0, -1)))

            val intent = shadowOf(notification.actions.single().actionIntent).savedIntent

            assertEquals(DownloadActionReceiver::class.java.name, intent.component?.className)
            assertEquals(listOf(1L, -2L), intent.getLongArrayExtra(DownloadActionReceiver.EXTRA_IDS)?.toList())
        }

    @Test
    fun aDownloadStartsTheServiceAndAFinishedOneOpensItsFile() =
        runTest {
            val manager = manager()
            val notifications = notifications(manager)
            notifications.start()
            advanceUntilIdle()
            assertNull(shadowOf(context as android.app.Application).peekNextStartedService())

            manager.request(request("report.pdf"))
            advanceUntilIdle()
            // Posting is background work, which advanceUntilIdle does not see through.
            runCurrent()

            assertEquals(
                DownloadService::class.java.name,
                shadowOf(context).nextStartedService.component?.className,
            )
            val done = posted.single()
            assertNotEquals(
                "or its bar and Cancel are folded away",
                notifications.progressOf(listOf(half)).group,
                done.group,
            )
            assertEquals("report.pdf", done.title)
            assertEquals("Downloaded · 4 B", done.text)
            val open = shadowOf(done.contentIntent).savedIntent
            assertEquals(Intent.ACTION_VIEW, open.action)
            assertEquals(storage.files.keys.single(), open.data)
            assertTrue(open.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        }

    @Test
    fun aFailedDownloadSaysSoAndOpensTheList() =
        runTest {
            val manager = manager()
            notifications(manager).start()
            storage.capacity = 1

            manager.request(request("report.pdf"))
            advanceUntilIdle()

            val failed = posted.single()
            assertEquals("report.pdf", failed.title)
            assertEquals("Download failed", failed.text)
            assertEquals(
                DownloadNotifications.ACTION_SHOW_DOWNLOADS,
                shadowOf(failed.contentIntent).savedIntent.action,
            )
        }

    @Test
    fun aPrivateDownloadIsNeverNamedAndItsNotificationsGoWithPrivateBrowsing() =
        runTest {
            val manager = manager()
            val notifications = notifications(manager)
            notifications.start()
            manager.request(request("secret.pdf", isPrivate = true))
            manager.request(request("report.pdf"))
            advanceUntilIdle()
            storage.capacity = 1
            manager.request(request("hidden.pdf", isPrivate = true))
            advanceUntilIdle()

            val privates = platform.activeNotifications.filter { it.notification.title == "Private download" }
            assertEquals(2, privates.size)
            assertTrue(platform.activeNotifications.none { "secret" in it.toString() || "hidden" in "${it.tag}" })
            assertEquals("Private download", notifications.progressOf(listOf(half.copy(isPrivate = true))).title)

            manager.forgetPrivate()
            notifications.forgetPrivate()

            assertEquals(listOf("report.pdf"), posted.map { it.title })
        }

    @Test
    fun aPrivateDownloadThatEndsAsPrivateBrowsingDoesIsNotShownAfterIt() =
        runTest {
            val manager = manager()
            val notifications = notifications(manager)
            notifications.start()
            var ended = 0
            val endPrivateBrowsing = {
                ended++
                manager.forgetPrivate()
                notifications.forgetPrivate()
            }

            storage.onPublish = endPrivateBrowsing
            manager.request(request("secret.pdf", isPrivate = true))
            advanceUntilIdle()
            runCurrent()
            assertEquals(1, ended)
            assertTrue("ended as the file was published", posted.isEmpty())

            storage.onPublish = {}
            storage.onSizeOf = endPrivateBrowsing
            manager.request(request("secret.pdf", isPrivate = true))
            advanceUntilIdle()
            runCurrent()
            assertEquals(2, ended)
            assertTrue("ended as the file was looked up", posted.isEmpty())

            assertTrue("the files are the user's", storage.files.values.none { it.isPending })
            assertEquals(2, storage.files.size)
        }

    @Test
    fun aDeletedFilesNotificationGoes() =
        runTest {
            val manager = manager()
            notifications(manager).start()
            manager.request(request("a.pdf"))
            manager.request(request("b.pdf"))
            manager.request(request("c.pdf", isPrivate = true))
            advanceUntilIdle()
            runCurrent()
            assertEquals(3, posted.size)

            manager.delete(manager.items.first().filter { it.fileName != "b.pdf" })
            advanceUntilIdle()
            runCurrent()

            assertEquals(listOf("b.pdf"), posted.map { it.title })
        }

    @Test
    fun aRenamedFilesNotificationGoesByItsNewNameWhileItIsShown() =
        runTest {
            val manager = manager()
            notifications(manager).start()
            manager.request(request("a.pdf"))
            manager.request(request("b.pdf"))
            advanceUntilIdle()
            runCurrent()
            val (a, b) = listOf("a.pdf", "b.pdf").map { name -> manager.items.first().single { it.fileName == name } }
            platform.cancelAll()
            manager.rename(b, "c.pdf")
            advanceUntilIdle()
            runCurrent()
            assertTrue("one the user swept away stays away", posted.isEmpty())

            manager.request(request("d.pdf"))
            advanceUntilIdle()
            runCurrent()
            val d = manager.items.first().single { it.fileName == "d.pdf" }
            manager.rename(d, "e.txt")
            manager.rename(a, "f.pdf")
            advanceUntilIdle()
            runCurrent()

            val left = posted.single()
            assertEquals("e.txt", left.title)
            assertEquals("text/plain", shadowOf(left.contentIntent).savedIntent.type)
        }
}
