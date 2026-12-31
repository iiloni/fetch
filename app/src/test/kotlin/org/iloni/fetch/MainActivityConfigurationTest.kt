package org.iloni.fetch

import android.content.res.Configuration
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.iloni.fetch.core.data.settings.SearchEngines
import org.iloni.fetch.core.data.settings.ThemeMode
import org.iloni.fetch.testing.TestFetchApplication
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

/**
 * The manifest's `configChanges` against what a fold, a rotation and a multi-window resize
 * change (ADR 0003): the activity takes each itself, so it is never recreated and the page
 * is never reloaded.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = TestFetchApplication::class, qualifiers = "w411dp-h960dp-port-xxhdpi")
class MainActivityConfigurationTest {
    private val app get() = ApplicationProvider.getApplicationContext<TestFetchApplication>()
    private lateinit var activity: ActivityController<MainActivity>

    @After
    fun finish() {
        activity.pause().stop().destroy()
    }

    private fun launchWithAPage(): MainActivity {
        activity = Robolectric.buildActivity(MainActivity::class.java).setup()
        app.container.browser.submit("example.com", SearchEngines.Default.searchTemplate)
        shadowOf(Looper.getMainLooper()).idle()
        return activity.get()
    }

    private fun change(edit: Configuration.() -> Unit) {
        val config = Configuration(activity.get().resources.configuration).apply(edit)
        activity.configurationChange(config)
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** The screen's size class and length, keeping its layout direction as the system does. */
    private fun Configuration.withScreenLayout(sizeAndLength: Int) {
        val kept = Configuration.SCREENLAYOUT_SIZE_MASK or Configuration.SCREENLAYOUT_LONG_MASK
        screenLayout = (screenLayout and kept.inv()) or sizeAndLength
    }

    @Test
    fun unfoldingOntoTheInnerScreenKeepsTheActivityAndThePage() {
        val created = launchWithAPage()
        val session = app.engine.session

        // The cover screen to the inner one: size, shape, density and color mode all change.
        change {
            screenWidthDp = 750
            screenHeightDp = 832
            smallestScreenWidthDp = 750
            densityDpi = 420
            orientation = Configuration.ORIENTATION_PORTRAIT
            withScreenLayout(Configuration.SCREENLAYOUT_SIZE_LARGE or Configuration.SCREENLAYOUT_LONG_NO)
            colorMode = Configuration.COLOR_MODE_WIDE_COLOR_GAMUT_YES or Configuration.COLOR_MODE_HDR_YES
        }

        assertSame(created, activity.get())
        assertFalse(created.isFinishing)
        assertSame(session, app.container.browser.session.value)
        assertEquals(listOf("https://example.com"), session.loadedUrls)
        assertEquals(0, session.reloads)
    }

    @Test
    fun rotatingAndResizingInMultiWindowKeepTheActivity() {
        val created = launchWithAPage()
        val session = app.engine.session

        change {
            screenWidthDp = 960
            screenHeightDp = 411
            orientation = Configuration.ORIENTATION_LANDSCAPE
        }
        change {
            screenWidthDp = 480
            screenHeightDp = 411
            smallestScreenWidthDp = 411
            withScreenLayout(Configuration.SCREENLAYOUT_SIZE_NORMAL or Configuration.SCREENLAYOUT_LONG_YES)
        }
        // A hardware keyboard and a theme switch, too.
        change {
            keyboard = Configuration.KEYBOARD_QWERTY
            hardKeyboardHidden = Configuration.HARDKEYBOARDHIDDEN_NO
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
        }

        assertSame(created, activity.get())
        assertSame(session, app.container.browser.session.value)
        assertEquals(0, session.reloads)
    }

    @Test
    fun theDevicesDarkModeReachesDarkPagesLive() {
        launchWithAPage()
        val container = app.container
        runBlocking { container.settings.setDarkPages(true) }
        eventually { container.themeMode.value != null && app.engine.darkPages }
        assertFalse(container.isAppDark.value)
        assertFalse(app.engine.darkens("https://example.com"))
        assertTrue(container.browser.darkSite.value.isPaused)

        change { night(Configuration.UI_MODE_NIGHT_YES) }
        assertTrue(container.isAppDark.value)
        assertTrue(app.engine.darkens("https://example.com"))
        assertTrue(container.browser.darkSite.value.isDarkened)

        runBlocking { container.settings.setThemeMode(ThemeMode.Light) }
        eventually { !container.isAppDark.value }
        assertFalse(app.engine.darkens("https://example.com"))

        change { night(Configuration.UI_MODE_NIGHT_NO) }
        runBlocking { container.settings.setThemeMode(ThemeMode.Dark) }
        eventually { container.isAppDark.value }
        assertTrue(app.engine.darkens("https://example.com"))
        assertEquals(0, app.engine.session.reloads)
    }

    /** The engine's own views tell it only while they show a page (FET-236). */
    @Test
    fun theEngineIsToldTheDevicesThemeAsTheActivityStartsAndWithEachChange() {
        launchWithAPage()
        assertEquals(false, app.engine.isDeviceDark)

        change { night(Configuration.UI_MODE_NIGHT_YES) }
        assertEquals(true, app.engine.isDeviceDark)

        activity.pause().stop().destroy()
        RuntimeEnvironment.setQualifiers("+notnight")
        activity = Robolectric.buildActivity(MainActivity::class.java).setup()
        assertEquals(false, app.engine.isDeviceDark)
    }

    private fun Configuration.night(mode: Int) {
        uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or mode
    }

    /** Waits for [condition], letting the main looper take what the settings file's thread hands it. */
    private fun eventually(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "Timed out waiting" }
            Thread.sleep(10)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }
}
