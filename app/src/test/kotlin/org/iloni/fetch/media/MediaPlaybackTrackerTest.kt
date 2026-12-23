package org.iloni.fetch.media

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaPlaybackTrackerTest {
    private val first = FakeEngineSession()
    private val second = FakeEngineSession()
    private val active = MutableStateFlow<EngineSession?>(first)

    @Test
    fun followsTheMediaOfTheTabOnScreen() =
        runTest(UnconfinedTestDispatcher()) {
            val tracker = MediaPlaybackTracker(backgroundScope, active).also { it.start() }
            assertNull(tracker.target.value)

            first.updateMedia { it.playing().withMetadata("Song", "Band") }
            assertSame(first, tracker.target.value?.session)
            assertEquals(
                "Song",
                tracker.target.value
                    ?.media
                    ?.title,
            )

            first.updateMedia { it.paused() }
            assertEquals(
                false,
                tracker.target.value
                    ?.media
                    ?.isPlaying,
            )

            first.updateMedia { it.deactivated() }
            assertNull(tracker.target.value)
        }

    @Test
    fun theControlsStayWithMediaPlayingInATabTheUserLeft() =
        runTest(UnconfinedTestDispatcher()) {
            val tracker = MediaPlaybackTracker(backgroundScope, active).also { it.start() }
            first.updateMedia { it.playing() }

            active.value = second
            assertSame(first, tracker.target.value?.session)

            first.updateMedia { it.paused() }
            assertSame("paused media keeps the controls", first, tracker.target.value?.session)

            second.updateMedia { it.playing() }
            assertSame("new playback takes them", second, tracker.target.value?.session)
        }

    @Test
    fun closingTheTabLetsItsMediaGoAndTheTabOnScreenTakesOver() =
        runTest(UnconfinedTestDispatcher()) {
            val tracker = MediaPlaybackTracker(backgroundScope, active).also { it.start() }
            first.updateMedia { it.playing() }
            second.updateMedia { it.activated() }
            active.value = second
            assertSame(first, tracker.target.value?.session)

            first.close()

            assertSame(second, tracker.target.value?.session)
            assertTrue(
                tracker.target.value!!
                    .media.isActive,
            )
        }

    @Test
    fun aPausedTabDoesNotTakeTheControlsFromOnePlaying() =
        runTest(UnconfinedTestDispatcher()) {
            val tracker = MediaPlaybackTracker(backgroundScope, active).also { it.start() }
            first.updateMedia { it.playing() }
            active.value = second

            second.updateMedia { it.activated() }

            assertSame(first, tracker.target.value?.session)
        }

    @Test
    fun silencingOnePageLeavesTheControlsWithWhatIsStillHeard() =
        runTest(UnconfinedTestDispatcher()) {
            val tracker = MediaPlaybackTracker(backgroundScope, active).also { it.start() }
            first.updateMedia { it.playing() }
            active.value = second
            second.updateMedia { it.playing() }
            active.value = FakeEngineSession()
            assertSame("the first to play keeps them", first, tracker.target.value?.session)

            first.updateMedia { it.paused() }
            assertSame(second, tracker.target.value?.session)

            second.close()
            assertNull("the tab on screen has none", tracker.target.value)
        }
}
