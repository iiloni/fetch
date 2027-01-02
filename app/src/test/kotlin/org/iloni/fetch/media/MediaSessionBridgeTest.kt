package org.iloni.fetch.media

import android.app.Activity
import android.app.Application
import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.media.AudioManager
import android.media.session.PlaybackState
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.MediaPlaybackState
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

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
            bridge.onServiceForeground()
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
    fun theServiceIsHeldWhilePlayingAndForAWhileAfterAPause() =
        runTest(UnconfinedTestDispatcher()) {
            val session = FakeEngineSession()
            val bridge = bridge(session)

            session.updateMedia { it.playing() }
            assertEquals(MediaPlaybackService::class.java.name, startedService())
            assertEquals(MediaHold.Awake, bridge.hold.value)
            bridge.onServiceForeground()

            bridge.handle(MediaSessionBridge.ACTION_PAUSE)
            assertEquals("the next track may be on its way", MediaHold.Awake, bridge.hold.value)
            testScheduler.advanceTimeBy(MediaSessionBridge.NEXT_TRACK_MS + 1)
            assertEquals(MediaHold.Resting, bridge.hold.value)
            testScheduler.advanceTimeBy(MediaSessionBridge.PAUSED_MS)
            assertEquals(MediaHold.None, bridge.hold.value)
            assertTrue("paused media keeps its notification", bridge.keepsNotification)
            bridge.onServiceEnded()

            bridge.handle(MediaSessionBridge.ACTION_PLAY)
            assertEquals(MediaHold.Awake, bridge.hold.value)
            assertEquals("it starts again", MediaPlaybackService::class.java.name, startedService())
        }

    @Test
    fun resumingInTimeKeepsTheServiceForGood() =
        runTest(UnconfinedTestDispatcher()) {
            val session = FakeEngineSession()
            val bridge = bridge(session)
            session.updateMedia { it.playing() }

            session.updateMedia { it.paused() }
            testScheduler.advanceTimeBy(5_000)
            session.updateMedia { it.playing() }
            testScheduler.advanceTimeBy(2 * MediaSessionBridge.PAUSED_MS)

            assertEquals(MediaHold.Awake, bridge.hold.value)
        }

    @Test
    fun stopEndsTheServiceAtOnce() =
        runTest(UnconfinedTestDispatcher()) {
            val session = FakeEngineSession()
            val bridge = bridge(session)
            session.updateMedia { it.playing() }

            bridge.handle(MediaSessionBridge.ACTION_STOP)

            assertEquals(MediaHold.None, bridge.hold.value)
        }

    @Test
    fun dismissingTheNotificationEndsItUntilSomethingPlaysAgain() =
        runTest(UnconfinedTestDispatcher()) {
            val session = FakeEngineSession()
            val bridge = bridge(session)
            session.updateMedia { it.playing() }

            bridge.handle(MediaSessionBridge.ACTION_DISMISS)
            assertEquals("what plays pauses", 1, session.mediaPauses)
            assertEquals(MediaHold.None, bridge.hold.value)
            assertNull(posted())
            session.updateMedia { it.withMetadata("Next", "") }
            assertNull("a page cannot bring it back", posted())

            bridge.handle(MediaSessionBridge.ACTION_PLAY)
            assertEquals("Next", posted()!!.extras.getString(Notification.EXTRA_TITLE))
            assertEquals(MediaHold.Awake, bridge.hold.value)
        }

    @Test
    fun outOfSightAPageHasAMomentToGoToItsNextTrack() =
        runTest(UnconfinedTestDispatcher()) {
            val session = FakeEngineSession()
            val bridge = bridge(session)
            session.updateMedia { it.playing().withMetadata("First", "") }
            bridge.onServiceForeground()

            session.updateMedia { it.deactivated() }
            assertEquals(MediaHold.Awake, bridge.hold.value)
            val between = posted()!!
            assertEquals("First", between.extras.getString(Notification.EXTRA_TITLE))
            assertEquals("only Stop", listOf("Stop"), between.actions.map { it.title })

            session.updateMedia { it.playing().withMetadata("Second", "") }
            testScheduler.advanceTimeBy(2 * MediaSessionBridge.NEXT_TRACK_MS)
            assertEquals("Second", posted()!!.extras.getString(Notification.EXTRA_TITLE))
            assertEquals(MediaHold.Awake, bridge.hold.value)

            session.updateMedia { it.deactivated() }
            testScheduler.advanceTimeBy(MediaSessionBridge.NEXT_TRACK_MS + 1)
            assertNull("there was no third", posted())
            assertEquals(MediaHold.None, bridge.hold.value)
        }

    @Test
    fun stopBetweenTwoTracksEndsItAtOnce() =
        runTest(UnconfinedTestDispatcher()) {
            val session = FakeEngineSession()
            val bridge = bridge(session)
            session.updateMedia { it.playing() }
            bridge.onServiceForeground()
            session.updateMedia { it.deactivated() }

            bridge.handle(MediaSessionBridge.ACTION_PLAY)
            assertEquals("nothing to play yet", MediaHold.Awake, bridge.hold.value)
            bridge.handle(MediaSessionBridge.ACTION_STOP)

            assertNull(posted())
            assertEquals(MediaHold.None, bridge.hold.value)
        }

    @Test
    fun onScreenMediaThatIsGoneEndsItAtOnce() =
        runTest(UnconfinedTestDispatcher()) {
            val session = FakeEngineSession()
            val bridge = bridge(session)
            val activity = Robolectric.buildActivity(Activity::class.java).create().start()
            session.updateMedia { it.playing() }
            bridge.onServiceForeground()

            session.updateMedia { it.deactivated() }

            assertNull(posted())
            assertEquals(MediaHold.None, bridge.hold.value)
            activity.stop().destroy()
        }

    @Test
    fun betweenTracksAPrivateTabStaysUnnamed() =
        runTest(UnconfinedTestDispatcher()) {
            val session = FakeEngineSession(isPrivate = true)
            session.update { it.copy(url = "https://secret.example/", title = "Secret") }
            val bridge = bridge(session)
            session.updateMedia { it.playing().withMetadata("Secret song", "Secret band") }
            bridge.onServiceForeground()

            session.updateMedia { it.deactivated() }

            assertEquals("Playing in a private tab", posted()!!.extras.getString(Notification.EXTRA_TITLE))
            val started = bridge.serviceNotification().extras
            assertEquals("Playing in a private tab", started.getString(Notification.EXTRA_TITLE))
        }

    @Test
    fun aRefusedServiceDoesNotCrashFetch() =
        runTest(UnconfinedTestDispatcher()) {
            val refusing =
                object : ContextWrapper(context) {
                    override fun getApplicationContext(): Context = this

                    override fun startForegroundService(service: Intent): ComponentName =
                        throw ForegroundServiceStartNotAllowedException("in the background")
                }
            val session = FakeEngineSession()
            val bridge =
                MediaSessionBridge(
                    refusing,
                    backgroundScope,
                    MediaPlaybackTracker(backgroundScope, MutableStateFlow<EngineSession?>(session)),
                )
            bridge.start()

            session.updateMedia { it.playing() }

            assertTrue(session.state.value.media.isPlaying)
            assertEquals("Pause", posted()!!.actions[0].title)
        }

    @Test
    fun outOfSightTheAudioIsAskedForOnceTheServiceIsUp() =
        runTest(UnconfinedTestDispatcher()) {
            val session = FakeEngineSession()
            val bridge = bridge(session)
            val audio = shadowOf(context.getSystemService(AudioManager::class.java))

            session.updateMedia { it.playing() }
            assertNull(audio.lastAudioFocusRequest)
            bridge.onServiceForeground()

            assertNotNull(audio.lastAudioFocusRequest)
        }

    @Test
    fun aTabLeftForAnotherMayGoToItsNextTrackToo() =
        runTest(UnconfinedTestDispatcher()) {
            val player = FakeEngineSession()
            val active = MutableStateFlow<EngineSession?>(player)
            val bridge = MediaSessionBridge(context, backgroundScope, MediaPlaybackTracker(backgroundScope, active))
            bridge.start()
            player.updateMedia { it.playing() }
            bridge.onServiceForeground()
            active.value = FakeEngineSession()

            player.updateMedia { it.deactivated() }
            player.updateMedia { it.playing().withMetadata("Second", "") }
            testScheduler.advanceTimeBy(2 * MediaSessionBridge.NEXT_TRACK_MS)

            assertEquals("Second", posted()!!.extras.getString(Notification.EXTRA_TITLE))
            assertEquals(MediaHold.Awake, bridge.hold.value)
        }

    @Test
    fun stoppedOrDismissedBetweenTracksTheNextDoesNotPlayOutOfSight() =
        runTest(UnconfinedTestDispatcher()) {
            for (action in listOf(MediaSessionBridge.ACTION_STOP, MediaSessionBridge.ACTION_DISMISS)) {
                val session = FakeEngineSession()
                val bridge = bridge(session)
                session.updateMedia { it.playing() }
                bridge.onServiceForeground()
                session.updateMedia { it.deactivated() }
                bridge.handle(action)

                session.updateMedia { it.playing() }

                assertFalse(action, session.state.value.media.isPlaying)
                assertEquals(action, MediaHold.None, bridge.hold.value)
                assertNull(action, posted())

                bridge.handle(MediaSessionBridge.ACTION_PLAY)
                assertTrue("the user may resume it", session.state.value.media.isPlaying)
                assertEquals(MediaHold.Awake, bridge.hold.value)
            }
        }

    @Test
    fun stoppingOneTabLeavesTheOtherItsService() =
        runTest(UnconfinedTestDispatcher()) {
            val first = FakeEngineSession()
            val second = FakeEngineSession()
            val active = MutableStateFlow<EngineSession?>(first)
            val bridge = MediaSessionBridge(context, backgroundScope, MediaPlaybackTracker(backgroundScope, active))
            bridge.start()
            first.updateMedia { it.playing() }
            active.value = second
            second.updateMedia { it.playing() }

            bridge.handle(MediaSessionBridge.ACTION_STOP)
            first.updateMedia { it.stopped() }
            assertEquals(MediaHold.Awake, bridge.hold.value)
            second.updateMedia { it.paused() }

            assertEquals("the other may go to its next track", MediaHold.Awake, bridge.hold.value)
        }

    @Test
    fun whatThePageSaysBeforeItPausesDoesNotBringADismissedNotificationBack() =
        runTest(UnconfinedTestDispatcher()) {
            // Gecko pauses a moment later than it is asked to.
            val session = FakeEngineSession()
            val late =
                object : EngineSession by session {
                    override fun pauseMedia() = Unit
                }
            val bridge = bridge(late)
            session.updateMedia { it.playing() }

            bridge.handle(MediaSessionBridge.ACTION_DISMISS)
            session.updateMedia { it.withMetadata("Still", "") }
            assertNull(posted())
            session.updateMedia { it.paused() }

            assertNull(posted())
            assertEquals(MediaHold.None, bridge.hold.value)
        }

    @Test
    fun pausedMediaThatGoesAwayLeavesNothing() =
        runTest(UnconfinedTestDispatcher()) {
            val session = FakeEngineSession()
            val bridge = bridge(session)
            session.updateMedia { it.playing() }
            bridge.onServiceForeground()
            session.updateMedia { it.paused() }
            testScheduler.advanceTimeBy(MediaSessionBridge.NEXT_TRACK_MS + 1)

            session.updateMedia { it.deactivated() }

            assertNull(posted())
            assertEquals(MediaHold.None, bridge.hold.value)
        }

    @Test
    @Config(sdk = [32])
    fun onAndroid12PausedMediaLetsGoSooner() =
        runTest(UnconfinedTestDispatcher()) {
            val session = FakeEngineSession()
            val bridge = bridge(session)
            session.updateMedia { it.playing() }
            session.updateMedia { it.paused() }
            testScheduler.advanceTimeBy(MediaSessionBridge.NEXT_TRACK_MS + 1)

            assertEquals(MediaHold.None, bridge.hold.value)
        }

    private fun TestScope.bridge(session: EngineSession) =
        MediaSessionBridge(
            context,
            backgroundScope,
            MediaPlaybackTracker(backgroundScope, MutableStateFlow<EngineSession?>(session)),
        ).also { it.start() }

    private fun startedService(): String? = shadowOf(context as Application).nextStartedService?.component?.className

    @Test
    fun thePlaybackStateOffersWhatThePageSupports() {
        val playing = playbackStateOf(MediaPlaybackState().playing().withControls(canPlay = false, canPause = true))

        assertEquals(PlaybackState.STATE_PLAYING, playing.state)
        assertEquals(0L, playing.actions and PlaybackState.ACTION_PLAY)
        assertTrue(playing.actions and PlaybackState.ACTION_PAUSE != 0L)
        assertEquals(PlaybackState.STATE_PAUSED, playbackStateOf(MediaPlaybackState().activated()).state)
    }
}
