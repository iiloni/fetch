package org.iloni.fetch.ui.browser

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.core.data.bookmarks.Bookmark
import org.iloni.fetch.core.data.bookmarks.BookmarkFolder
import org.iloni.fetch.core.data.bookmarks.BookmarkRepository
import org.iloni.fetch.core.data.downloads.DownloadRecord
import org.iloni.fetch.core.data.downloads.DownloadStatus
import org.iloni.fetch.core.data.history.HistoryEntry
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.extensions.AdBlockerProblem
import org.iloni.fetch.core.engine.extensions.AdBlockerStatus
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.downloads.InMemoryDownloadRepository
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.testing.testDownloadManager
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.extensions.AD_BLOCKER_BANNER_TAG
import org.iloni.fetch.ui.library.FakeBookmarkRepository
import org.iloni.fetch.ui.library.FakeHistoryRepository
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The overflow menu's v1 items (spec: The bar, Bookmarks and History) and what it mounts. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class OverflowMenuScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val isAppDark = MutableStateFlow(true)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope, isAppDark = isAppDark)
    private val bookmarks = FakeBookmarkRepository()
    private val history =
        FakeHistoryRepository(
            listOf(HistoryEntry(1, "https://visited.example/", "Visited page", System.currentTimeMillis(), 1)),
        )
    private var library = fakeLibrary(bookmarks, history)
    private val downloadRecords = InMemoryDownloadRepository()
    private val downloads = testDownloadManager(scope, repository = downloadRecords)
    private var settingsOpened = 0

    @After
    fun stopController() {
        scope.cancel()
    }

    private fun show(withHooks: Boolean = false) {
        compose.setContent {
            FetchTheme {
                BrowserScreen(
                    controller = controller,
                    settings = FakeSettingsRepository(),
                    window = PHONE,
                    shortcuts = FakeShortcutRepository(),
                    library = library,
                    downloads = downloads.takeIf { withHooks },
                    onOpenSettings = if (withHooks) ({ settingsOpened++ }) else null,
                )
            }
        }
    }

    private fun load(
        url: String,
        title: String = "A page",
        finish: Boolean = true,
    ): FakeEngineSession {
        lateinit var session: FakeEngineSession
        compose.runOnIdle {
            controller.openSession().loadUrl(url)
            session = engine.session
            if (finish) session.finishLoading(title = title)
        }
        return session
    }

    private fun openMenu() = compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()

    private fun back() = compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }

    // Quick actions

    @Test
    fun reloadAndStopFollowTheLoad() {
        show()
        val session = load("https://example.com/", finish = false)
        openMenu()
        compose.onNodeWithTag(MENU_RELOAD_TAG).assertContentDescriptionEquals("Stop").performClick()
        compose.onNodeWithTag(MENU_TAG).assertDoesNotExist()
        compose.runOnIdle { assertEquals(1, session.stops) }

        openMenu()
        compose.onNodeWithTag(MENU_RELOAD_TAG).assertContentDescriptionEquals("Reload").performClick()
        compose.runOnIdle { assertEquals(1, session.reloads) }
    }

    @Test
    fun forwardIsOnlyThereWhenThePageCanGoForward() {
        show()
        load("https://one.example/")
        openMenu()
        compose.onNodeWithTag(MENU_FORWARD_TAG).assertIsNotEnabled()
    }

    @Test
    fun theStarBookmarksThePageAndTakesItBack() {
        show()
        load("https://example.com/article", title = "An article")
        openMenu()
        compose.onNodeWithTag(MENU_BOOKMARK_TAG).assertContentDescriptionEquals("Bookmark this page").performClick()

        compose.runOnIdle {
            val saved = bookmarks.state.value.single()
            assertEquals("https://example.com/article", saved.url)
            assertEquals("An article", saved.title)
        }
        // The menu stays open, with the star filled.
        compose.onNodeWithTag(MENU_BOOKMARK_TAG).assertContentDescriptionEquals("Remove bookmark").performClick()
        compose.runOnIdle { assertTrue(bookmarks.state.value.isEmpty()) }
        compose.onNodeWithTag(MENU_BOOKMARK_TAG).assertContentDescriptionEquals("Bookmark this page")
    }

    @Test
    fun aQuickSecondTapOnTheStarNeverSavesTwice() {
        val slow = SlowBookmarkRepository()
        library = fakeLibrary(slow, history)
        show()
        load("https://example.com/article", title = "An article")
        openMenu()
        compose.onNodeWithTag(MENU_BOOKMARK_TAG).performClick()
        // Shown at once, before the repository has written it.
        compose.onNodeWithTag(MENU_BOOKMARK_TAG).assertContentDescriptionEquals("Remove bookmark").performClick()

        compose.runOnIdle { slow.release() }
        compose.runOnIdle { assertEquals(1, slow.state.value.size) }
        compose.onNodeWithTag(MENU_BOOKMARK_TAG).assertContentDescriptionEquals("Remove bookmark")
    }

    @Test
    fun shareOffersThePageToOtherApps() {
        show()
        load("https://example.com/article", title = "An article")
        openMenu()
        compose.onNodeWithTag(MENU_SHARE_TAG).performClick()

        compose.runOnIdle {
            val chooser = shadowOf(compose.activity).nextStartedActivity
            assertEquals(Intent.ACTION_CHOOSER, chooser.action)
            @Suppress("DEPRECATION")
            val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
            assertEquals(Intent.ACTION_SEND, send.action)
            assertEquals("https://example.com/article", send.getStringExtra(Intent.EXTRA_TEXT))
            assertEquals("An article", send.getStringExtra(Intent.EXTRA_SUBJECT))
        }
        compose.onNodeWithTag(MENU_TAG).assertDoesNotExist()
    }

    @Test
    fun aNewTabHasNothingToShareOrBookmark() {
        show()
        openMenu()
        compose.onNodeWithTag(MENU_SHARE_TAG).assertIsNotEnabled()
        compose.onNodeWithTag(MENU_BOOKMARK_TAG).assertIsNotEnabled()
        compose.onNodeWithTag(MENU_RELOAD_TAG).assertIsNotEnabled()
    }

    // Sheets

    @Test
    fun bookmarksOpensItsSheetAndAnEntryLoadsInTheTab() {
        bookmarks.state.value = listOf(Bookmark(7, "Saved page", "https://saved.example/", null, 0, 0))
        show()
        val session = load("https://example.com/")
        openMenu()
        compose.onNodeWithTag(MENU_BOOKMARKS_TAG).performClick()
        compose.onNodeWithTag(BOOKMARKS_SHEET_TAG).assertIsDisplayed()

        compose.onNode(hasText("Saved page") and hasAnyAncestor(hasTestTag(BOOKMARKS_SHEET_TAG))).performClick()
        compose.onNodeWithTag(BOOKMARKS_SHEET_TAG).assertDoesNotExist()
        compose.runOnIdle { assertEquals("https://saved.example/", session.state.value.url) }
    }

    @Test
    fun backGoesUpFromABookmarkFolderBeforeItClosesTheSheet() {
        bookmarks.folders.value =
            listOf(BookmarkFolder(1, "Work", null, 0, 0), BookmarkFolder(2, "Projects", 1, 0, 0))
        show()
        load("https://one.example/")
        val session = load("https://two.example/")
        openMenu()
        compose.onNodeWithTag(MENU_BOOKMARKS_TAG).performClick()
        compose.onNodeWithText("Work").performClick()
        compose.onNodeWithText("Projects").performClick()
        compose.onNodeWithText("This folder is empty").assertIsDisplayed()

        back()
        compose.onNodeWithText("Projects").assertIsDisplayed()
        compose.onNodeWithText("This folder is empty").assertDoesNotExist()
        back()
        compose.onNodeWithTag(BOOKMARKS_SHEET_TAG).assertIsDisplayed()
        compose.onNodeWithText("Projects").assertDoesNotExist()
        back()
        compose.onNodeWithTag(BOOKMARKS_SHEET_TAG).assertDoesNotExist()
        compose.runOnIdle { assertEquals("https://two.example/", session.state.value.url) }
    }

    @Test
    fun historyOpensItsSheetAndBackClosesItBeforeThePage() {
        show()
        load("https://one.example/")
        val session = load("https://two.example/")
        openMenu()
        compose.onNodeWithTag(MENU_HISTORY_TAG).performClick()
        compose.onNodeWithTag(HISTORY_SHEET_TAG).assertIsDisplayed()
        compose.onNodeWithText("Visited page").assertIsDisplayed()

        back()
        compose.onNodeWithTag(HISTORY_SHEET_TAG).assertDoesNotExist()
        compose.runOnIdle { assertEquals("https://two.example/", session.state.value.url) }
    }

    @Test
    fun aTapOutsideASheetClosesIt() {
        show()
        load("https://example.com/")
        openMenu()
        compose.onNodeWithTag(MENU_BOOKMARKS_TAG).performClick()
        // Above the sheet, which covers the middle of the screen.
        compose.onNodeWithTag(LIBRARY_SCRIM_TAG).performTouchInput { click(Offset(centerX, 20f)) }
        compose.onNodeWithTag(BOOKMARKS_SHEET_TAG).assertDoesNotExist()
    }

    // Desktop site

    @Test
    fun desktopSiteSaysWhetherItFollowsTheScreenOrTheSite() {
        show()
        val session = load("https://example.com/")
        openMenu()
        compose.onNodeWithTag(MENU_DESKTOP_TAG).assertIsOff()
        compose.onNodeWithText("Follows the screen size").assertIsDisplayed()

        compose.onNodeWithTag(MENU_DESKTOP_TAG).performClick()
        compose.runOnIdle { session.finishLoading() }
        openMenu()
        compose.onNodeWithTag(MENU_DESKTOP_TAG).assertIsOn()
        compose.onNodeWithText("Chosen for this site").assertIsDisplayed()
    }

    // Dark page

    @Test
    fun darkPageDarkensTheSiteWithoutReloadingAndSaysWhoseChoiceItIs() {
        show()
        val session = load("https://example.com/page")
        openMenu()
        compose.onNodeWithTag(MENU_DARK_PAGE_TAG).performScrollTo().assertIsOff()
        compose.onNodeWithText("Follows Settings").assertIsDisplayed()

        compose.onNodeWithTag(MENU_DARK_PAGE_TAG).performClick()
        compose.onNodeWithTag(MENU_TAG).assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(mapOf("https://example.com" to true), engine.darkPageSites)
            assertEquals(0, session.reloads)
        }
        openMenu()
        compose.onNodeWithTag(MENU_DARK_PAGE_TAG).performScrollTo().assertIsOn()
        compose.onNodeWithText("Chosen for this site").assertIsDisplayed()
    }

    @Test
    fun darkPageIsPausedWhileTheAppIsLight() {
        show()
        load("https://example.com/page")
        compose.runOnIdle {
            controller.toggleDarkPage()
            isAppDark.value = false
        }
        openMenu()
        compose
            .onNodeWithTag(MENU_DARK_PAGE_TAG)
            .performScrollTo()
            .assertIsOff()
            .assertIsNotEnabled()
        compose.onNodeWithText("Paused in the light theme").assertIsDisplayed()

        // The menu follows the theme while it is open, and the site's choice is still there.
        compose.runOnIdle { isAppDark.value = true }
        compose.onNodeWithTag(MENU_DARK_PAGE_TAG).assertIsOn().assertIsEnabled()
        compose.onNodeWithText("Chosen for this site").assertIsDisplayed()
    }

    @Test
    fun aNewTabHasNoPageToDarken() {
        show()
        openMenu()
        compose.onNodeWithTag(MENU_DARK_PAGE_TAG).performScrollTo().assertIsNotEnabled()
    }

    // Downloads, and the hook for Settings

    @Test
    fun downloadsAndSettingsAppearOnlyOnceTheirScreensExist() {
        show()
        load("https://example.com/")
        openMenu()
        compose.onNodeWithTag(MENU_DOWNLOADS_TAG).assertDoesNotExist()
        compose.onNodeWithTag(MENU_SETTINGS_TAG).assertDoesNotExist()
    }

    @Test
    fun downloadsOpensItsSheetWithTheListAndBackClosesIt() {
        compose.runOnIdle {
            downloadRecords.records.value =
                listOf(
                    DownloadRecord(
                        id = 1,
                        systemDownloadId = 7,
                        url = "https://example.com/report.pdf",
                        fileName = "report.pdf",
                        mimeType = "application/pdf",
                        destinationUri = null,
                        totalBytes = 2_000_000,
                        status = DownloadStatus.Completed,
                        createdAtEpochMs = 0,
                    ),
                )
        }
        show(withHooks = true)
        val session = load("https://example.com/")
        openMenu()
        compose.onNodeWithTag(MENU_DOWNLOADS_TAG).performClick()

        compose.onNodeWithTag(MENU_TAG).assertDoesNotExist()
        compose.onNodeWithTag(DOWNLOADS_SHEET_TAG).assertIsDisplayed()
        compose.onNode(hasText("report.pdf") and hasAnyAncestor(hasTestTag(DOWNLOADS_SHEET_TAG))).assertIsDisplayed()
        back()
        compose.onNodeWithTag(DOWNLOADS_SHEET_TAG).assertDoesNotExist()
        compose.runOnIdle { assertEquals("https://example.com/", session.state.value.url) }
    }

    @Test
    fun theSettingsHookOpensItsScreen() {
        show(withHooks = true)
        load("https://example.com/")
        openMenu()
        compose.onNodeWithTag(MENU_SETTINGS_TAG).performClick()
        compose.runOnIdle { assertEquals(1, settingsOpened) }
    }

    // The ad blocker banner

    @Test
    fun theAdBlockerBannerShowsWhenTheInstallIsOfflineAndRetries() {
        show()
        load("https://example.com/")
        compose.onNodeWithTag(AD_BLOCKER_BANNER_TAG).assertDoesNotExist()

        compose.runOnIdle { engine.extensions.status.value = AdBlockerStatus.OfflineRetry(AdBlockerProblem.Network) }
        compose.onNodeWithTag(AD_BLOCKER_BANNER_TAG).assertIsDisplayed()
        compose.onNodeWithText("Retry").performClick()
        compose.runOnIdle { assertEquals(1, engine.extensions.retries) }
    }

    @Test
    fun theAdBlockerBannerStepsAsideForTheMenu() {
        show()
        load("https://example.com/")
        compose.runOnIdle { engine.extensions.status.value = AdBlockerStatus.Failed(AdBlockerProblem.HashMismatch) }
        compose.onNodeWithTag(AD_BLOCKER_BANNER_TAG).assertIsDisplayed()

        openMenu()
        compose.onNodeWithTag(AD_BLOCKER_BANNER_TAG).assertDoesNotExist()
        back()
        compose.onNodeWithTag(AD_BLOCKER_BANNER_TAG).assertIsDisplayed()
    }

    @Test
    fun aRetryStaysOnScreenAcrossTheMenu() {
        show()
        load("https://example.com/")
        compose.runOnIdle { engine.extensions.status.value = AdBlockerStatus.OfflineRetry(AdBlockerProblem.Network) }
        compose.onNodeWithText("Retry").performClick()
        compose.runOnIdle { engine.extensions.status.value = AdBlockerStatus.Downloading }

        openMenu()
        compose.onNodeWithTag(AD_BLOCKER_BANNER_TAG).assertDoesNotExist()
        back()
        compose.onNodeWithTag(AD_BLOCKER_BANNER_TAG).assertIsDisplayed()
    }

    /** Bookmarks whose writes wait until [release], like a slow database. */
    private class SlowBookmarkRepository(
        private val delegate: FakeBookmarkRepository = FakeBookmarkRepository(),
    ) : BookmarkRepository by delegate {
        private val gate = CompletableDeferred<Unit>()
        val state get() = delegate.state

        fun release() = gate.complete(Unit)

        override suspend fun add(
            title: String,
            url: String,
            folderId: Long?,
        ): Long {
            gate.await()
            return delegate.add(title, url, folderId)
        }

        override suspend fun delete(id: Long) {
            gate.await()
            delegate.delete(id)
        }
    }

    private companion object {
        val PHONE = WindowGeometry(widthDp = 411f, heightDp = 914f)
    }
}
