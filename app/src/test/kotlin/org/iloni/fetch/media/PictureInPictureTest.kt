package org.iloni.fetch.media

import org.iloni.fetch.core.engine.EngineSessionState
import org.iloni.fetch.core.engine.MediaPlaybackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PictureInPictureTest {
    private val video =
        MediaPlaybackState().playing().fullscreen(
            true,
            hasVideo = true,
            videoWidth = 1920,
            videoHeight = 1080,
        )

    @Test
    fun fullscreenPlaybackEntersOnItsOwnInTheVideosShape() {
        val spec = pictureInPictureSpec(EngineSessionState(isFullScreen = true, media = video))

        assertTrue(spec.autoEnter)
        assertEquals(1920 to 1080, spec.aspectWidth to spec.aspectHeight)
    }

    @Test
    fun pausedOrInlineMediaDoesNot() {
        assertFalse(pictureInPictureSpec(EngineSessionState(isFullScreen = true, media = video.paused())).autoEnter)
        assertFalse(pictureInPictureSpec(EngineSessionState(media = video.fullscreen(false))).autoEnter)
        assertFalse(pictureInPictureSpec(EngineSessionState(isFullScreen = true)).autoEnter)
        assertFalse(pictureInPictureSpec(null).autoEnter)
    }

    @Test
    fun aFullscreenMediaElementCountsWithoutPageFullscreen() {
        assertTrue(pictureInPictureSpec(EngineSessionState(media = video)).autoEnter)
    }

    @Test
    fun anUnknownSizeIsSixteenByNine() {
        assertEquals(16 to 9, clampedAspectRatio(0, 0))
        assertEquals(16 to 9, clampedAspectRatio(1280, -1))
    }

    @Test
    fun ratiosBeyondAndroidsLimitsAreClamped() {
        assertEquals("ultra-wide", 239 to 100, clampedAspectRatio(3000, 1000))
        assertEquals("very tall", 100 to 239, clampedAspectRatio(100, 1000))
        assertEquals("the limit itself is allowed", 239 to 100, clampedAspectRatio(239, 100))
        assertEquals(1080 to 1920, clampedAspectRatio(1080, 1920))
    }
}
