package org.iloni.fetch

import android.graphics.drawable.ColorDrawable
import android.os.Looper
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.core.view.WindowCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.iloni.fetch.appicon.AppIcon
import org.iloni.fetch.core.data.settings.ThemeMode
import org.iloni.fetch.core.design.BlackFetchColors
import org.iloni.fetch.core.design.DarkFetchColors
import org.iloni.fetch.core.design.LightFetchColors
import org.iloni.fetch.testing.TestFetchApplication
import org.iloni.fetch.ui.bar.ADDRESS_TAG
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.browser.MENU_SETTINGS_TAG
import org.iloni.fetch.ui.settings.SETTINGS_BACK_TAG
import org.iloni.fetch.ui.settings.SETTINGS_LIST_TAG
import org.iloni.fetch.ui.settings.SETTINGS_PAGE_SELECTOR_TAG
import org.iloni.fetch.ui.settings.SETTINGS_TAG
import org.iloni.fetch.ui.settings.SettingsPage
import org.iloni.fetch.ui.settings.appIconTag
import org.iloni.fetch.ui.settings.openSettingsPage
import org.iloni.fetch.ui.settings.themeTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Settings as the app mounts it, and the Theme setting reaching the whole window. */
@RunWith(AndroidJUnit4::class)
@Config(application = TestFetchApplication::class, qualifiers = "w411dp-h914dp")
class MainActivitySettingsTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<TestFetchApplication>()

    private fun openSettings() {
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        compose.onNodeWithTag(MENU_SETTINGS_TAG).performClick()
        compose.onNodeWithTag(SETTINGS_TAG).assertIsDisplayed()
    }

    /** Waits for [condition], letting the main looper take what the settings file's thread hands it. */
    private fun eventually(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "Timed out waiting" }
            Thread.sleep(10)
            shadowOf(Looper.getMainLooper()).idle()
        }
        compose.waitForIdle()
    }

    private fun lightSystemBars(): Pair<Boolean, Boolean> {
        val window = compose.activity.window
        val insets = WindowCompat.getInsetsController(window, window.decorView)
        return insets.isAppearanceLightStatusBars to insets.isAppearanceLightNavigationBars
    }

    @Test
    fun theMenuOpensSettingsAndBackReturnsToTheBrowser() {
        openSettings()

        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithTag(SETTINGS_TAG).assertDoesNotExist()
        compose.onNodeWithTag(ADDRESS_TAG).assertIsDisplayed()

        openSettings()
        compose.onNodeWithTag(SETTINGS_BACK_TAG).performClick()
        compose.onNodeWithTag(SETTINGS_TAG).assertDoesNotExist()
        assertFalse(compose.activity.isFinishing)
    }

    @Test
    fun theThemeSettingDarkensTheAppAndItsSystemBarsAtOnce() {
        openSettings()
        compose.openSettingsPage(SettingsPage.Appearance)
        eventually { app.container.themeMode.value != null }
        compose.runOnIdle { assertEquals(true to true, lightSystemBars()) }

        // Written as Settings writes it; the screen's own writes are covered on a fake repository.
        runBlocking { app.container.settings.setThemeMode(ThemeMode.Dark) }
        eventually { app.container.themeMode.value == ThemeMode.Dark }
        compose.runOnIdle { assertEquals(false to false, lightSystemBars()) }
        compose.onNodeWithTag(themeTag(ThemeMode.Dark)).performScrollTo().assertIsSelected()

        runBlocking { app.container.settings.setThemeMode(ThemeMode.Light) }
        eventually { app.container.themeMode.value == ThemeMode.Light }
        compose.runOnIdle { assertEquals(true to true, lightSystemBars()) }

        // Closing Settings hands the status bar back to the browser, still in the light theme.
        compose.onNodeWithTag(SETTINGS_BACK_TAG).performClick()
        compose.runOnIdle { assertEquals(true to true, lightSystemBars()) }
    }

    @Test
    fun pureBlackReachesTheWindowOnlyWhileDark() {
        fun background() = (compose.activity.window.decorView.background as ColorDrawable).color
        val settings = app.container.settings
        eventually { app.container.theme.value != null }

        runBlocking { settings.setPureBlack(true) }
        eventually {
            app.container.theme.value
                ?.pureBlack == true
        }
        compose.runOnIdle { assertEquals(LightFetchColors.background.toArgb(), background()) }

        runBlocking { settings.setThemeMode(ThemeMode.Dark) }
        eventually { app.container.themeMode.value == ThemeMode.Dark }
        compose.runOnIdle { assertEquals(BlackFetchColors.background.toArgb(), background()) }

        runBlocking { settings.setPureBlack(false) }
        eventually {
            app.container.theme.value
                ?.pureBlack == false
        }
        compose.runOnIdle { assertEquals(DarkFetchColors.background.toArgb(), background()) }
    }

    @Test
    fun theAppIconIsSwitchedWithoutLeavingTheApp() {
        openSettings()
        compose.openSettingsPage(SettingsPage.Appearance)
        compose.onNodeWithTag(appIconTag(AppIcon.Dev)).performScrollTo().assertIsSelected()
        // Scrolled to, it can still lie under the page selector: the page's end is clear of it.
        compose.onNodeWithTag(SETTINGS_LIST_TAG).performTouchInput { swipeUp() }

        compose.onNodeWithTag(appIconTag(AppIcon.Stable)).performClick()

        compose.onNodeWithTag(appIconTag(AppIcon.Stable)).assertIsSelected()
        // The new tab page and the splash follow this.
        assertEquals(AppIcon.Stable, app.container.appIcons.current.value)
        val launched = app.packageManager.getLaunchIntentForPackage(app.packageName)
        assertEquals("org.iloni.fetch.StableIcon", launched?.component?.className)
        assertFalse(compose.activity.isFinishing)
    }

    @Test
    fun settingsStaysOpenOnItsPageWhenTheActivityIsRecreated() {
        openSettings()
        compose.openSettingsPage(SettingsPage.Tracking)

        compose.activityRule.scenario.recreate()

        compose.onNodeWithTag(SETTINGS_TAG).assertIsDisplayed()
        compose.onNodeWithTag(SETTINGS_PAGE_SELECTOR_TAG).assertTextContains("Tracking")
        compose.onNodeWithTag(SETTINGS_BACK_TAG).performClick()
        compose.onNodeWithTag(SETTINGS_TAG).assertDoesNotExist()
        assertTrue(
            app.container.browser.tabs.value.tabs
                .isNotEmpty(),
        )
    }
}
