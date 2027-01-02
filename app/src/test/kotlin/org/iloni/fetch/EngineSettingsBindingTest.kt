package org.iloni.fetch

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.LinkPreviewMode
import org.iloni.fetch.core.data.settings.ThemeMode
import org.iloni.fetch.core.data.settings.TrackingProtectionLevel
import org.iloni.fetch.core.data.settings.VideoControlsMode
import org.iloni.fetch.core.engine.LinkPreviews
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
    fun theLinkPreviewsSettingReachesTheEngineAndFollowsChangesLive() =
        runTest(UnconfinedTestDispatcher()) {
            val settings = FakeSettingsRepository()
            val engine = FakeBrowserEngine()
            backgroundScope.bindLinkPreviews(settings.settings, engine)
            assertEquals("off unless the user turns them on", LinkPreviews.Off, engine.linkPreviews)

            settings.setLinkPreviews(LinkPreviewMode.OtherSites)
            assertEquals(LinkPreviews.OtherSites, engine.linkPreviews)
            settings.setLinkPreviews(LinkPreviewMode.AllLinks)
            assertEquals(LinkPreviews.All, engine.linkPreviews)
        }

    @Test
    fun pagesTellOfTheirVideoWhileFetchHasControlsForIt() =
        runTest(UnconfinedTestDispatcher()) {
            val settings = FakeSettingsRepository()
            val engine = FakeBrowserEngine()
            backgroundScope.bindVideoControls(settings.settings, engine)
            assertTrue(engine.videoControls)
            settings.setVideoControls(VideoControlsMode.Off)
            assertFalse(engine.videoControls)
            settings.setVideoControls(VideoControlsMode.Instead)
            assertTrue(engine.videoControls)
        }

    @Test
    fun theDevConsoleNeedsDeveloperModeAndItsOwnSwitch() =
        runTest(UnconfinedTestDispatcher()) {
            val settings = FakeSettingsRepository()
            val engine = FakeBrowserEngine()
            backgroundScope.bindDevConsole(settings.settings, engine)
            assertFalse(engine.devConsole.isEnabled)

            settings.setDevConsoleEnabled(true)
            assertFalse("not without developer mode", engine.devConsole.isEnabled)
            settings.setDeveloperMode(true)
            assertTrue(engine.devConsole.isEnabled)
            settings.setDeveloperMode(false)
            assertFalse(engine.devConsole.isEnabled)
            assertTrue("its switch stays for next time", settings.settings.first().devConsoleEnabled)
        }

    @Test
    fun theDarkPagesSettingReachesTheEngineAndFollowsChangesLive() =
        runTest(UnconfinedTestDispatcher()) {
            val settings = FakeSettingsRepository(BrowserSettings(darkPages = true))
            val engine = FakeBrowserEngine()

            backgroundScope.bindDarkPages(settings.settings, MutableStateFlow(true), engine)
            assertTrue(engine.darkPages)

            settings.setDarkPages(false)
            assertFalse(engine.darkPages)
        }

    @Test
    fun theAppIsDarkByTheThemeAndTheDevicesMode() =
        runTest {
            for (systemDark in listOf(false, true)) {
                suspend fun dark(mode: ThemeMode?) = appDark(flowOf(mode), flowOf(systemDark)).toList().single()
                assertTrue(dark(ThemeMode.Dark))
                assertFalse(dark(ThemeMode.Light))
                assertEquals(systemDark, dark(ThemeMode.System))
                assertFalse("not before the setting is read", dark(null))
            }
        }

    @Test
    fun pagesAreOnlyDarkenedWhileTheAppIsDark() =
        runTest(UnconfinedTestDispatcher()) {
            val settings = FakeSettingsRepository(BrowserSettings(darkPages = true))
            val systemDark = MutableStateFlow(false)
            val isAppDark =
                appDark(settings.settings.map { it.themeMode }, systemDark)
                    .stateIn(backgroundScope, SharingStarted.Eagerly, false)
            val engine = FakeBrowserEngine()
            engine.setDarkPageSites(mapOf(LEFT_LIGHT to false), mapOf(LEFT_LIGHT to true))
            backgroundScope.bindDarkPages(settings.settings, isAppDark, engine)

            fun assertDarkens(expected: Boolean) {
                assertEquals(expected, engine.darkens(SITE))
                assertFalse(engine.darkens(LEFT_LIGHT))
                assertEquals(expected, engine.darkens(LEFT_LIGHT, isPrivate = true))
            }
            // System, on a device that turns dark and light again.
            assertDarkens(false)
            systemDark.value = true
            assertDarkens(true)
            systemDark.value = false
            assertDarkens(false)

            // Dark whatever the device, then Light whatever the device.
            settings.setThemeMode(ThemeMode.Dark)
            assertDarkens(true)
            systemDark.value = true
            assertDarkens(true)
            settings.setThemeMode(ThemeMode.Light)
            assertDarkens(false)
            systemDark.value = false
            assertDarkens(false)

            assertTrue("the setting is kept", settings.current.value.darkPages)
            settings.setThemeMode(ThemeMode.Dark)
            assertDarkens(true)
        }

    private companion object {
        const val SITE = "https://example.com"
        const val LEFT_LIGHT = "https://light.example"
    }
}
