package org.iloni.fetch.media

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.session.PlaybackState
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.MediaPlaybackState
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

@RunWith(AndroidJUnit4::class)
class MediaSessionBridgeTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val notifications = shadowOf(context.getSystemService(NotificationManager::class.java))

    private fun posted(): Notification? = notifications.getNotification(MediaSessionBridge.NOTIFICATION_ID)

    @Test
    fun playingMediaPostsControlsAndTheirButtonsReachThePage() =
        runTest(UnconfinedTestDispatcher()) {
            val session = FakeEngineSession()
            session.update { it.copy(url = "https://www.example.com/talk", title = "A talk") }
            val bridge =
                MediaSessionBridge(
                    context,
                    backgroundScope,
                    MediaPlaybackTracker(backgroundScope, MutableStateFlow<EngineSession?>(session)),
                )
            bridge.start()
            assertNull(posted())

            session.updateMedia { it.playing() }

            val notification = posted()!!
            assertEquals("A talk", notification.extras.getString(Notification.EXTRA_TITLE))
            assertEquals("example.com", notification.extras.getString(Notification.EXTRA_TEXT))
            assertEquals("Pause", notification.actions[0].title)

            bridge.handle(MediaSessionBridge.ACTION_PAUSE)
            assertEquals(1, session.mediaPauses)
            assertEquals("Play", posted()!!.actions[0].title)

            bridge.handle(MediaSessionBridge.ACTION_STOP)
            assertEquals(1, session.mediaStops)

            session.updateMedia { it.deactivated() }
            assertNull("the notification goes with the media", posted())
        }

    @Test
    fun deniedFocusOrUnpluggedHeadphonesPauseThePage() =
        runTest(UnconfinedTestDispatcher()) {
            val session = FakeEngineSession()
            val bridge =
                MediaSessionBridge(
                    context,
                    backgroundScope,
                    MediaPlaybackTracker(backgroundScope, MutableStateFlow<EngineSession?>(session)),
                )
            bridge.start()
            val audio = shadowOf(context.getSystemService(AudioManager::class.java))

            audio.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
            session.updateMedia { it.playing() }
            assertEquals(1, session.mediaPauses)
            assertFalse(session.state.value.media.isPlaying)

            audio.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
            session.updateMedia { it.playing() }
            context.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(2, session.mediaPauses)
        }

    @Test
    fun aPrivateTabsMediaNeverShowsItsMetadata() =
        runTest(UnconfinedTestDispatcher()) {
            val session = FakeEngineSession(isPrivate = true)
            session.update { it.copy(url = "https://secret.example/", title = "Secret") }
            val bridge =
                MediaSessionBridge(
                    context,
                    backgroundScope,
                    MediaPlaybackTracker(backgroundScope, MutableStateFlow<EngineSession?>(session)),
                )
            bridge.start()

            session.updateMedia { it.playing().withMetadata("Secret song", "Secret band") }

            val extras = posted()!!.extras
            assertEquals("Playing in a private tab", extras.getString(Notification.EXTRA_TITLE))
            assertTrue(extras.getString(Notification.EXTRA_TEXT).isNullOrEmpty())
        }

    @Test
    fun aButtonLeftFromAnEndedProcessClearsTheNotification() =
        runTest(UnconfinedTestDispatcher()) {
            val bridge =
                MediaSessionBridge(
                    context,
                    backgroundScope,
                    MediaPlaybackTracker(backgroundScope, MutableStateFlow(null)),
                )
            bridge.start()

            bridge.handle(MediaSessionBridge.ACTION_PLAY)

            assertNull(posted())
        }

    @Test
    fun thePlaybackStateOffersWhatThePageSupports() {
        val playing = playbackStateOf(MediaPlaybackState().playing().withControls(canPlay = false, canPause = true))

        assertEquals(PlaybackState.STATE_PLAYING, playing.state)
        assertEquals(0L, playing.actions and PlaybackState.ACTION_PLAY)
        assertTrue(playing.actions and PlaybackState.ACTION_PAUSE != 0L)
        assertEquals(PlaybackState.STATE_PAUSED, playbackStateOf(MediaPlaybackState().activated()).state)
    }
}
