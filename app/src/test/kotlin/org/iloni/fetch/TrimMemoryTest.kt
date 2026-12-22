package org.iloni.fetch

import android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.testing.TestFetchApplication
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Android's request for memory, from the application down to the tabs. */
@RunWith(AndroidJUnit4::class)
@Config(application = TestFetchApplication::class)
class TrimMemoryTest {
    private val app = ApplicationProvider.getApplicationContext<TestFetchApplication>()

    @Test
    fun theApplicationPassesItToTheBrowser() {
        val browser = app.container.browser
        browser.openTab("https://one.example/")
        val background = app.engine.session.apply { finishLoading() }
        browser.openTab("https://two.example/")
        val active = app.engine.session.apply { finishLoading() }

        app.onTrimMemory(TRIM_MEMORY_BACKGROUND)
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(background.isClosed)
        assertFalse(active.isClosed)
    }

    @Test
    fun itNeverStartsTheBrowser() {
        app.onTrimMemory(TRIM_MEMORY_BACKGROUND)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(app.engine.sessions.isEmpty())
    }
}
