package org.iloni.fetch.ui.browser

import org.iloni.fetch.ui.browser.PullRefreshState.Companion.HOLD_MILLIS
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
        assertFalse(state.isArmed)
        assertEquals(PullRelease.Nothing, state.release)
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
        assertEquals(PullRelease.Refresh, state.onPullEnd(released = true))
        assertTrue(state.isRefreshing)
        assertEquals(0f, state.distance, 0f)
        assertFalse(state.isArmed)

        state.onRefreshFinished()
        assertFalse(state.isRefreshing)
    }

    @Test
    fun releasingShortOrCancellingDoesNothing() {
        state.onPull(100f)
        assertEquals(PullRelease.Nothing, state.onPullEnd(released = true))
        state.onPull(400f)
        assertEquals(PullRelease.Nothing, state.onPullEnd(released = false))
        assertFalse(state.isRefreshing)
        assertFalse(state.isPulling)
        assertEquals(
            "an end without a pull is ignored",
            PullRelease.Nothing,
            state.onPullEnd(released = true),
        )
    }

    @Test
    fun holdingAnArmedPullMakesItAHardRefresh() {
        state.onPull(250f)
        assertFalse(state.onHeld(HOLD_MILLIS / 2))
        assertEquals(0.5f, state.holdProgress, 0.01f)
        assertEquals(PullRelease.Refresh, state.release)

        assertTrue(state.onHeld(HOLD_MILLIS))
        assertEquals(PullRelease.HardRefresh, state.release)
        assertTrue(state.isArmed)
        assertFalse("reported once", state.onHeld(HOLD_MILLIS * 2))
        assertFalse("pulling further changes nothing", state.onPull(400f))
        assertEquals(PullRelease.HardRefresh, state.release)

        assertEquals(PullRelease.HardRefresh, state.onPullEnd(released = true))
        assertTrue(state.isRefreshing)
        assertEquals(PullRelease.Nothing, state.release)
    }

    @Test
    fun aPullNotArmedCannotBeHeld() {
        assertFalse(state.onHeld(HOLD_MILLIS))
        state.onPull(100f)
        assertFalse(state.onHeld(HOLD_MILLIS))
        assertEquals(0f, state.holdProgress, 0f)
        assertEquals(PullRelease.Nothing, state.release)
    }

    @Test
    fun pullingBackDisarmsAndTheHoldStartsOver() {
        state.onPull(250f)
        state.onHeld(HOLD_MILLIS)
        state.onPull(150f)
        assertEquals(PullRelease.Nothing, state.release)
        assertEquals(0f, state.holdProgress, 0f)

        assertTrue("arms again", state.onPull(250f))
        assertEquals("as an ordinary refresh", PullRelease.Refresh, state.release)
        state.onPull(150f)
        assertEquals(PullRelease.Nothing, state.onPullEnd(released = true))
    }

    @Test
    fun aFingerTremblingAtTheThresholdKeepsItsHold() {
        assertTrue(state.onPull(200f))
        state.onHeld(HOLD_MILLIS / 2)
        assertFalse(state.onPull(194f))
        assertFalse("no second haptic", state.onPull(201f))
        assertEquals(0.5f, state.holdProgress, 0.01f)
        assertTrue(state.onHeld(HOLD_MILLIS))
    }

    @Test
    fun cancellingAHeldPullDoesNothing() {
        state.onPull(250f)
        state.onHeld(HOLD_MILLIS)
        assertEquals(PullRelease.Nothing, state.onPullEnd(released = false))
        assertFalse(state.isRefreshing)
        assertEquals(PullRelease.Nothing, state.release)
    }

    @Test
    fun aPageStillLoadingCanBePulledAgain() {
        state.onPull(250f)
        state.onPullEnd(released = true)

        state.onPull(100f)
        assertEquals("too short", PullRelease.Nothing, state.onPullEnd(released = true))
        assertTrue("the first refresh goes on", state.isRefreshing)
        assertEquals(1, state.refreshes)

        assertTrue(state.onPull(250f))
        state.onRefreshFinished()
        assertFalse("arms once, though the refresh ended meanwhile", state.onPull(300f))
        assertTrue(state.onHeld(HOLD_MILLIS))
        assertEquals(PullRelease.HardRefresh, state.onPullEnd(released = true))
        assertTrue(state.isRefreshing)
        assertEquals(2, state.refreshes)
    }

    @Test
    fun anIgnoredGestureStaysIgnoredUntilTheFingerLifts() {
        state.onPull(250f)
        state.ignoreGesture()
        assertFalse(state.isPulling)
        assertEquals(0f, state.distance, 0f)
        assertFalse(state.onPull(300f))
        assertEquals(PullRelease.Nothing, state.onPullEnd(released = true))
        assertTrue(state.onPull(300f))
    }

    @Test
    fun anotherPageStartsAfresh() {
        state.onPull(250f)
        state.onPullEnd(released = true)
        state.onPull(250f)
        state.reset()
        assertFalse(state.isRefreshing)
        assertTrue(state.onPull(250f))
    }
}
