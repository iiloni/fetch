package org.iloni.fetch.core.engine

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.engine.gecko.withFeatures
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mozilla.geckoview.MediaSession

class MediaPlaybackStateTest {
    @Test
    fun activatedMediaCanBeControlledButIsNotPlaying() {
        val media = MediaPlaybackState().activated()

        assertTrue(media.isActive)
        assertFalse(media.isPlaying)
        assertTrue(media.canPlay)
        assertTrue(media.canPause)
    }

    @Test
    fun playPauseAndStopMoveThePlayingFlag() {
        val playing = MediaPlaybackState().playing()
        assertTrue("playing activates media the engine did not announce", playing.isActive)
        assertTrue(playing.isPlaying)

        val paused = playing.paused()
        assertTrue(paused.isActive)
        assertFalse(paused.isPlaying)

        val stopped = playing.fullscreen(true).stopped()
        assertTrue("stopped media stays until the engine deactivates it", stopped.isActive)
        assertFalse(stopped.isPlaying)
        assertFalse(stopped.isFullscreen)
    }

    @Test
    fun deactivationForgetsEverything() {
        val media =
            MediaPlaybackState()
                .playing()
                .withMetadata("Song", "Band")
                .fullscreen(true, hasVideo = true, videoWidth = 1920, videoHeight = 1080)

        assertEquals(MediaPlaybackState(), media.deactivated())
    }

    @Test
    fun metadataIsTrimmedAndMissingValuesAreEmpty() {
        val media = MediaPlaybackState().withMetadata("  Title ", null)

        assertEquals("Title", media.title)
        assertEquals("", media.artist)
    }

    @Test
    fun fullscreenReportsTheVideoAndLeavingKeepsItsSize() {
        val entered =
            MediaPlaybackState().playing().fullscreen(
                true,
                hasVideo = true,
                videoWidth = 1280,
                videoHeight = 720,
            )
        assertTrue(entered.isFullscreen)
        assertTrue(entered.hasVideo)
        assertEquals(1280, entered.videoWidth)

        val left = entered.fullscreen(false)
        assertFalse(left.isFullscreen)
        assertTrue(left.hasVideo)
        assertEquals(720, left.videoHeight)
        assertEquals(0, MediaPlaybackState().fullscreen(true, videoWidth = -3).videoWidth)
    }

    @Test
    fun featuresChooseTheControls() {
        val active = MediaPlaybackState().activated()

        val pauseOnly = active.withFeatures(MediaSession.Feature.PAUSE or MediaSession.Feature.SEEK_TO)
        assertFalse(pauseOnly.canPlay)
        assertTrue(pauseOnly.canPause)

        val none = pauseOnly.withFeatures(MediaSession.Feature.NONE)
        assertTrue("no declared handlers keeps Gecko's own play and pause", none.canPlay)
        assertTrue(none.canPause)
    }

    @Test
    fun aFakeSessionPlaysMediaAsTheEngineWould() =
        runTest {
            val session = FakeEngineSession()
            session.playMedia()
            assertFalse("no media: nothing to play", session.state.value.media.isActive)
            assertEquals(1, session.mediaPlays)

            session.updateMedia { it.activated().withMetadata("Talk", "Speaker") }
            session.playMedia()
            assertTrue(session.state.value.media.isPlaying)
            session.pauseMedia()
            assertFalse(session.state.value.media.isPlaying)
            session.stopMedia()
            assertEquals(1, session.mediaStops)

            session.playMedia()
            session.close()
            assertEquals("closing lets the media go", MediaPlaybackState(), session.state.value.media)
        }

    @Test
    fun aFakeSessionReportsDownloads() =
        runTest {
            val session = FakeEngineSession(isPrivate = true)
            val events = mutableListOf<EngineEvent>()
            val job = launch(UnconfinedTestDispatcher(testScheduler)) { session.events.toList(events) }
            val request = DownloadRequest("https://e.com/a.pdf", "a.pdf", "application/pdf", isPrivate = true)

            session.requestDownload(request)

            assertEquals(listOf(EngineEvent.DownloadRequested(request)), events)
            job.cancel()
        }
}
