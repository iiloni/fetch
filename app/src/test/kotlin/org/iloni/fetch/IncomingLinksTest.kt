package org.iloni.fetch

import android.content.Intent
import android.net.Uri
import android.os.BadParcelableException
import android.os.Bundle
import android.os.Looper
import android.text.SpannedString
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.core.engine.DownloadRequest
import org.iloni.fetch.core.engine.EnginePromptRequest
import org.iloni.fetch.downloads.DownloadNotifications
import org.iloni.fetch.testing.TestFetchApplication
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.bar.TAB_COUNT_TAG
import org.iloni.fetch.ui.browser.DOWNLOADS_SHEET_TAG
import org.iloni.fetch.ui.browser.MENU_SETTINGS_TAG
import org.iloni.fetch.ui.downloads.DOWNLOAD_CONFIRM_TAG
import org.iloni.fetch.ui.prompts.PROMPT_CONFIRM_DIALOG_TAG
import org.iloni.fetch.ui.settings.SETTINGS_TAG
import org.iloni.fetch.ui.tabs.TAB_SWITCHER_TAG
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/** Links other apps send to Fetch (`ACTION_VIEW`) or share with it (`ACTION_SEND`), at launch and while it runs. */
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

    private fun shortcut(url: String) = view(url).setClassName(app, "org.iloni.fetch.PageShortcut")

    @Test
    fun aPagesIconOnTheHomeScreenShowsItsTabWhateverIsOpen() {
        val activity = Robolectric.buildActivity(MainActivity::class.java, shortcut("https://one.example/")).setup()
        // Once the saved tabs are read, off the main thread, whose looper `waitUntil` does not run.
        compose.waitUntil(timeoutMillis = 5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            tabs.activeTab != null
        }
        val page = tabs.activeTab!!
        assertEquals("https://one.example/", page.url)
        activity.newIntent(view("https://two.example/"))
        shadowOf(Looper.getMainLooper()).idle()
        val count = tabs.normalTabs.size

        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        compose.onNodeWithTag(MENU_SETTINGS_TAG).performClick()
        activity.newIntent(shortcut("https://one.example/"))
        shadowOf(Looper.getMainLooper()).idle()
        compose.onNodeWithTag(SETTINGS_TAG).assertDoesNotExist()
        assertEquals(page.id, tabs.activeTabId)

        compose.onNodeWithTag(TAB_COUNT_TAG).performClick()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertIsDisplayed()
        activity.newIntent(shortcut("https://one.example/"))
        shadowOf(Looper.getMainLooper()).idle()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertDoesNotExist()
        assertEquals(count, tabs.normalTabs.size)
        activity.pause().stop().destroy()
    }

    /** It must not learn that the page is open. */
    @Test
    fun anotherAppsLinkToAnOpenPageStillOpensATab() {
        val activity = Robolectric.buildActivity(MainActivity::class.java, view("https://one.example/")).setup()
        shadowOf(Looper.getMainLooper()).idle()
        activity.newIntent(view("https://one.example/"))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(2, tabs.normalTabs.count { it.url == "https://one.example/" })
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
        compose.onNodeWithTag(DOWNLOADS_SHEET_TAG).assertIsDisplayed()
        // What the open sheet says comes once the database is read, off the main thread, whose looper
        // `waitUntil` does not run.
        val empty = compose.onNodeWithText("Files you download appear here")
        compose.waitUntil(timeoutMillis = 5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            empty.isDisplayed()
        }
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

        // Not what it says, which could just not be read yet.
        compose.onNodeWithTag(DOWNLOADS_SHEET_TAG).assertDoesNotExist()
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

    private fun openSwitcher() {
        compose.onNodeWithTag(TAB_COUNT_TAG).performClick()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertIsDisplayed()
    }

    private fun assertShowsLink() {
        shadowOf(Looper.getMainLooper()).idle()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertDoesNotExist()
        compose.onNodeWithText("shared.example").assertIsDisplayed()
        assertEquals("https://shared.example/post", tabs.activeTab?.url)
    }

    @Test
    fun aLinkBringsFetchBackOnItsPageRatherThanTheSwitcher() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup()
        openSwitcher()
        activity.pause().stop()

        activity.newIntent(view("https://shared.example/post"))
        activity.restart().start().resume()
        assertShowsLink()
        activity.pause().stop().destroy()
    }

    @Test
    fun aLinkShowsOverASwitcherThatARecreatedActivityBringsBack() {
        val saved = Bundle()
        val old = Robolectric.buildActivity(MainActivity::class.java).setup()
        openSwitcher()
        old
            .pause()
            .stop()
            .saveInstanceState(saved)
            .destroy()

        // As Android does it: the state first, then the link, and only then the first frame.
        val activity = Robolectric.buildActivity(MainActivity::class.java).create(saved).start()
        activity.restoreInstanceState(saved).postCreate(saved)
        activity.newIntent(view("https://shared.example/post")).resume().visible()
        assertShowsLink()
        activity.pause().stop().destroy()
    }

    @Test
    fun aRecreatedActivityKeepsItsSwitcher() {
        val activity = Robolectric.buildActivity(MainActivity::class.java, view("https://shared.example/post")).setup()
        shadowOf(Looper.getMainLooper()).idle()
        openSwitcher()
        activity.recreate()
        shadowOf(Looper.getMainLooper()).idle()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertIsDisplayed()
    }

    @Test
    fun aLinkThatIsRefusedOrReplayedLeavesTheSwitcherOpen() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup()
        openSwitcher()
        activity.newIntent(view("file:///sdcard/page.html"))
        activity.newIntent(
            view("https://shared.example/post").addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY),
        )
        shadowOf(Looper.getMainLooper()).idle()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertIsDisplayed()
        assertTrue(tabs.normalTabs.none { it.openedByApp })
        activity.pause().stop().destroy()
    }

    @Test
    fun aLinkAnswersNoneOfTheDialogsThatWait() {
        val activity = Robolectric.buildActivity(MainActivity::class.java, view("https://asking.example/")).setup()
        shadowOf(Looper.getMainLooper()).idle()
        val asking = tabs.activeTabId!!
        val answers = mutableListOf<Boolean>()
        app.engine.session.showPrompt(EnginePromptRequest.Confirm("", "Leave the queue?", onResult = { answers += it }))
        app.engine.session.requestDownload(
            DownloadRequest(
                url = "https://asking.example/a.pdf",
                fileName = "a.pdf",
                mimeType = "application/pdf",
                body = "%PDF".byteInputStream(),
            ),
        )
        compose.onNodeWithTag(PROMPT_CONFIRM_DIALOG_TAG).assertExists()
        compose.onNodeWithTag(DOWNLOAD_CONFIRM_TAG).assertExists()

        activity.newIntent(view("https://shared.example/post"))
        assertShowsLink()
        assertEquals(emptyList<Boolean>(), answers)
        compose.onNodeWithTag(DOWNLOAD_CONFIRM_TAG).assertExists()
        // The page asks again where it is: in its own tab.
        compose.onNodeWithTag(PROMPT_CONFIRM_DIALOG_TAG).assertDoesNotExist()
        app.container.browser.selectTab(asking)
        shadowOf(Looper.getMainLooper()).idle()
        compose.onNodeWithTag(PROMPT_CONFIRM_DIALOG_TAG).assertExists()
        activity.pause().stop().destroy()
    }

    private fun share(text: CharSequence?) =
        Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text)
            .setClass(app, MainActivity::class.java)

    @Test
    fun aSharedLinkOpensInANewRegularTabOverSettings() {
        val activity = Robolectric.buildActivity(MainActivity::class.java, view("https://one.example/")).setup()
        shadowOf(Looper.getMainLooper()).idle()
        app.container.browser.openTab("https://private.example/", isPrivate = true)
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        compose.onNodeWithTag(MENU_SETTINGS_TAG).performClick()

        activity.newIntent(share("Look at this: https://shared.example/post."))
        shadowOf(Looper.getMainLooper()).idle()

        compose.onNodeWithTag(SETTINGS_TAG).assertDoesNotExist()
        val tab = tabs.activeTab!!
        assertEquals("https://shared.example/post", tab.url)
        assertFalse(tab.isPrivate)
        assertTrue(tab.openedByApp)
        assertEquals(2, tabs.normalTabs.count { it.openedByApp })
        assertNull(ShadowToast.getLatestToast())
        activity.pause().stop().destroy()
    }

    @Test
    fun sharedTextWithoutALinkOpensNothingAndSaysSo() {
        val activity = Robolectric.buildActivity(MainActivity::class.java, share("Just some words")).setup()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(tabs.normalTabs.none { it.openedByApp })
        assertEquals(app.getString(R.string.shared_no_link), ShadowToast.getTextOfLatestToast())

        ShadowToast.reset()
        activity.newIntent(share("Just some words").addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY))
        assertNull("it was said then", ShadowToast.getLatestToast())
        activity.pause().stop().destroy()
    }

    @Test
    fun onlyAWebLinkIsTakenFromWhatIsShared() {
        assertEquals("https://example.com/", incomingWebUrl(share("https://example.com/")))
        assertEquals("https://example.com/", incomingWebUrl(share(SpannedString("See https://example.com/."))))
        assertNull(incomingWebUrl(share("javascript:alert(1)")))
        assertNull(incomingWebUrl(share(null)))
        assertNull("not a text", incomingWebUrl(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, 1)))
        assertNull(
            "its address is not what was shared",
            incomingWebUrl(Intent(Intent.ACTION_SEND, Uri.parse("https://example.com/"))),
        )
        assertNull(
            "a launch from recents replays an old link",
            incomingWebUrl(share("https://example.com/").addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)),
        )
        val unreadable =
            object : Intent(ACTION_SEND) {
                override fun getCharSequenceExtra(name: String?): CharSequence = throw BadParcelableException("hostile")
            }
        assertNull(incomingWebUrl(unreadable))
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
