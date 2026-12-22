package org.iloni.fetch

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.TrackingProtectionLevel
import org.iloni.fetch.core.engine.TrackingProtection
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.testing.FakeSettingsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EngineSettingsBindingTest {
    @Test
    fun mapsEveryLevel() {
        assertEquals(TrackingProtection.Standard, TrackingProtectionLevel.Standard.toEngine())
        assertEquals(TrackingProtection.Strict, TrackingProtectionLevel.Strict.toEngine())
        assertEquals(TrackingProtectionLevel.entries.size, TrackingProtection.entries.size)
    }

    @Test
    fun theStoredLevelReachesTheEngineAndFollowsChangesLive() =
        runTest(UnconfinedTestDispatcher()) {
            val settings =
                FakeSettingsRepository(BrowserSettings(trackingProtectionLevel = TrackingProtectionLevel.Strict))
            val engine = FakeBrowserEngine()

            backgroundScope.bindTrackingProtection(settings.settings, engine)
            assertEquals(TrackingProtection.Strict, engine.trackingProtection)

            settings.setTrackingProtectionLevel(TrackingProtectionLevel.Standard)
            assertEquals(TrackingProtection.Standard, engine.trackingProtection)

            // Other settings changing does not re-apply the same level.
            settings.setPreferLiveBlur(false)
            assertEquals(
                listOf(TrackingProtection.Strict, TrackingProtection.Standard),
                engine.trackingProtectionChanges,
            )
        }

    @Test
    fun theDarkPagesSettingReachesTheEngineAndFollowsChangesLive() =
        runTest(UnconfinedTestDispatcher()) {
            val settings = FakeSettingsRepository(BrowserSettings(darkPages = true))
            val engine = FakeBrowserEngine()

            backgroundScope.bindDarkPages(settings.settings, engine)
            assertTrue(engine.darkPages)

            settings.setDarkPages(false)
            assertFalse(engine.darkPages)
        }
}
