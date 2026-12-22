package org.iloni.fetch

import android.content.Context
import android.content.res.Resources
import androidx.annotation.StyleRes
import androidx.compose.ui.graphics.toArgb
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.appicon.AppIcon
import org.iloni.fetch.core.data.settings.ThemeMode
import org.iloni.fetch.core.design.BlackFetchColors
import org.iloni.fetch.core.design.DarkFetchColors
import org.iloni.fetch.core.design.LightFetchColors
import org.iloni.fetch.testing.TestFetchApplication
import org.iloni.fetch.ui.windowBackground
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The window and splash before Compose draws: the same background as the first frame, in the
 * device's mode or in the Theme setting's, so a cold start never flashes another color.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = TestFetchApplication::class)
class SplashThemeTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    private val light = LightFetchColors.background.toArgb()
    private val dark = DarkFetchColors.background.toArgb()
    private val black = BlackFetchColors.background.toArgb()

    private class Window(
        val background: Int,
        val splashBackground: Int,
        val lightStatusBar: Boolean,
        val lightNavigationBar: Boolean,
    )

    private fun window(
        @StyleRes theme: Int,
    ): Window {
        val attrs =
            intArrayOf(
                android.R.attr.windowBackground,
                android.R.attr.windowSplashScreenBackground,
                android.R.attr.windowLightStatusBar,
                android.R.attr.windowLightNavigationBar,
            )
        // obtainStyledAttributes wants its attributes sorted; read them back by position.
        val order = attrs.sortedArray()
        val values = context.obtainStyledAttributes(theme, order)
        try {
            fun at(attr: Int) = order.indexOf(attr)
            return Window(
                background = values.getColor(at(android.R.attr.windowBackground), 0),
                splashBackground = values.getColor(at(android.R.attr.windowSplashScreenBackground), 0),
                lightStatusBar = values.getBoolean(at(android.R.attr.windowLightStatusBar), false),
                lightNavigationBar = values.getBoolean(at(android.R.attr.windowLightNavigationBar), false),
            )
        } finally {
            values.recycle()
        }
    }

    @Test
    fun thePapersAreThePalettesBackgrounds() {
        assertEquals(light, context.getColor(R.color.fetch_paper_light))
        assertEquals(dark, context.getColor(R.color.fetch_paper_dark))
        assertEquals(light, windowBackground(dark = false).toArgb())
        assertEquals(dark, windowBackground(dark = true).toArgb())
        assertEquals(black, context.getColor(R.color.fetch_paper_black))
        assertEquals(black, windowBackground(dark = true, pureBlack = true).toArgb())
        assertEquals(light, windowBackground(dark = false, pureBlack = true).toArgb())
    }

    @Test
    fun inLightModeTheSplashIsLightPaperWithDarkIcons() {
        val window = window(R.style.Theme_Fetch)
        assertEquals(light, window.background)
        assertEquals(light, window.splashBackground)
        assertTrue(window.lightStatusBar)
        assertTrue(window.lightNavigationBar)
    }

    @Test
    @Config(qualifiers = "night")
    fun inDarkModeTheSplashIsDarkPaperWithLightIcons() {
        val window = window(R.style.Theme_Fetch)
        assertEquals(dark, window.background)
        assertEquals(dark, window.splashBackground)
        assertFalse(window.lightStatusBar)
        assertFalse(window.lightNavigationBar)
    }

    @Test
    @Config(qualifiers = "night")
    fun theLightSettingsSplashIsLightWhateverTheDevicesMode() {
        val window = window(R.style.Theme_Fetch_Splash_Light)
        assertEquals(light, window.background)
        assertEquals(light, window.splashBackground)
        assertTrue(window.lightStatusBar)
    }

    @Test
    fun theDarkSettingsSplashIsDarkWhateverTheDevicesMode() {
        val window = window(R.style.Theme_Fetch_Splash_Dark)
        assertEquals(dark, window.background)
        assertEquals(dark, window.splashBackground)
        assertFalse(window.lightStatusBar)
    }

    @Test
    fun eachThemeSettingPicksItsSplash() {
        assertEquals(Resources.ID_NULL, splashThemeFor(ThemeMode.System))
        assertEquals(R.style.Theme_Fetch_Splash_Light, splashThemeFor(ThemeMode.Light))
        assertEquals(R.style.Theme_Fetch_Splash_Dark, splashThemeFor(ThemeMode.Dark))
    }

    @Test
    fun aChosenIconKeepsTheSplashOfItsTheme() {
        val icons = mapOf(AppIcon.Stable to R.mipmap.ic_launcher, AppIcon.Preview to R.mipmap.ic_launcher_preview)
        for ((icon, mipmap) in icons) {
            for (mode in ThemeMode.entries) {
                val theme = splashThemeFor(mode, icon)
                assertEquals("$icon $mode", mipmap, splashIcon(theme))
                val plain = window(if (mode == ThemeMode.System) R.style.Theme_Fetch else splashThemeFor(mode))
                val window = window(theme)
                assertEquals(plain.background, window.background)
                assertEquals(plain.splashBackground, window.splashBackground)
                assertEquals(plain.lightStatusBar, window.lightStatusBar)
                assertEquals(plain.lightNavigationBar, window.lightNavigationBar)
            }
        }
    }

    @Test
    @Config(qualifiers = "night")
    fun aChosenIconsSplashFollowsTheDevicesDarkMode() {
        for (icon in listOf(AppIcon.Stable, AppIcon.Preview)) {
            val window = window(splashThemeFor(ThemeMode.System, icon))
            assertEquals(dark, window.splashBackground)
            assertFalse(window.lightStatusBar)
        }
    }

    @Test
    fun pureBlackBlackensTheDarkSplashAndLeavesTheLightOnes() {
        for (icon in listOf(null, AppIcon.Stable, AppIcon.Preview, AppIcon.Dev)) {
            val window = window(splashThemeFor(ThemeMode.Dark, icon, pureBlack = true))
            assertEquals("$icon", black, window.background)
            assertEquals("$icon", black, window.splashBackground)
            assertFalse(window.lightStatusBar)
            assertFalse(window.lightNavigationBar)
            assertEquals(
                splashThemeFor(ThemeMode.Light, icon),
                splashThemeFor(ThemeMode.Light, icon, pureBlack = true),
            )
            // System on a device in light mode.
            val system = window(splashThemeFor(ThemeMode.System, icon, pureBlack = true))
            assertEquals("$icon", light, system.splashBackground)
            assertTrue(system.lightStatusBar)
        }
        for (mode in listOf(ThemeMode.System, ThemeMode.Dark)) {
            assertEquals(R.mipmap.ic_launcher, splashIcon(splashThemeFor(mode, AppIcon.Stable, pureBlack = true)))
            assertEquals(
                R.mipmap.ic_launcher_preview,
                splashIcon(splashThemeFor(mode, AppIcon.Preview, pureBlack = true)),
            )
        }
    }

    @Test
    @Config(qualifiers = "night")
    fun pureBlackFollowsTheDevicesDarkModeUnderSystem() {
        for (icon in listOf(null, AppIcon.Stable, AppIcon.Preview)) {
            val window = window(splashThemeFor(ThemeMode.System, icon, pureBlack = true))
            assertEquals(black, window.background)
            assertEquals(black, window.splashBackground)
            assertFalse(window.lightStatusBar)
            assertFalse(window.lightNavigationBar)
        }
    }

    private fun splashIcon(
        @StyleRes theme: Int,
    ): Int {
        val values = context.obtainStyledAttributes(theme, intArrayOf(android.R.attr.windowSplashScreenAnimatedIcon))
        try {
            return values.getResourceId(0, 0)
        } finally {
            values.recycle()
        }
    }

    @Test
    fun theSplashWaitsForTheThemeAndTheFirstScreenOnlyBriefly() {
        assertTrue(splashMayEnd(themeKnown = true, screenReady = true, heldMillis = 0))
        for ((theme, screen) in listOf(false to false, true to false, false to true)) {
            assertFalse(splashMayEnd(theme, screen, heldMillis = 0))
            assertFalse(splashMayEnd(theme, screen, heldMillis = SPLASH_HOLD_MAX_MS - 1))
            assertTrue(splashMayEnd(theme, screen, heldMillis = SPLASH_HOLD_MAX_MS))
        }
    }
}
