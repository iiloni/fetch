package org.iloni.fetch.core.engine.gecko

import org.iloni.fetch.core.engine.TrackingProtection
import org.iloni.fetch.core.engine.extensions.UBlockOrigin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTrackingProtectionTest {
    private val applied = mutableListOf<TrackingProtection>()

    @Test
    fun beforeTheRuntimeStartsTheLatestLevelIsRemembered() {
        val live = LiveTrackingProtection(TrackingProtection.Standard)

        live.set(TrackingProtection.Strict)

        assertEquals(TrackingProtection.Strict, live.level)
        assertEquals(emptyList<TrackingProtection>(), applied)
    }

    @Test
    fun aStartedRuntimeGetsEachChangeAtOnce() {
        val live = LiveTrackingProtection(TrackingProtection.Standard)
        live.attach(startedWith = TrackingProtection.Standard, apply = applied::add)

        live.set(TrackingProtection.Strict)
        live.set(TrackingProtection.Strict)
        live.set(TrackingProtection.Standard)

        assertEquals(listOf(TrackingProtection.Strict, TrackingProtection.Standard), applied)
    }

    @Test
    fun aChangeWhileTheRuntimeStartsIsAppliedOnAttach() {
        val live = LiveTrackingProtection(TrackingProtection.Standard)
        val startedWith = live.level
        live.set(TrackingProtection.Strict)

        live.attach(startedWith = startedWith, apply = applied::add)

        assertEquals(listOf(TrackingProtection.Strict), applied)
    }

    @Test
    fun attachingWithTheCurrentLevelAppliesNothing() {
        val live = LiveTrackingProtection(TrackingProtection.Strict)

        live.attach(startedWith = TrackingProtection.Strict, apply = applied::add)

        assertEquals(emptyList<TrackingProtection>(), applied)
    }

    @Test
    fun onlyUBlockOriginsOwnInstallPassesThePrompt() {
        assertTrue(allowsExtensionPrompt(UBlockOrigin.ID, installInProgress = true))
        assertFalse(allowsExtensionPrompt(UBlockOrigin.ID, installInProgress = false))
        assertFalse(allowsExtensionPrompt("someone-else@example.com", installInProgress = true))
        assertFalse(allowsExtensionPrompt(null, installInProgress = true))
    }
}
