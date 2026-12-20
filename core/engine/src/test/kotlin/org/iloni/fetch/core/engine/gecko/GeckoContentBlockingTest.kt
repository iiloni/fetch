package org.iloni.fetch.core.engine.gecko

import org.iloni.fetch.core.engine.TrackingProtection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mozilla.geckoview.ContentBlocking

class GeckoContentBlockingTest {
    @Test
    fun standardIsFirefoxStandard() {
        val standard = GeckoContentBlocking.of(TrackingProtection.Standard)

        assertEquals(ContentBlocking.AntiTracking.DEFAULT, standard.antiTracking)
        assertEquals(ContentBlocking.EtpLevel.DEFAULT, standard.etpLevel)
        assertEquals(false, standard.strictSocialTracking)
        assertEquals(ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS, standard.cookieBehavior)
    }

    @Test
    fun strictTurnsOnEveryStrictProtection() {
        val strict = GeckoContentBlocking.of(TrackingProtection.Strict)

        assertEquals(ContentBlocking.AntiTracking.STRICT, strict.antiTracking)
        assertEquals(ContentBlocking.EtpLevel.STRICT, strict.etpLevel)
        assertEquals(true, strict.strictSocialTracking)
        assertEquals(ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS, strict.cookieBehavior)
    }

    @Test
    fun strictBlocksEverythingStandardBlocks() {
        val standard = GeckoContentBlocking.of(TrackingProtection.Standard).antiTracking
        val strict = GeckoContentBlocking.of(TrackingProtection.Strict).antiTracking

        assertTrue(strict and standard == standard)
        assertTrue(strict != standard)
    }
}
