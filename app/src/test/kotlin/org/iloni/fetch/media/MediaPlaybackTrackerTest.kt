package org.iloni.fetch.media

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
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

    @Test
    fun pausingAllHandsTheControlsToNoneOfThem() =
        runTest(UnconfinedTestDispatcher()) {
            val tracker = MediaPlaybackTracker(backgroundScope, active).also { it.start() }
            first.updateMedia { it.playing() }
            active.value = second
            second.updateMedia { it.playing() }
            val heard = mutableListOf<Boolean?>()
            backgroundScope.launch { tracker.target.collect { heard += it?.media?.isPlaying } }

            tracker.pauseAll()

            assertEquals(1, first.mediaPauses)
            assertEquals(1, second.mediaPauses)
            assertSame(first, tracker.target.value?.session)
            assertEquals("never playing again on the way", listOf<Boolean?>(true, false), heard)

            second.updateMedia { it.playing() }
            assertSame("what the user starts after that has them", second, tracker.target.value?.session)
        }
}
