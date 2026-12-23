package org.iloni.fetch.ui.browser

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.core.data.downloads.DownloadStatus
import org.iloni.fetch.core.data.settings.BarAction
import org.iloni.fetch.core.data.settings.BarButtons
import org.iloni.fetch.core.data.settings.BarForm
import org.iloni.fetch.core.data.settings.BarGestures
import org.iloni.fetch.core.data.settings.BarShortcut
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.DownloadRequest
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.downloads.ArrivingBody
import org.iloni.fetch.downloads.DownloadItem
import org.iloni.fetch.downloads.FakeDownloadStorage
import org.iloni.fetch.downloads.FakeSystemDownloadManager
import org.iloni.fetch.downloads.FetchDownloadManager
import org.iloni.fetch.downloads.InMemoryDownloadRepository
import org.iloni.fetch.downloads.TestBody
import org.iloni.fetch.downloads.TestFileTypes
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.ADDRESS_FIELD_TAG
import org.iloni.fetch.ui.bar.ADDRESS_TAG
import org.iloni.fetch.ui.bar.DOWNLOADS_BUTTON_TAG
import org.iloni.fetch.ui.bar.DOWNLOAD_NOTICE_TAG
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.bar.MINI_DOWNLOADS_TAG
import org.iloni.fetch.ui.bar.TAB_COUNT_TAG
import org.iloni.fetch.ui.bar.barButtonTag
import org.iloni.fetch.ui.downloads.DOWNLOADS_LIST_TAG
import org.iloni.fetch.ui.downloads.DownloadNotices
import org.iloni.fetch.ui.downloads.DownloadPromptHost
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/** Downloads on the bar: the ring while they run, and the notices as they start and end (spec: Downloads). */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class DownloadsOnBarScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)
    private val settings = FakeSettingsRepository()
    private val storage = FakeDownloadStorage()
    private val downloads =
        FetchDownloadManager(
            storage,
            FakeSystemDownloadManager(),
            InMemoryDownloadRepository(),
            scope,
            types = TestFileTypes,
            onError = { _, _ -> },
        )
    private val body = ArrivingBody()

    @After
    fun stop() {
        body.breakOff()
        scope.cancel()
    }

    private fun show(change: (BrowserSettings) -> BrowserSettings = { it }) {
        settings.current.value = change(BrowserSettings())
        val notices = DownloadNotices()
        compose.setContent {
            FetchTheme {
                Box {
                    BrowserScreen(
                        controller = controller,
                        settings = settings,
                        window = WindowGeometry(widthDp = 411f, heightDp = 914f),
                        shortcuts = FakeShortcutRepository(),
                        library = fakeLibrary(),
                        downloads = downloads,
                        downloadNotices = notices,
                    )
                    val tabs by controller.tabs.collectAsState()
                    DownloadPromptHost(downloads, notices = notices, showsPrivate = tabs.isPrivate)
                }
            }
        }
        open()
        // The ring may turn for ever, and the notices leave by themselves.
        compose.mainClock.autoAdvance = false
    }

    private fun open(isPrivate: Boolean = false): FakeEngineSession {
        compose.runOnUiThread { controller.openTab("https://example.com/", isPrivate = isPrivate) }
        compose.runOnUiThread { engine.session.finishLoading(title = "Example") }
        compose.mainClock.advanceTimeBy(1_000)
        return engine.session
    }

    private fun save(
        name: String = "report.pdf",
        length: Long = -1,
        isPrivate: Boolean = false,
        content: java.io.InputStream = body,
    ) = compose.runOnUiThread {
        downloads.request(
            DownloadRequest(
                url = "https://example.com/$name",
                fileName = name,
                mimeType = "application/pdf",
                contentLength = length,
                isPrivate = isPrivate,
                skipConfirmation = true,
                body = content,
            ),
        )
    }

    /** Waits, off the test's clock, for the thread that writes the file. */
    private fun await(condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!condition()) {
            check(System.currentTimeMillis() < end) { "Not in time" }
            org.robolectric.shadows.ShadowLooper
                .idleMainLooper()
            compose.mainClock.advanceTimeBy(50)
            Thread.sleep(5)
        }
        compose.mainClock.advanceTimeBy(500)
    }

    private fun exists(tag: String) =
        compose
            .onAllNodes(
                androidx.compose.ui.test
                    .hasTestTag(tag),
                useUnmergedTree = true,
            ).fetchSemanticsNodes()
            .isNotEmpty()

    private fun node(tag: String) = compose.onNodeWithTag(tag)

    private fun said(): String? =
        node(DOWNLOAD_NOTICE_TAG)
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.ContentDescription)
            ?.joinToString()

    private fun dismissNotice() {
        val dismiss =
            node(DOWNLOAD_NOTICE_TAG)
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsActions.CustomActions)
                .orEmpty()
                .single()
        compose.runOnUiThread { dismiss.action() }
        await { !exists(DOWNLOAD_NOTICE_TAG) }
    }

    @Test
    fun withoutDownloadsTheBarIsAsItWas() {
        show()

        assertEquals(false, exists(DOWNLOADS_BUTTON_TAG))
        assertEquals(false, exists(DOWNLOAD_NOTICE_TAG))
        node(ADDRESS_TAG).assertIsDisplayed()
    }

    @Test
    fun aStartIsSaidOnTheBarAndThenTheRingStays() {
        show()
        save()
        await { exists(DOWNLOAD_NOTICE_TAG) }

        assertEquals("Downloading report.pdf", said())
        for (tag in listOf(TAB_COUNT_TAG, MENU_BUTTON_TAG)) node(tag).assertIsDisplayed()
        assertNull("not in a toast too", ShadowToast.getLatestToast())
        compose.mainClock.advanceTimeBy(5_000)
        assertEquals(false, exists(DOWNLOAD_NOTICE_TAG))
        node(DOWNLOADS_BUTTON_TAG).assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        assertEquals("Downloading", state(DOWNLOADS_BUTTON_TAG))

        node(DOWNLOADS_BUTTON_TAG).performClick()
        await { exists(DOWNLOADS_LIST_TAG) }
    }

    @Test
    fun theMenuButtonIsHeldBesideANoticeAndTheRing() {
        show { it.copy(gestures = BarGestures(holdMenu = BarShortcut.Reload)) }
        save()
        await { exists(DOWNLOAD_NOTICE_TAG) }
        val reloads = engine.session.reloads

        fun hold() {
            node(MENU_BUTTON_TAG).performTouchInput { down(center) }
            compose.mainClock.advanceTimeBy(1_000)
            node(MENU_BUTTON_TAG).performTouchInput { up() }
            compose.mainClock.advanceTimeBy(100)
        }
        hold()
        assertEquals(reloads + 1, engine.session.reloads)
        await { !exists(DOWNLOAD_NOTICE_TAG) && exists(DOWNLOADS_BUTTON_TAG) }
        compose.runOnUiThread { engine.session.finishLoading(title = "Example") }
        hold()
        assertEquals(reloads + 2, engine.session.reloads)
        assertEquals(false, exists(MENU_TAG))
    }

    private fun state(tag: String) =
        node(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)

    @Test
    fun theRingKnowsHowFarItIs() {
        show()
        save(length = 100)
        await { exists(DOWNLOAD_NOTICE_TAG) }
        dismissNotice()
        body.send("x".repeat(60))

        await { state(DOWNLOADS_BUTTON_TAG) == "50% downloaded" }
    }

    @Test
    fun aFinishedFileIsOneTapAway() {
        show()
        save(content = TestBody("content"))
        await { exists(DOWNLOAD_NOTICE_TAG) && said() == "Downloaded report.pdf" }

        compose.onNodeWithText("Open", useUnmergedTree = true).assertExists()
        node(DOWNLOAD_NOTICE_TAG).performClick()
        await { !exists(DOWNLOAD_NOTICE_TAG) }
        val opened =
            org.robolectric.Shadows
                .shadowOf(compose.activity.application)
        await { opened.peekNextStartedActivity() != null }
        assertEquals("application/pdf", opened.nextStartedActivity.type)
        assertEquals(false, exists(DOWNLOADS_BUTTON_TAG))
    }

    @Test
    fun aFailureIsSaidAndLeadsToTheList() {
        show()
        save()
        await { exists(DOWNLOAD_NOTICE_TAG) }
        dismissNotice()
        body.breakOff()
        await { exists(DOWNLOAD_NOTICE_TAG) }

        assertEquals("Could not download report.pdf", said())
        node(DOWNLOAD_NOTICE_TAG).performClick()
        await { exists(DOWNLOADS_LIST_TAG) }
    }

    @Test
    fun aCancelledDownloadOnlyLeavesTheBar() {
        show()
        save()
        await { exists(DOWNLOAD_NOTICE_TAG) }
        dismissNotice()
        compose.runOnUiThread { downloads.cancelSaving(setOf(1L)) }

        await { !exists(DOWNLOADS_BUTTON_TAG) }
        assertEquals(false, exists(DOWNLOAD_NOTICE_TAG))
    }

    @Test
    fun whileTheAddressIsEditedAToastSaysIt() {
        show()
        node(ADDRESS_TAG).performClick()
        await { exists(ADDRESS_FIELD_TAG) }
        save()
        await { ShadowToast.getTextOfLatestToast() == "Downloading report.pdf" }

        assertEquals(false, exists(DOWNLOAD_NOTICE_TAG))
    }

    @Test
    fun aPrivateFileIsNotNamedAmongRegularTabs() {
        show()
        open(isPrivate = true)
        save(isPrivate = true)
        await { exists(DOWNLOAD_NOTICE_TAG) }
        assertEquals("Downloading report.pdf", said())

        compose.runOnUiThread {
            controller.selectTab(
                controller.tabs.value.normalTabs
                    .first()
                    .id,
            )
        }
        compose.mainClock.advanceTimeBy(500)
        assertEquals("Downloading a private file", said())
        compose.onNodeWithText("report.pdf", substring = true, useUnmergedTree = true).assertDoesNotExist()
        dismissNotice()

        body.end()
        await { exists(DOWNLOAD_NOTICE_TAG) }
        assertEquals("Downloaded a private file", said())
        compose.onNodeWithText("Open", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun aCollapsedBarComesBackForANoticeAndKeepsASmallRing() {
        show()
        val session = engine.session
        compose.runOnUiThread { session.scrollTo(800) }
        compose.mainClock.advanceTimeBy(1_000)
        save()
        await { exists(DOWNLOAD_NOTICE_TAG) }
        node(MENU_BUTTON_TAG).assertIsDisplayed()

        dismissNotice()
        await { exists(MINI_DOWNLOADS_TAG) }
        assertEquals(false, exists(MENU_BUTTON_TAG))
    }

    @Test
    fun theUsersOwnDownloadsButtonIsTheRing() {
        val own = BarButtons(before = emptyList(), after = listOf(BarAction.Downloads, BarAction.Tabs, BarAction.Menu))
        show { it.copy(customBarButtons = mapOf(BarForm.Pill to own)) }
        val button = barButtonTag(BarAction.Downloads)
        assertNull(state(button))
        save()
        await { exists(DOWNLOAD_NOTICE_TAG) }
        dismissNotice()

        assertEquals("Downloading", state(button))
        assertEquals(false, exists(DOWNLOADS_BUTTON_TAG))
    }

    @Test
    @Config(qualifiers = "w300dp-h914dp")
    fun withoutRoomForTheUsersButtonTheRingHasItsOwn() {
        val own =
            BarButtons(
                before = emptyList(),
                after = listOf(BarAction.Share, BarAction.Downloads, BarAction.Tabs, BarAction.Menu),
            )
        show { it.copy(customBarButtons = mapOf(BarForm.Pill to own)) }
        assertEquals(false, exists(barButtonTag(BarAction.Downloads)))
        save()
        await { exists(DOWNLOAD_NOTICE_TAG) }
        dismissNotice()

        assertEquals(true, exists(DOWNLOADS_BUTTON_TAG))
    }

    @Test
    fun severalDownloadsShareTheRing() {
        fun item(
            status: DownloadStatus,
            total: Long,
            arrived: Long = -1,
        ) = DownloadItem(1, "a", "", status, total, arrived)
        val running = item(DownloadStatus.Running, total = 100, arrived = 50)

        assertEquals(0.5f, downloadFraction(listOf(running)))
        assertEquals(0.75f, downloadFraction(listOf(running, item(DownloadStatus.Completed, 100))))
        assertEquals(0.5f, downloadFraction(listOf(running, item(DownloadStatus.Cancelled, 100, 90))))
        assertNull(downloadFraction(listOf(running, item(DownloadStatus.Running, -1, 90))))
        assertNull(downloadFraction(emptyList()))
    }
}
