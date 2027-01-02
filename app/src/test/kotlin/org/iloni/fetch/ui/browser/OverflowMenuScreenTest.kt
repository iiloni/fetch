package org.iloni.fetch.ui.browser

import android.content.ComponentName
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.iloni.fetch.MainActivity
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.core.data.bookmarks.Bookmark
import org.iloni.fetch.core.data.bookmarks.BookmarkFolder
import org.iloni.fetch.core.data.bookmarks.BookmarkRepository
import org.iloni.fetch.core.data.downloads.DownloadRecord
import org.iloni.fetch.core.data.downloads.DownloadStatus
import org.iloni.fetch.core.data.history.HistoryEntry
import org.iloni.fetch.core.data.settings.BrowserSettings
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
import org.iloni.fetch.ui.HOLD_TOOLTIP_TAG
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.extensions.AD_BLOCKER_BANNER_TAG
import org.iloni.fetch.ui.library.BOOKMARK_ADDED_TAG
import org.iloni.fetch.ui.library.BOOKMARK_DELETE_TAG
import org.iloni.fetch.ui.library.BOOKMARK_SAVE_TAG
import org.iloni.fetch.ui.library.BOOKMARK_TITLE_FIELD_TAG
import org.iloni.fetch.ui.library.FakeBookmarkRepository
import org.iloni.fetch.ui.library.FakeHistoryRepository
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.iloni.fetch.ui.tabs.TAB_SWITCHER_TAG
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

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

    private fun show(
        withHooks: Boolean = false,
        window: WindowGeometry = PHONE,
        fontScale: Float = 1f,
        hasConsole: Boolean = false,
    ) {
        val settings = BrowserSettings(developerMode = hasConsole, devConsoleEnabled = hasConsole)
        compose.setContent {
            val density = LocalDensity.current
            val scaled = Density(density.density, fontScale)
            FetchTheme {
                CompositionLocalProvider(LocalDensity provides scaled) {
                    BrowserScreen(
                        controller = controller,
                        settings = FakeSettingsRepository(settings),
                        window = window,
                        shortcuts = FakeShortcutRepository(),
                        library = library,
                        downloads = downloads.takeIf { withHooks },
                        onOpenSettings = if (withHooks) ({ settingsOpened++ }) else null,
                    )
                }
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
        compose.onNodeWithTag(MENU_RELOAD_TAG).assertTextEquals("Stop")
        compose.onNodeWithTag(MENU_RELOAD_TAG).assertContentDescriptionEquals("Stop").performClick()
        compose.onNodeWithTag(MENU_TAG).assertDoesNotExist()
        compose.runOnIdle { assertEquals(1, session.stops) }

        openMenu()
        compose.onNodeWithTag(MENU_RELOAD_TAG).assertContentDescriptionEquals("Reload").performClick()
        compose.runOnIdle { assertEquals(1, session.reloads) }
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
        // The bookmark's editor takes the menu's place.
        compose.onNodeWithTag(BOOKMARK_ADDED_TAG).assertIsDisplayed()
        compose.onNodeWithTag(MENU_BOOKMARK_TAG).assertDoesNotExist()
        compose.onNodeWithTag(BOOKMARK_SAVE_TAG).performClick()
        compose.onNodeWithTag(BOOKMARK_ADDED_TAG).assertDoesNotExist()

        // Taking it back leaves the menu open, to show the star empty.
        openMenu()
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
        compose.onNodeWithTag(BOOKMARK_ADDED_TAG).assertIsDisplayed()
    }

    @Test
    fun theEditorChangesOrRemovesTheBookmarkJustAdded() {
        show()
        load("https://example.com/article", title = "An article")
        openMenu()
        compose.onNodeWithTag(MENU_BOOKMARK_TAG).performClick()
        compose.onNodeWithText("Bookmark added").assertIsDisplayed()
        compose.onNodeWithText("Cancel").assertDoesNotExist()
        compose.onNodeWithTag(BOOKMARK_TITLE_FIELD_TAG).performTextReplacement("Read later")
        compose.onNodeWithTag(BOOKMARK_SAVE_TAG).performClick()
        compose.runOnIdle {
            val saved = bookmarks.state.value.single()
            assertEquals("Read later", saved.title)
            assertEquals("https://example.com/article", saved.url)
            bookmarks.state.value = emptyList()
        }

        openMenu()
        compose.onNodeWithTag(MENU_BOOKMARK_TAG).performClick()
        compose.onNodeWithTag(BOOKMARK_DELETE_TAG).performClick()
        compose.onNodeWithTag(BOOKMARK_ADDED_TAG).assertDoesNotExist()
        compose.runOnIdle { assertTrue(bookmarks.state.value.isEmpty()) }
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
            assertArrayEquals(
                "Fetch takes links itself",
                arrayOf(ComponentName(compose.activity, MainActivity::class.java)),
                chooser.getParcelableArrayExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, ComponentName::class.java),
            )
        }
        compose.onNodeWithTag(MENU_TAG).assertDoesNotExist()
    }

    @Test
    fun aNewTabHasNoPageToActOnAndTheRestStaysInPlace() {
        show()
        openMenu()
        for (tag in PAGE_TAGS) compose.onNodeWithTag(tag).assertDoesNotExist()
        // It shares a row with Settings, which would be alone there.
        compose.onNodeWithTag(MENU_SITE_TAG).assertIsNotEnabled()
        val rest = listOf(MENU_SITE_TAG, MENU_BOOKMARKS_TAG, MENU_NEW_TAB_TAG, MENU_REOPEN_TAB_TAG)
        val places = rest.map { bounds(it) }
        back()

        load("https://example.com/")
        openMenu()
        for (tag in PAGE_TAGS) compose.onNodeWithTag(tag).assertExists()
        assertEquals(places, rest.map { bounds(it) })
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
        desktop().assertContentDescriptionEquals("Desktop site, Follows the screen size")

        compose.onNodeWithTag(MENU_DESKTOP_TAG).performClick()
        compose.runOnIdle { session.finishLoading() }
        openMenu()
        compose.onNodeWithTag(MENU_DESKTOP_TAG).assertIsOn()
        desktop().assertContentDescriptionEquals("Desktop site, Chosen for this site")
    }

    private fun desktop() = compose.onNodeWithTag(MENU_DESKTOP_TAG)

    // Dark page

    @Test
    fun darkPageDarkensTheSiteWithoutReloadingAndSaysWhoseChoiceItIs() {
        show()
        val session = load("https://example.com/page")
        openMenu()
        compose.onNodeWithTag(MENU_DARK_PAGE_TAG).performScrollTo().assertIsOff()
        darkPage().assertContentDescriptionEquals("Dark page, Follows Settings")

        compose.onNodeWithTag(MENU_DARK_PAGE_TAG).performClick()
        compose.onNodeWithTag(MENU_TAG).assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(mapOf("https://example.com" to true), engine.darkPageSites)
            assertEquals(0, session.reloads)
        }
        openMenu()
        compose.onNodeWithTag(MENU_DARK_PAGE_TAG).performScrollTo().assertIsOn()
        darkPage().assertContentDescriptionEquals("Dark page, Chosen for this site")
    }

    private fun darkPage() = compose.onNodeWithTag(MENU_DARK_PAGE_TAG)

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
        darkPage().assertContentDescriptionEquals("Dark page, Paused in the light theme")

        // The menu follows the theme while it is open, and the site's choice is still there.
        compose.runOnIdle { isAppDark.value = true }
        compose.onNodeWithTag(MENU_DARK_PAGE_TAG).assertIsOn().assertIsEnabled()
        darkPage().assertContentDescriptionEquals("Dark page, Chosen for this site")
    }

    // Layout

    private fun bounds(tag: String) = compose.onNodeWithTag(tag).getBoundsInRoot()

    private fun assertSideBySide(vararg tags: String) {
        val tiles = tags.map { bounds(it) }
        assertEquals("on one line", 1, tiles.map { it.top }.toSet().size)
        assertEquals("in this order", tiles.sortedBy { it.left }, tiles)
        for (tag in tags) compose.onNodeWithTag(tag).assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun whatActsOnTheSameThingStandsTogether() {
        show(withHooks = true)
        load("https://example.com/")
        openMenu()
        assertSideBySide(
            MENU_RELOAD_TAG,
            MENU_SHARE_TAG,
            MENU_BOOKMARK_TAG,
            MENU_PIN_PAGE_TAG,
            MENU_HOME_SCREEN_TAG,
            MENU_FIND_TAG,
        )
        assertSideBySide(MENU_DESKTOP_TAG, MENU_DARK_PAGE_TAG)
        assertSideBySide(MENU_SPLIT_TAG, MENU_FLOATING_TAG, MENU_TRANSLATE_TAG, MENU_SITE_TAG, MENU_SETTINGS_TAG)
        assertSideBySide(MENU_BOOKMARKS_TAG, MENU_HISTORY_TAG, MENU_DOWNLOADS_TAG)
        assertSideBySide(*TAB_TAGS)
        val down =
            listOf(MENU_RELOAD_TAG, MENU_DESKTOP_TAG, MENU_SITE_TAG, MENU_HISTORY_TAG, MENU_NEW_TAB_TAG)
                .map { bounds(it).top }
        assertEquals(down.sorted(), down)
    }

    @Test
    fun theTabIconsNameThemselvesWhileHeldAndDoNothingMore() {
        show()
        load("https://example.com/")
        openMenu()
        val tabs = controller.tabs.value
        // Reopen closed tab has nothing to bring back, and still says what it is.
        compose.onNodeWithTag(MENU_REOPEN_TAB_TAG).assertIsNotEnabled()
        val names =
            mapOf(
                MENU_HOME_TAG to "Home",
                MENU_NEW_TAB_TAG to "New tab",
                MENU_NEW_PRIVATE_TAB_TAG to "New private tab",
                MENU_REOPEN_TAB_TAG to "Reopen closed tab",
                MENU_CLOSE_TAB_TAG to "Close tab",
                MENU_TABS_TAG to "Show all tabs",
            )
        for ((tag, name) in names) {
            compose.onNodeWithTag(tag).assertContentDescriptionEquals(name).performTouchInput { longClick() }
            compose.onNodeWithTag(HOLD_TOOLTIP_TAG).assertTextEquals(name)
        }
        compose.onNodeWithTag(MENU_TAG).assertIsDisplayed()
        compose.runOnIdle { assertEquals(tabs, controller.tabs.value) }
    }

    @Test
    fun homeShowsTheNewTabPageInTheTabAndBackBringsThePageBack() {
        show()
        val session = load("https://example.com/")
        val tabs =
            compose.runOnIdle {
                controller.tabs.value.tabs
                    .map { it.id }
            }
        openMenu()
        compose.onNodeWithTag(MENU_HOME_TAG).performClick()
        compose.onNodeWithTag(MENU_TAG).assertDoesNotExist()
        compose.onNodeWithTag(NEW_TAB_TAG).assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(
                tabs,
                controller.tabs.value.tabs
                    .map { it.id },
            )
        }

        openMenu()
        compose.onNodeWithTag(MENU_HOME_TAG).assertIsNotEnabled()
        back()
        back()
        compose.runOnIdle { session.finishLoading(title = "A page") }
        compose.onNodeWithTag(NEW_TAB_TAG).assertDoesNotExist()
        compose.runOnIdle { assertEquals("https://example.com/", session.state.value.url) }
    }

    @Test
    fun theLastTabIconOpensTheSwitcher() {
        show()
        load("https://example.com/")
        openMenu()
        compose.onNodeWithTag(MENU_TABS_TAG).performClick()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertExists()
    }

    @Test
    fun aSwitchSaysMoreThanItsNameOnlyWhereThereIsMoreToSay() {
        show()
        val session = load("https://example.com/")
        openMenu()
        desktop().assertTextEquals("Desktop site").performClick()
        compose.runOnIdle { session.finishLoading() }
        openMenu()
        desktop().assertTextEquals("Desktop site", "On for this site")
        darkPage().assertTextEquals("Dark page")
        compose.runOnIdle { isAppDark.value = false }
        darkPage().assertTextEquals("Dark page", "Paused")
    }

    @Test
    fun privateBrowsingEndsWhereAClosedTabWouldComeBack() {
        show(withHooks = true)
        load("https://example.com/")
        openMenu()
        val reopen = bounds(MENU_REOPEN_TAB_TAG)
        val newTab = bounds(MENU_NEW_TAB_TAG)
        back()

        compose.runOnIdle {
            controller.openTab("https://example.com/", isPrivate = true)
            engine.session.finishLoading(title = "Private")
        }
        openMenu()
        compose.onNodeWithTag(MENU_REOPEN_TAB_TAG).assertDoesNotExist()
        assertEquals(reopen, bounds(MENU_CLOSE_PRIVATE_TABS_TAG))
        assertEquals(newTab, bounds(MENU_NEW_TAB_TAG))
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp")
    fun theNarrowestPhoneStillHasTiles() {
        show(withHooks = true, window = WindowGeometry(widthDp = 320f, heightDp = 640f))
        load("https://example.com/")
        openMenu()
        assertSideBySide(
            MENU_RELOAD_TAG,
            MENU_SHARE_TAG,
            MENU_BOOKMARK_TAG,
            MENU_PIN_PAGE_TAG,
            MENU_HOME_SCREEN_TAG,
            MENU_FIND_TAG,
        )
        assertSideBySide(MENU_DESKTOP_TAG, MENU_DARK_PAGE_TAG)
        assertSideBySide(MENU_BOOKMARKS_TAG, MENU_HISTORY_TAG, MENU_DOWNLOADS_TAG)
        assertSideBySide(*TAB_TAGS)
        for (tag in TAB_TAGS) compose.onNodeWithTag(tag).assertWidthIsAtLeast(48.dp)
        val menu = bounds(MENU_TAG)
        assertTrue("clear of both edges: $menu", menu.left >= 16.dp && menu.right <= 304.dp)
    }

    @Test
    fun withLargeTextTheTilesAreRowsThatSayItAll() {
        show(withHooks = true, fontScale = 2f)
        load("https://example.com/")
        openMenu()
        assertTrue(bounds(MENU_BOOKMARKS_TAG).bottom <= bounds(MENU_HISTORY_TAG).top)
        compose.onNodeWithTag(MENU_DESKTOP_TAG).performScrollTo().assertTextEquals(
            "Desktop site",
            "Follows the screen size",
        )
        assertSideBySide(*TAB_TAGS)
        // Without a word under them, the page's icons name themselves too.
        compose.onNodeWithTag(MENU_PIN_PAGE_TAG).performTouchInput { longClick() }
        compose.onNodeWithTag(HOLD_TOOLTIP_TAG).assertTextEquals("Pin to new tab page")
    }

    @Test
    // A 411 dp window, less what the system's bars take of it.
    @Config(qualifiers = "w914dp-h363dp")
    fun onAPhoneOnItsSideAllOfItFits() {
        show(withHooks = true, window = WindowGeometry(widthDp = 914f, heightDp = 363f))
        load("https://example.com/")
        openMenu()
        for (tag in PAGE_TAGS) compose.onNodeWithTag(tag).assertIsDisplayed()
        assertSideBySide(MENU_DESKTOP_TAG, MENU_DARK_PAGE_TAG)
        assertSideBySide(MENU_SPLIT_TAG, MENU_FLOATING_TAG, MENU_TRANSLATE_TAG, MENU_SITE_TAG, MENU_SETTINGS_TAG)
        assertTrue(bounds(MENU_DARK_PAGE_TAG).right <= bounds(MENU_SPLIT_TAG).left)
        assertTrue(bounds(MENU_SITE_TAG).top < bounds(MENU_DARK_PAGE_TAG).bottom)
        assertSideBySide(MENU_BOOKMARKS_TAG, MENU_HISTORY_TAG, MENU_DOWNLOADS_TAG)
        assertSideBySide(*TAB_TAGS)
        assertTrue("none of it scrolled off", bounds(MENU_DESKTOP_TAG).top >= bounds(MENU_RELOAD_TAG).bottom)
    }

    /** Where [name] is, which is there in full. */
    private fun placeOf(
        icons: SemanticsMatcher,
        name: String,
    ): Rect {
        val node = compose.onAllNodes(icons and hasText(name), useUnmergedTree = true).fetchSemanticsNodes().last()
        val results = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!(results)
        val laidOut = results.single()
        assertFalse("$name is cut off", laidOut.isLineEllipsized(0) || laidOut.lineCount > 1)
        return node.boundsInRoot
    }

    /** Each name under an icon is there in full, and clear of the next one. */
    private fun assertNamesFit(
        window: WindowGeometry,
        vararg names: String,
        /** What shares another line. */
        others: List<String> = emptyList(),
    ) {
        show(withHooks = true, window = window, hasConsole = names.any { it.endsWith("onsole") })
        load("https://example.com/")
        openMenu()
        val icons = hasAnyAncestor(hasTestTag(MENU_TAG))
        val lines = listOf(names.toList(), others)
        val placed = lines.map { line -> line.map { placeOf(icons, it) } }
        for (line in placed) line.zipWithNext { a, b -> assertTrue("$a $b", a.right < b.left) }
        assertSideBySide(MENU_SPLIT_TAG, MENU_FLOATING_TAG, MENU_TRANSLATE_TAG, MENU_SITE_TAG, MENU_SETTINGS_TAG)
        // Read out in full, however short.
        compose.onNodeWithTag(MENU_SITE_TAG).assert(hasText("Site settings") or hasContentDescription("Site settings"))
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun withTheConsoleEveryNameFitsOnAPhone() =
        assertNamesFit(PHONE, "Split", "Float", "Translate", "Site", "Console", "Settings")

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun withoutItTheyFitToo() = assertNamesFit(PHONE, "Split view", "Float", "Translate", "Site settings", "Settings")

    @Test
    @Config(qualifiers = "w360dp-h780dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun onANarrowerPhoneTheyAreShorterBesideTheConsole() =
        assertNamesFit(WindowGeometry(360f, 780f), "Split", "Float", "Translate", "Site", "Console", "Settings")

    @Test
    @Config(qualifiers = "w320dp-h640dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun onTheNarrowestPhoneTheyFitAsWell() =
        assertNamesFit(WindowGeometry(320f, 640f), "Split", "Float", "Translate", "Site", "Console", "Settings")

    @Test
    @Config(qualifiers = "w914dp-h363dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun onItsSideTheyFitBesideTheSwitches() =
        assertNamesFit(
            WindowGeometry(914f, 363f),
            "Desktop site",
            "Dark page",
            "Split",
            "Float",
            "Translate",
            "Site",
            "Settings",
        )

    @Test
    @Config(qualifiers = "w914dp-h363dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun onItsSideSixIconsHaveALineOfTheirOwn() =
        assertNamesFit(
            WindowGeometry(914f, 363f),
            "Split",
            "Float",
            "Translate",
            "Site",
            "Console",
            "Settings",
            others = listOf("Desktop site", "Dark page", "Bookmarks", "History", "Downloads"),
        )

    @Test
    @Config(qualifiers = "w320dp-h640dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun onTheNarrowestPhoneTheyFitWithoutTheConsole() =
        assertNamesFit(WindowGeometry(320f, 640f), "Split", "Float", "Translate", "Site", "Settings")

    @Test
    fun whatIsLeftOverIsSharedEvenly() {
        assertEquals("all as wide as each other", listOf(50, 50), shareWidth(100, listOf(30, 50)))
        assertEquals(listOf(70, 30), shareWidth(100, listOf(60, 20)))
        assertEquals("too little for all", listOf(75, 25), shareWidth(100, listOf(150, 50)))
        assertEquals("but for a finger", listOf(60, 40), shareWidth(100, listOf(80, 40), least = 40))
    }

    @Test
    @Config(qualifiers = "w411dp-h320dp")
    fun aShortWindowStartsAtTheEndByTheThumb() {
        show(withHooks = true, window = WindowGeometry(widthDp = 411f, heightDp = 320f))
        load("https://example.com/")
        openMenu()
        compose.onNodeWithTag(MENU_BOOKMARKS_TAG).assertIsDisplayed()
        // The icons at either end never scroll away.
        compose.onNodeWithTag(MENU_RELOAD_TAG).assertIsDisplayed()
        for (tag in TAB_TAGS) compose.onNodeWithTag(tag).assertIsDisplayed()
        compose.onNodeWithTag(MENU_DESKTOP_TAG).assertIsNotDisplayed()
        compose.onNodeWithTag(MENU_DESKTOP_TAG).performScrollTo().assertIsDisplayed()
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
        val PAGE_TAGS =
            listOf(
                MENU_RELOAD_TAG,
                MENU_SHARE_TAG,
                MENU_BOOKMARK_TAG,
                MENU_FIND_TAG,
                MENU_PIN_PAGE_TAG,
                MENU_DESKTOP_TAG,
                MENU_DARK_PAGE_TAG,
            )
        val TAB_TAGS =
            arrayOf(
                MENU_HOME_TAG,
                MENU_NEW_TAB_TAG,
                MENU_NEW_PRIVATE_TAB_TAG,
                MENU_REOPEN_TAB_TAG,
                MENU_CLOSE_TAB_TAG,
                MENU_TABS_TAG,
            )
        val PHONE = WindowGeometry(widthDp = 411f, heightDp = 914f)
    }
}
