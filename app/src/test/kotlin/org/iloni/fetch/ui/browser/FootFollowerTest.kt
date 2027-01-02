package org.iloni.fetch.ui.browser

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.ui.MotionDurationScale
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What is at a page's foot goes along with the bar, and is in its place at once where there is no bar to go along with. */
class FootFollowerTest {
    private val told = mutableListOf<Int>()
    private val follower = FootFollower { told += it }
    private val clock = BroadcastFrameClock()
    private var now = 0L

    @Test
    fun itIsToldWhereTheBarWillBeTwoFramesLater() =
        runTest {
            at(foot(bar = 0))
            val way = follow(foot(bar = 100), linear)
            frame(4)
            assertEquals(listOf(SYSTEM, SYSTEM + 20, SYSTEM + 30, SYSTEM + 40, SYSTEM + 50), told)
            frame(10)
            assertEquals(SYSTEM + 100, told.last())
            assertTrue("and no further", told.max() == SYSTEM + 100)
            assertTrue(way.isCompleted)
        }

    /** The user scrolls back up before the bar is small. */
    @Test
    fun turnedBackItSetsOffFromWhereItIs() =
        runTest {
            at(foot(bar = 200))
            val way = follow(foot(bar = 0), spring(stiffness = 400f))
            frame(5)
            val turned = told.last()
            assertTrue("$turned", turned in SYSTEM + 20..SYSTEM + 180)
            way.cancel()
            follow(foot(bar = 200), spring(stiffness = 400f))
            frame(1)
            // It was ahead of the bar, and goes on that way for a moment, as the bar does.
            assertTrue("$turned, ${told.last()}", told.last() in turned - 40..turned + 40)
            frame(60)
            assertEquals(SYSTEM + 200, told.last())
        }

    @Test
    fun aPageLaidOutAnewIsInItsPlaceAtOnce() =
        runTest {
            at(foot(bar = 100))
            at(foot(bar = 0, layout = "keyboard"))
            at(foot(bar = 60, most = 400))
            assertEquals(listOf(SYSTEM + 100, SYSTEM, SYSTEM + 60), told)
        }

    @Test
    fun withAnimationsOffItIsInItsPlaceAtOnce() =
        runTest {
            at(foot(bar = 100))
            val off =
                object : MotionDurationScale {
                    override val scaleFactor = 0f
                }
            launch(clock + off) { follower.follow(foot(bar = 0)) { linear } }
            runCurrent()
            assertEquals(listOf(SYSTEM + 100, SYSTEM), told)
        }

    /** In its place without a single frame. */
    private fun TestScope.at(foot: CoveredFoot) = assertTrue(follow(foot, linear).isCompleted)

    private fun TestScope.follow(
        foot: CoveredFoot,
        spec: FiniteAnimationSpec<Float>,
    ): Job = launch(clock) { follower.follow(foot) { spec } }.also { runCurrent() }

    private fun TestScope.frame(times: Int) =
        repeat(times) {
            now += FRAME_NANOS
            clock.sendFrame(now)
            runCurrent()
        }

    private fun foot(
        bar: Int,
        most: Int = 300,
        layout: Any = "page",
    ) = CoveredFoot(most = most, system = SYSTEM, bar = bar, isBehindKeyboard = false, layout = layout)

    private companion object {
        const val SYSTEM = 24
        const val FRAME_NANOS = 16_666_667L

        /** A tenth of the way each frame. */
        val linear = tween<Float>(durationMillis = 167, easing = LinearEasing)
    }
}
