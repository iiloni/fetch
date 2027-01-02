package org.iloni.fetch.media

import android.app.Notification
import android.app.NotificationManager
import android.content.pm.ServiceInfo
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.TestFetchApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowPowerManager
import java.time.Duration

@RunWith(AndroidJUnit4::class)
@Config(application = TestFetchApplication::class)
class MediaPlaybackServiceTest {
    private val app = ApplicationProvider.getApplicationContext<TestFetchApplication>()
    private val media = app.container.media
    private val notifications = shadowOf(app.getSystemService(NotificationManager::class.java))

    private fun idle(time: Duration = Duration.ZERO) = shadowOf(Looper.getMainLooper()).idleFor(time)

    private fun playing(): FakeEngineSession {
        media.start()
        app.container.browser.openTab("https://example.com/", isPrivate = false)
        idle()
        val session = app.container.browser.session.value as FakeEngineSession
        session.updateMedia { it.playing().withMetadata("A song", "A band") }
        idle()
        return session
    }

    private fun startService(): ServiceController<MediaPlaybackService> =
        Robolectric
            .buildService(MediaPlaybackService::class.java)
            .create()
            .startCommand(0, 1)
            .also { idle() }

    @Test
    fun itHoldsTheNotificationAndTheProcessorWhileMediaPlays() {
        val session = playing()
        val controller = startService()
        val service = shadowOf(controller.get())

        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK, controller.get().foregroundServiceType)
        assertEquals(MediaSessionBridge.NOTIFICATION_ID, service.lastForegroundNotificationId)
        assertEquals("A song", service.lastForegroundNotification.extras.getString(Notification.EXTRA_TITLE))
        val wakeLock = ShadowPowerManager.getLatestWakeLock()
        repeat(20) { idle(Duration.ofMinutes(5)) }
        assertTrue(wakeLock.isHeld)
        assertFalse(service.isStoppedBySelf)

        session.updateMedia { it.paused() }
        idle(Duration.ofMinutes(1))
        assertFalse("paused, the phone may sleep", wakeLock.isHeld)
        assertFalse(service.isStoppedBySelf)
        idle(Duration.ofMinutes(10))
        assertTrue(service.isStoppedBySelf)
        assertNotNull(
            "paused media keeps its notification",
            notifications.getNotification(MediaSessionBridge.NOTIFICATION_ID),
        )
        controller.destroy()
    }

    @Test
    fun closingTheTabEndsIt() {
        playing()
        val controller = startService()
        app.container.browser.tabs.value.activeTabId
            ?.let { app.container.browser.closeTab(it) }
        // Out of sight, as no activity is there: as long as a next track may take.
        idle(Duration.ofMillis(MediaSessionBridge.NEXT_TRACK_MS + 1))

        assertTrue(shadowOf(controller.get()).isStoppedBySelf)
        assertNull(notifications.getNotification(MediaSessionBridge.NOTIFICATION_ID))
        controller.destroy()
        assertFalse(ShadowPowerManager.getLatestWakeLock().isHeld)
    }

    @Test
    fun startedWithNothingLeftToPlayItStillGoesForegroundAndStops() {
        val controller = startService()
        val service = shadowOf(controller.get())

        assertEquals(MediaSessionBridge.NOTIFICATION_ID, service.lastForegroundNotificationId)
        assertTrue(service.isForegroundStopped)
        assertTrue(service.isStoppedBySelf)
        controller.destroy()
    }

    @Test
    fun swipedOutOfTheAppSwitcherFetchFallsSilent() {
        val session = playing()
        val controller = startService()

        controller.get().onTaskRemoved(null)
        idle()

        assertEquals(1, session.mediaPauses)
        assertTrue(shadowOf(controller.get()).isStoppedBySelf)
        assertNull(notifications.getNotification(MediaSessionBridge.NOTIFICATION_ID))
        controller.destroy()
    }
}
