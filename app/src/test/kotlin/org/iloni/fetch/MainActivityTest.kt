package org.iloni.fetch

import android.os.Looper
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.core.data.settings.SearchEngines
import org.iloni.fetch.testing.TestFetchApplication
import org.iloni.fetch.ui.bar.ADDRESS_TAG
import org.iloni.fetch.ui.browser.NEW_TAB_TAG
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(application = TestFetchApplication::class, qualifiers = "w411dp-h914dp")
class MainActivityTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<TestFetchApplication>()

    @Test
    fun launchesIntoTheNewTabPageWithoutStartingTheEngine() {
        // Saved tabs are read from the database first; there are none on a first launch. Room
        // reads on its own threads and resumes on the main looper, which Robolectric keeps
        // paused and `waitUntil` does not run, so each poll runs what the read has posted.
        compose.waitUntil(timeoutMillis = 5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            app.container.browser.tabs.value.isRestored
        }
        compose.onNodeWithTag(NEW_TAB_TAG).assertIsDisplayed()
        compose.onNodeWithContentDescription("Fetch Dev").assertIsDisplayed()
        compose.onNodeWithText("Search or URL").assertIsDisplayed()
        assertTrue(app.engine.sessions.isEmpty())
    }

    /** What a link that starts Fetch goes by has to be what the screen then says. */
    @Test
    fun theEngineExpectsPagesInOnePlaceFromTheStart() {
        compose.waitUntil(timeoutMillis = 5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            app.engine.pagePlaces.size > 1
        }
        assertEquals(
            "${app.engine.pagePlaces}",
            1,
            app.engine.pagePlaces
                .distinct()
                .size,
        )
    }

    @Test
    fun theAddressPillIsAFullTouchTarget() {
        compose
            .onNodeWithTag(ADDRESS_TAG)
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun theBuildKnowsItsChannel() {
        assertEquals(ReleaseChannel.Dev, compose.activity.appContainer.channel)
        assertEquals(ReleaseChannel.Stable, ReleaseChannel.fromFlavor("stable"))
    }

    @Test
    fun theActivityStartsTheEnginesActivitiesWhileItLives() {
        val launcher = app.engine.activityLauncher
        assertNotNull(launcher)

        compose.activityRule.scenario.recreate()

        // The recreated activity took over; the old one let go before it.
        assertNotNull(app.engine.activityLauncher)
        assertNotSame(launcher, app.engine.activityLauncher)
    }

    @Test
    fun recreatingTheActivityKeepsThePageWithoutReloading() {
        val controller = app.container.browser
        compose.runOnIdle { controller.submit("example.com", SearchEngines.Default.searchTemplate) }
        val session = app.engine.session
        compose.onNodeWithText("example.com").assertIsDisplayed()

        compose.activityRule.scenario.recreate()

        compose.onNodeWithText("example.com").assertIsDisplayed()
        assertSame(session, controller.session.value)
        assertEquals(1, app.engine.sessions.size)
        assertEquals(listOf("https://example.com"), session.loadedUrls)
        assertEquals(0, session.reloads)
    }
}
