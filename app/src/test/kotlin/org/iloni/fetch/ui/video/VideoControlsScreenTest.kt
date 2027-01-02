package org.iloni.fetch.ui.video

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.core.data.settings.VideoControlsMode
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.EngineEvent
import org.iloni.fetch.core.engine.PageVideo
import org.iloni.fetch.core.engine.VideoCommand
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Fetch's controls over a fullscreen video (spec: Video controls). */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class VideoControlsScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val session = FakeEngineSession()
    private var mode by mutableStateOf(VideoControlsMode.Button)
    private var isAside by mutableStateOf(false)
    private var pageTaps = 0
    private var pageBacks = 0
    private var shrunk: PageVideo? = null

    private fun show(
        mode: VideoControlsMode = VideoControlsMode.Button,
        video: PageVideo? = PLAYING,
    ) {
        this.mode = mode
        session.update { it.copy(isFullScreen = true) }
        session.video.value = video
        compose.setContent {
            FetchTheme {
                BackHandler { pageBacks++ }
                Box(Modifier.fillMaxSize().clickable { pageTaps++ })
                VideoControlsHost(session, this.mode, isAside, onPictureInPicture = { shrunk = it })
            }
        }
        compose.waitForIdle()
    }

    private fun node(tag: String) = compose.onNodeWithTag(tag)

    private fun tapVideo() {
        compose.onRoot().performTouchInput { click(percentOffset(0.5f, 0.1f)) }
        compose.waitForIdle()
    }

    private fun idle() {
        compose.mainClock.advanceTimeBy(IDLE_MS + 1_000)
        compose.waitForIdle()
    }

    private fun back() {
        compose.waitForIdle()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private val commands get() = session.videoCommands.filterNot { it is VideoCommand.Cover }
    private val isCovered get() =
        session.videoCommands.lastOrNull { it is VideoCommand.Cover } ==
            VideoCommand.Cover(true)

    @Test
    fun theSitesControlsWorkUntilTheButtonIsTapped() {
        show()
        node(VIDEO_OPEN_TAG).assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        tapVideo()
        assertEquals(1, pageTaps)
        assertFalse(isCovered)

        node(VIDEO_OPEN_TAG).performClick()
        node(VIDEO_PLAY_TAG).assertIsDisplayed()
        node(VIDEO_OPEN_TAG).assertDoesNotExist()
        assertTrue("the site's make way", isCovered)
        tapVideo()
        assertEquals("the page hears of no touch", 1, pageTaps)
        assertFalse(isCovered)
    }

    @Test
    fun theButtonGoesByItselfAndComesBackWithATapOnThePage() {
        show()
        idle()
        node(VIDEO_OPEN_TAG).assertDoesNotExist()
        compose.runOnIdle { session.emit(EngineEvent.PageTapped) }
        node(VIDEO_OPEN_TAG).assertIsDisplayed()
    }

    @Test
    fun insteadOfTheSitesTheyAreThereFromTheStart() {
        show(VideoControlsMode.Instead)
        node(VIDEO_PLAY_TAG).assertIsDisplayed()
        node(VIDEO_SITE_TAG).performClick()
        node(VIDEO_PLAY_TAG).assertDoesNotExist()
        assertFalse(isCovered)
        tapVideo()
        assertEquals("the site's work again", 1, pageTaps)
        node(VIDEO_OPEN_TAG).assertIsDisplayed()
    }

    @Test
    fun theyFadeWhileItPlaysAndStayWhileItIsPaused() {
        show(VideoControlsMode.Instead)
        idle()
        node(VIDEO_PLAY_TAG).assertDoesNotExist()
        assertFalse("subtitles the site draws are back", isCovered)
        tapVideo()
        node(VIDEO_PLAY_TAG).assertIsDisplayed()
        compose.runOnIdle { session.video.value = PLAYING.copy(isPlaying = false) }
        idle()
        node(VIDEO_PLAY_TAG).assertIsDisplayed()
        assertEquals(0, pageTaps)
    }

    @Test
    fun theyDoWhatTheySay() {
        show(VideoControlsMode.Instead)
        node(VIDEO_PLAY_TAG).performClick()
        compose.runOnIdle { session.video.value = PLAYING.copy(isPlaying = false) }
        node(VIDEO_PLAY_TAG).performClick()
        node(VIDEO_BACK_TAG).performClick()
        node(VIDEO_FORWARD_TAG).performClick()
        node(VIDEO_SEEK_TAG).performSemanticsAction(SemanticsActions.SetProgress) { it(0.5f) }
        node(VIDEO_SPEED_TAG).performClick()
        node(videoSpeedTag(1.5f)).performClick()
        node(videoSpeedTag(1.5f)).assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(
                listOf(
                    VideoCommand.Pause,
                    VideoCommand.Play,
                    VideoCommand.Skip(-10_000),
                    VideoCommand.Skip(10_000),
                    VideoCommand.Seek(300_000),
                    VideoCommand.SetSpeed(1.5f),
                ),
                commands,
            )
        }
        node(VIDEO_PIP_TAG).performClick()
        assertEquals(600_000L, shrunk?.duration)
        node(VIDEO_PLAY_TAG).assertDoesNotExist()
        tapVideo()
        node(VIDEO_LEAVE_TAG).performClick()
        compose.runOnIdle { assertFalse(session.state.value.isFullScreen) }
        node(VIDEO_TOUCH_TAG).assertDoesNotExist()
    }

    @Test
    fun everyButtonIsLargeEnoughToTouch() {
        show(VideoControlsMode.Instead)
        for (tag in listOf(
            VIDEO_BACK_TAG,
            VIDEO_PLAY_TAG,
            VIDEO_FORWARD_TAG,
            VIDEO_LOCK_TAG,
            VIDEO_SPEED_TAG,
            VIDEO_SITE_TAG,
            VIDEO_PIP_TAG,
            VIDEO_LEAVE_TAG,
        )) {
            node(tag).assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        }
    }

    @Test
    @Config(qualifiers = "w640dp-h300dp-land")
    fun theyFitALowWindow() {
        show(VideoControlsMode.Instead)
        node(VIDEO_PLAY_TAG).assertIsDisplayed().assertHeightIsAtLeast(72.dp)
        node(VIDEO_SEEK_TAG).assertIsDisplayed()
        node(VIDEO_LEAVE_TAG).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun lockedOnlyTheUnlockButtonAnswers() {
        show(VideoControlsMode.Instead)
        node(VIDEO_LOCK_TAG).performClick()
        node(VIDEO_PLAY_TAG).assertDoesNotExist()
        idle()
        node(VIDEO_UNLOCK_TAG).assertDoesNotExist()
        back()
        assertEquals("nor does Back leave", 0, pageBacks)
        node(VIDEO_UNLOCK_TAG).assertIsDisplayed()
        idle()
        tapVideo()
        assertEquals(0, pageTaps)
        node(VIDEO_UNLOCK_TAG).performClick()
        node(VIDEO_PLAY_TAG).assertIsDisplayed()
        back()
        assertEquals("unlocked, Back is the browser's", 1, pageBacks)
    }

    @Test
    fun backClosesTheSpeedsFirst() {
        show(VideoControlsMode.Instead)
        node(VIDEO_SPEED_TAG).performClick()
        back()
        assertEquals(0, pageBacks)
        node(VIDEO_SPEED_TAG).assertIsDisplayed()
    }

    @Test
    fun aStreamWithoutAnEndHasNoBar() {
        show(VideoControlsMode.Instead, PageVideo(position = 5_000, isLive = true, isPlaying = true))
        compose.onNodeWithText("Live").assertIsDisplayed()
        node(VIDEO_SEEK_TAG).assertDoesNotExist()
        node(VIDEO_BACK_TAG).assertDoesNotExist()
        node(VIDEO_PLAY_TAG).assertIsDisplayed()
    }

    @Test
    fun noneWithoutAFullscreenVideoOrWhileSomethingElseIsUp() {
        show(video = null)
        node(VIDEO_OPEN_TAG).assertDoesNotExist()
        compose.runOnIdle { session.video.value = PLAYING }
        node(VIDEO_OPEN_TAG).performClick()
        isAside = true
        compose.waitForIdle()
        node(VIDEO_PLAY_TAG).assertDoesNotExist()
        node(VIDEO_TOUCH_TAG).assertDoesNotExist()
        assertFalse("in the small window the page is as it was", isCovered)
        isAside = false
        node(VIDEO_TOUCH_TAG).assertExists()
        mode = VideoControlsMode.Off
        compose.waitForIdle()
        node(VIDEO_TOUCH_TAG).assertDoesNotExist()
        mode = VideoControlsMode.Button
        // A page may say that it has a video, but not that it has the screen.
        compose.runOnIdle { session.update { it.copy(isFullScreen = false) } }
        node(VIDEO_OPEN_TAG).assertDoesNotExist()
    }

    private companion object {
        val PLAYING =
            PageVideo(
                position = 60_000,
                duration = 600_000,
                seekable = 0L..600_000L,
                isPlaying = true,
                width = 1920,
                height = 1080,
            )
    }
}
