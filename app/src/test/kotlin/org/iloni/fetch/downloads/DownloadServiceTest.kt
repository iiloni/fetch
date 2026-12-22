package org.iloni.fetch.downloads

import android.app.Notification
import android.content.pm.ServiceInfo
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.core.engine.DownloadRequest
import org.iloni.fetch.testing.TestFetchApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowPowerManager
import java.time.Duration

@RunWith(AndroidJUnit4::class)
@Config(application = TestFetchApplication::class)
class DownloadServiceTest {
    private val app = ApplicationProvider.getApplicationContext<TestFetchApplication>()
    private val manager = app.container.downloadManager

    private fun idleUntil(condition: () -> Boolean) {
        val deadline = System.nanoTime() + 20_000_000_000
        while (!condition()) {
            check(System.nanoTime() < deadline) { "Timed out" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    @Test
    fun itStaysInTheForegroundUntilTheLastDownloadEnds() {
        val body = ArrivingBody()
        manager.request(
            DownloadRequest("https://e.com/a", "a.pdf", "application/pdf", skipConfirmation = true, body = body),
        )
        val controller = Robolectric.buildService(DownloadService::class.java).create().startCommand(0, 1)
        val service = shadowOf(controller.get())

        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC, controller.get().foregroundServiceType)
        assertEquals(
            "Starting download",
            service.lastForegroundNotification.extras.getString(Notification.EXTRA_TITLE),
        )
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(service.isStoppedBySelf)
        val wakeLock = ShadowPowerManager.getLatestWakeLock()
        repeat(100) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(5)) }
        assertTrue("still awake after eight hours", wakeLock.isHeld)

        // Without a provider here the file cannot be made: the download ends, which is what counts.
        body.end()
        idleUntil { !manager.isSaving.value && service.isStoppedBySelf }
        assertTrue(service.isForegroundStopped)
        controller.destroy()
        assertFalse(wakeLock.isHeld)
    }

    @Test
    fun startedWithNothingLeftToSaveItStillGoesForegroundAndStops() {
        val controller = Robolectric.buildService(DownloadService::class.java).create().startCommand(0, 1)
        shadowOf(Looper.getMainLooper()).idle()

        val service = shadowOf(controller.get())
        assertEquals(DownloadNotifications.PROGRESS_ID, service.lastForegroundNotificationId)
        assertTrue(service.isForegroundStopped)
        assertTrue(service.isStoppedBySelf)
        controller.destroy()
    }
}
