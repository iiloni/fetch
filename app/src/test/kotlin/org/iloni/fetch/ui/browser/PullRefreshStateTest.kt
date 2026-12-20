package org.iloni.fetch.ui.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PullRefreshStateTest {
    private val state = PullRefreshState(thresholdPx = 100f)

    @Test
    fun theIndicatorTravelsHalfAsFarAsTheFinger() {
        assertFalse(state.onPull(120f))
        assertEquals(60f, state.distance, 0.01f)
        assertEquals(0.6f, state.progress, 0.01f)
        assertFalse(state.isArmed)
    }

    @Test
    fun pastTheThresholdResistanceGrowsTowardAMaximum() {
        assertTrue("arming is reported once", state.onPull(200f))
        assertFalse(state.onPull(260f))
        val far = state.distance
        state.onPull(2_000f)
        assertTrue(state.distance > far)
        assertTrue(state.distance < 160f)
    }

    @Test
    fun releasingPastTheThresholdRefreshesUntilTheReloadFinishes() {
        state.onPull(250f)
        assertTrue(state.onPullEnd(released = true))
        assertTrue(state.isRefreshing)
        assertEquals(0f, state.distance, 0f)
        assertFalse("no second pull while refreshing", state.onPull(300f))

        state.onRefreshFinished()
        assertFalse(state.isRefreshing)
    }

    @Test
    fun releasingShortOrCancellingDoesNothing() {
        state.onPull(100f)
        assertFalse(state.onPullEnd(released = true))
        state.onPull(400f)
        assertFalse(state.onPullEnd(released = false))
        assertFalse(state.isRefreshing)
        assertFalse(state.isPulling)
        assertFalse("an end without a pull is ignored", state.onPullEnd(released = true))
    }
}
