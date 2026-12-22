package org.iloni.fetch

import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.downloads.DownloadNotifications
import org.iloni.fetch.testing.TestFetchApplication
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.browser.MENU_SETTINGS_TAG
import org.iloni.fetch.ui.settings.SETTINGS_TAG
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Links other apps send to Fetch (`ACTION_VIEW`), at launch and while it runs. */
@RunWith(AndroidJUnit4::class)
@Config(application = TestFetchApplication::class, qualifiers = "w411dp-h914dp")
class IncomingLinksTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val app get() = ApplicationProvider.getApplicationContext<TestFetchApplication>()
    private val tabs get() = app.container.browser.tabs.value

    private fun view(url: String) = Intent(Intent.ACTION_VIEW, Uri.parse(url)).setClass(app, MainActivity::class.java)

    @Test
    fun aLinkThatStartsFetchOpensInANewTab() {
        Robolectric.buildActivity(MainActivity::class.java, view("https://shared.example/post")).setup()
        shadowOf(Looper.getMainLooper()).idle()

        val tab = tabs.activeTab!!
        assertEquals("https://shared.example/post", tab.url)
        assertTrue(tab.openedByApp)
        assertEquals(listOf("https://shared.example/post"), app.engine.session.loadedUrls)
    }

    @Test
    fun aLinkWhileSettingsIsOpenClosesItSoItsTabShows() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup()
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        compose.onNodeWithTag(MENU_SETTINGS_TAG).performClick()
        compose.onNodeWithTag(SETTINGS_TAG).assertIsDisplayed()

        activity.newIntent(view("https://shared.example/post"))
        shadowOf(Looper.getMainLooper()).idle()

        compose.onNodeWithTag(SETTINGS_TAG).assertDoesNotExist()
        assertEquals("https://shared.example/post", tabs.activeTab?.url)
        activity.pause().stop().destroy()
    }

    @Test
    fun aDownloadsNotificationOpensTheListOverSettings() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup()
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        compose.onNodeWithTag(MENU_SETTINGS_TAG).performClick()
        app.container.browser.peekAt("https://peeked.example/")

        activity.newIntent(
            Intent(DownloadNotifications.ACTION_SHOW_DOWNLOADS).setClass(app, MainActivity::class.java),
        )
        shadowOf(Looper.getMainLooper()).idle()

        compose.onNodeWithTag(SETTINGS_TAG).assertDoesNotExist()
        compose.onNodeWithText("Files you download appear here").assertIsDisplayed()
        assertNull("it would cover the list", app.container.browser.peek.value)
        activity.pause().stop().destroy()
    }

    @Test
    fun aDownloadsNotificationReplayedFromRecentsOpensNothing() {
        val old =
            Intent(DownloadNotifications.ACTION_SHOW_DOWNLOADS)
                .setClass(app, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)
        val activity = Robolectric.buildActivity(MainActivity::class.java, old).setup()
        shadowOf(Looper.getMainLooper()).idle()

        compose.onNodeWithText("Files you download appear here").assertDoesNotExist()
        activity.pause().stop().destroy()
    }

    @Test
    fun aLinkWhileFetchRunsOpensAnotherTab() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup()
        activity.newIntent(view("https://one.example/"))
        activity.newIntent(view("https://two.example/"))
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals("https://two.example/", tabs.activeTab?.url)
        assertEquals(
            listOf("https://one.example/", "https://two.example/"),
            tabs.normalTabs.filter { it.openedByApp }.map { it.url },
        )
    }

    @Test
    fun aRecreatedActivityDoesNotOpenItsLinkAgain() {
        val activity = Robolectric.buildActivity(MainActivity::class.java, view("https://shared.example/")).setup()
        activity.recreate()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, tabs.normalTabs.count { it.openedByApp })
    }

    @Test
    fun onlyWebLinksAreTaken() {
        assertEquals("https://example.com/", incomingWebUrl(view("https://example.com/")))
        assertEquals("http://example.com/", incomingWebUrl(view("http://example.com/")))
        assertNull(incomingWebUrl(view("javascript:alert(1)")))
        assertNull(incomingWebUrl(view("file:///data/data/org.iloni.fetch/databases/fetch.db")))
        assertNull(incomingWebUrl(view("content://downloads/1")))
        assertNull(incomingWebUrl(Intent(Intent.ACTION_MAIN)))
        assertNull(incomingWebUrl(null))
        assertNull(
            "a launch from recents replays an old link",
            incomingWebUrl(view("https://example.com/").addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)),
        )
    }
}
