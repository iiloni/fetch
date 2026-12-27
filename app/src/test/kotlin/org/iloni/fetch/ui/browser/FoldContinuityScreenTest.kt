package org.iloni.fetch.ui.browser

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.update
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.browser.ScreenSide
import org.iloni.fetch.browser.SplitPair
import org.iloni.fetch.core.data.bookmarks.Bookmark
import org.iloni.fetch.core.data.bookmarks.BookmarkFolder
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.ENGINE_SURFACE_TAG
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.testing.testDownloadManager
import org.iloni.fetch.tier.Fold
import org.iloni.fetch.tier.FoldOrientation
import org.iloni.fetch.tier.FoldState
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.ADDRESS_FIELD_TAG
import org.iloni.fetch.ui.bar.ADDRESS_TAG
import org.iloni.fetch.ui.bar.BAR_TAG
import org.iloni.fetch.ui.bar.FIND_CLOSE_TAG
import org.iloni.fetch.ui.bar.FIND_COUNT_TAG
import org.iloni.fetch.ui.bar.FIND_FIELD_TAG
import org.iloni.fetch.ui.bar.FIND_NEXT_TAG
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.bar.MINI_PILL_TAG
import org.iloni.fetch.ui.bar.TAB_CHIP_TAG
import org.iloni.fetch.ui.bar.TAB_COUNT_TAG
import org.iloni.fetch.ui.bar.TAB_STRIP_TAG
import org.iloni.fetch.ui.library.BOOKMARK_LIST_TAG
import org.iloni.fetch.ui.library.FakeBookmarkRepository
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.LIBRARY_SEARCH_TAG
import org.iloni.fetch.ui.library.fakeLibrary
import org.iloni.fetch.ui.split.SPLIT_FIRST_TAG
import org.iloni.fetch.ui.split.SPLIT_SECOND_TAG
import org.iloni.fetch.ui.split.SplitAxis
import org.iloni.fetch.ui.tabs.TAB_DONE_TAG
import org.iloni.fetch.ui.tabs.TAB_SWITCHER_TAG
import org.iloni.fetch.ui.window.PARK_HANDLE_TAG
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.math.abs

/**
 * Fold and unfold are seamless (spec: Responsive tiers, ADR 0003): moving between the Fold 7's
 * cover and inner screens, or resizing across tiers in multi-window, changes the layout only.
 * The page is never reloaded or its surface rebuilt, and whatever the chrome shows stays.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w750dp-h960dp")
class FoldContinuityScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)
    private var window by mutableStateOf(COVER)

    @After
    fun stopController() {
        scope.cancel()
    }

    private val tabs get() = controller.tabs.value

    private val settings = FakeSettingsRepository()

    private fun show(bookmarks: FakeBookmarkRepository = FakeBookmarkRepository()) {
        compose.setContent {
            FetchTheme {
                BrowserScreen(
                    controller = controller,
                    settings = settings,
                    window = window,
                    shortcuts = FakeShortcutRepository(),
                    library = fakeLibrary(bookmarks),
                    downloads = testDownloadManager(scope),
                )
            }
        }
    }

    private fun load(
        url: String = "https://example.com/article",
        text: String = "",
    ): FakeEngineSession {
        lateinit var session: FakeEngineSession
        compose.runOnIdle {
            controller.openSession().loadUrl(url)
            session = engine.session
            session.pageText = text
            session.finishLoading(title = "An article")
        }
        return session
    }

    private fun unfold() = moveTo(INNER)

    private fun fold() = moveTo(COVER)

    private fun moveTo(geometry: WindowGeometry) {
        compose.runOnIdle { window = geometry }
        compose.waitForIdle()
    }

    private fun surfaceId(): Int = compose.onNodeWithTag(ENGINE_SURFACE_TAG).fetchSemanticsNode().id

    private fun back() = compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }

    @Test
    fun unfoldingAndFoldingKeepThePageItsSurfaceAndItsScroll() {
        show()
        val session = load()
        compose.runOnIdle { session.scrollTo(200) }
        compose.runOnIdle { session.scrollTo(600) }
        compose.onNodeWithTag(MINI_PILL_TAG, useUnmergedTree = true).assertIsDisplayed()
        val surface = surfaceId()

        unfold()
        compose.onNodeWithTag(TAB_COUNT_TAG).assertDoesNotExist()
        assertSame(session, controller.session.value)
        assertEquals(surface, surfaceId())
        assertEquals(600, session.scroll.value.scrollY)
        // Still collapsed: the page did not move, so neither does the bar.
        compose.onNodeWithTag(MINI_PILL_TAG, useUnmergedTree = true).assertIsDisplayed()

        fold()
        assertSame(session, controller.session.value)
        assertEquals(surface, surfaceId())
        assertEquals(1, engine.sessions.size)
        assertEquals(listOf("https://example.com/article"), session.loadedUrls)
        assertEquals(0, session.reloads)
        assertEquals(0, session.desktopReloads)
        assertFalse(session.isClosed)
    }

    @Test
    fun theTierChangesOnlyTheNextNavigationsSiteMode() {
        show()
        val session = load()
        assertFalse(session.state.value.desktopMode)

        unfold()
        // The page on screen stays as it was loaded; the next one asks for the desktop site.
        assertFalse(session.state.value.desktopMode)
        assertTrue(session.requestedDesktopMode)
        assertEquals(0, session.desktopReloads)
        assertEquals(0, session.reloads)

        fold()
        assertFalse(session.requestedDesktopMode)
        assertEquals(0, session.desktopReloads)
    }

    @Test
    fun theAddressBeingTypedSurvivesBothWays() {
        show()
        load()
        compose.onNodeWithTag(ADDRESS_TAG).performClick()
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).performTextReplacement("kotlin co")
        val typed = "kotlin co"
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertEditableText(typed)

        unfold()
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertIsFocused().assertEditableText(typed)
        compose.onNodeWithTag(TAB_STRIP_TAG).assertDoesNotExist()
        fold()
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertIsFocused().assertEditableText(typed)

        compose.onNodeWithTag(ADDRESS_FIELD_TAG).performImeAction()
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertDoesNotExist()
        assertEquals("https://www.google.com/search?q=kotlin+co", engine.session.loadedUrls.last())
    }

    @Test
    fun findInPageKeepsItsQueryMatchAndHighlights() {
        show()
        val session = load(text = "Fold here, fold there, fold everywhere")
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        compose.onNodeWithTag(MENU_FIND_TAG).performClick()
        compose.onNodeWithTag(FIND_FIELD_TAG).performTextInput("fold")
        compose.onNodeWithTag(FIND_NEXT_TAG).performClick()
        compose.onNodeWithTag(FIND_COUNT_TAG).assertTextEquals("2/3")

        unfold()
        compose.onNodeWithTag(FIND_FIELD_TAG).assertIsFocused().assertEditableText("fold")
        compose.onNodeWithTag(FIND_COUNT_TAG).assertTextEquals("2/3")
        fold()
        compose.onNodeWithTag(FIND_COUNT_TAG).assertTextEquals("2/3")
        assertEquals(0, session.findClears)
        assertEquals(2, session.findState.value.currentMatch)

        compose.onNodeWithTag(FIND_CLOSE_TAG).performClick()
        compose.onNodeWithTag(FIND_FIELD_TAG).assertDoesNotExist()
        assertEquals(1, session.findClears)
    }

    @Test
    fun theActiveTabStaysAndTheStripShowsIt() {
        show()
        val ids = mutableListOf<String>()
        compose.runOnIdle {
            listOf("One", "Two", "Three").forEach { title ->
                controller.openTab("https://${title.lowercase()}.example/")
                engine.session.finishLoading(title = title)
                ids += tabs.activeTabId!!
            }
            controller.selectTab(ids[1])
        }
        val session = controller.session.value

        unfold()
        assertEquals(ids[1], tabs.activeTabId)
        assertSame(session, controller.session.value)
        compose.onNode(hasText("Two") and hasTestTag(TAB_CHIP_TAG)).assertIsDisplayed().assertIsSelected()

        fold()
        assertEquals(ids[1], tabs.activeTabId)
        compose.onNodeWithTag(TAB_STRIP_TAG).assertDoesNotExist()
        compose.onNodeWithTag(TAB_COUNT_TAG).assertIsDisplayed()
    }

    @Test
    fun aSplitViewStaysOpenAndItsPanesOnlyTurn() {
        show()
        val (one, two) =
            compose.runOnIdle {
                listOf("One", "Two").map { title ->
                    controller.openTab("https://${title.lowercase()}.example/").also {
                        engine.session.finishLoading(title = title)
                    }
                }
            }
        unfold()
        compose.runOnIdle {
            controller.openPair(one, two)
            controller.setSplitRatio(0.6f)
        }
        compose.waitForIdle()
        val pair = SplitPair(one, two, 0.6f)
        assertPanesAre(SplitAxis.Across)
        val surfaces = surfaceIds()

        fold()
        assertEquals("left is upper, right is lower", pair, tabs.split)
        assertPanesAre(SplitAxis.Down)
        assertEquals("the same surfaces", surfaces, surfaceIds())
        moveTo(SIDEWAYS)
        assertPanesAre(SplitAxis.Across)
        fold()
        unfold()
        assertEquals(pair, tabs.split)
        assertPanesAre(SplitAxis.Across)
        assertEquals(surfaces, surfaceIds())
        assertEquals(one, tabs.activeTabId)
        for (session in engine.sessions.filter { it.loadedUrls.isNotEmpty() }) {
            assertEquals(1, session.loadedUrls.size)
            assertEquals(0, session.reloads + session.desktopReloads)
            assertFalse(session.isClosed)
        }
    }

    @Test
    fun aShareTooSmallForOneScreenIsBackOnTheOther() {
        show()
        compose.runOnIdle {
            val ids = listOf("one", "two").map { controller.openTab("https://$it.example/") }
            controller.openPair(ids[0], ids[1])
            // As low as the upper pane may be on the cover screen: too narrow for the inner one.
            controller.setSplitRatio(0.25f)
        }
        compose.waitForIdle()
        unfold()
        val left = compose.onNodeWithTag(SPLIT_FIRST_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue("at its least width: $left", left.width >= 260f)
        fold()
        assertEquals(0.25f, tabs.split!!.ratio)
    }

    @Test
    fun aFloatingTabGoesFromTheTopToItsSideAndBack() {
        show()
        load(url = "https://one.example/")
        compose.runOnIdle { controller.openTab("https://two.example/") }
        val session = engine.session
        compose.runOnIdle {
            session.finishLoading(title = "Two")
            controller.floatTab(tabs.activeTabId!!, ScreenSide.Right)
        }
        compose.waitForIdle()
        val surfaces = surfaceIds()
        assertEquals(2, surfaces.size)
        val atTheTop = bounds(FLOATING_PAGE_TAG)
        assertTrue("$atTheTop", atTheTop.top < 40.dp && atTheTop.right - atTheTop.left > 400.dp)

        unfold()
        assertTrue("at its side: ${bounds(FLOATING_PAGE_TAG)}", bounds(FLOATING_PAGE_TAG).left > 330.dp)
        assertEquals(surfaces, surfaceIds())
        compose.runOnIdle { controller.parkFloating() }
        compose.waitForIdle()
        compose.onNodeWithTag(PARK_HANDLE_TAG).assertIsDisplayed()

        fold()
        compose.onNodeWithTag(PARK_HANDLE_TAG).assertIsDisplayed()
        assertEquals("parked it stays parked", true, tabs.floating?.isParked)
        assertEquals(ScreenSide.Right, tabs.floating?.side)
        assertEquals(1, session.loadedUrls.size)
        assertEquals(0, session.reloads)
    }

    private fun assertPanesAre(axis: SplitAxis) {
        val (first, second) =
            listOf(SPLIT_FIRST_TAG, SPLIT_SECOND_TAG).map {
                compose.onNodeWithTag(it, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            }
        val isApart = if (axis == SplitAxis.Down) first.bottom < second.top else first.right < second.left
        assertTrue("$axis: $first $second", isApart)
    }

    private fun surfaceIds(): Set<Int> =
        compose
            .onAllNodesWithTag(ENGINE_SURFACE_TAG, useUnmergedTree = true)
            .fetchSemanticsNodes()
            .mapTo(mutableSetOf()) { it.id }

    @Test
    fun theTabSwitcherStaysOpen() {
        show()
        load()
        compose.onNodeWithTag(TAB_COUNT_TAG).performClick()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertIsDisplayed()

        unfold()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertIsDisplayed()
        fold()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertIsDisplayed()
        compose.onNodeWithTag(TAB_DONE_TAG).performClick()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertDoesNotExist()
    }

    @Test
    fun bookmarksHistoryAndDownloadsStayOpen() {
        show()
        val session = load()
        for ((item, sheet) in listOf(
            MENU_BOOKMARKS_TAG to BOOKMARKS_SHEET_TAG,
            MENU_HISTORY_TAG to HISTORY_SHEET_TAG,
            MENU_DOWNLOADS_TAG to DOWNLOADS_SHEET_TAG,
        )) {
            compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
            compose.onNodeWithTag(item).performClick()
            compose.onNodeWithTag(sheet).assertIsDisplayed()

            unfold()
            compose.onNodeWithTag(sheet).assertIsDisplayed()
            fold()
            compose.onNodeWithTag(sheet).assertIsDisplayed()

            back()
            compose.onNodeWithTag(sheet).assertDoesNotExist()
        }
        assertEquals(0, session.reloads)
    }

    @Test
    fun aSheetOpenAcrossAFoldKeepsItsFolderSearchAndPlace() {
        val bookmarks = FakeBookmarkRepository()
        bookmarks.folders.value = listOf(BookmarkFolder(1, "Recipes", null, 0, 0))
        bookmarks.state.value = List(60) { Bookmark(it + 1L, "Saved ${it + 10}", "https://site$it.example/", 1, 0, 0) }
        show(bookmarks)
        load()
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        compose.onNodeWithTag(MENU_BOOKMARKS_TAG).performClick()
        compose.onNodeWithText("Recipes").performClick()
        compose.onNodeWithTag(BOOKMARK_LIST_TAG).performScrollToNode(hasText("Saved 50"))
        val place = scrolled()
        assertTrue("scrolled", place > 0f)

        unfold()
        assertEquals(place, scrolled(), 0f)
        compose.onNodeWithText("Saved 50").assertIsDisplayed()
        fold()
        assertEquals(place, scrolled(), 0f)

        compose.onNodeWithTag(LIBRARY_SEARCH_TAG).performTextInput("Saved 4")
        unfold()
        compose.onNodeWithTag(LIBRARY_SEARCH_TAG).assertEditableText("Saved 4")
        compose.onNodeWithText("Saved 42").assertIsDisplayed()
    }

    private fun scrolled(): Float =
        compose
            .onNodeWithTag(BOOKMARK_LIST_TAG)
            .fetchSemanticsNode()
            .config[SemanticsProperties.VerticalScrollAxisRange]
            .value()

    @Test
    fun aSheetFloatsAtThePillsSideOnlyWhileUnfolded() {
        window = INNER
        show()
        load()
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        compose.onNodeWithTag(MENU_HISTORY_TAG).performClick()
        val open = bounds(HISTORY_SHEET_TAG)
        // In line with the bar, and clear of it.
        assertNear(bounds(BAR_TAG).right, open.right)
        assertNear(bounds(BAR_TAG).top - 12.dp, open.bottom)
        assertTrue("the page has more room than it: $open", open.left > open.right - open.left)

        compose.runOnIdle { settings.current.update { it.copy(urlPillSide = UrlPillSide.Left) } }
        compose.waitForIdle()
        assertNear(bounds(BAR_TAG).left, bounds(HISTORY_SHEET_TAG).left)

        fold()
        val folded = bounds(HISTORY_SHEET_TAG)
        assertNear(750.dp - folded.right, folded.left)
        assertTrue("$folded", folded.right - folded.left > open.right - open.left)
    }

    private fun parkHistory(): SemanticsNodeInteraction {
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        compose.onNodeWithTag(MENU_HISTORY_TAG).performClick()
        compose.onNodeWithTag(HISTORY_SHEET_TAG).performTouchInput {
            swipe(Offset(60.dp.toPx(), 36.dp.toPx()), Offset(300.dp.toPx(), 36.dp.toPx()))
        }
        return compose.onNodeWithTag(PARK_HANDLE_TAG)
    }

    @Test
    fun aParkedSheetLeavesTheBrowserInUse() {
        window = INNER
        show()
        val session = load()
        compose.runOnIdle {
            session.loadUrl("https://example.com/next")
            session.finishLoading(title = "Next")
        }
        val handle = parkHistory()
        handle.assertIsDisplayed()

        // Back is the page's again.
        back()
        compose.waitForIdle()
        assertEquals("https://example.com/article", session.state.value.url)
        handle.assertIsDisplayed()

        // The bar's layers have the screen to themselves, and leave it parked.
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        handle.assertDoesNotExist()
        compose.onNodeWithTag(MENU_DOWNLOADS_TAG).performClick()
        compose.onNodeWithTag(DOWNLOADS_SHEET_TAG).assertIsDisplayed()
        handle.assertDoesNotExist()
        compose.onNodeWithTag(HISTORY_SHEET_TAG).assertDoesNotExist()
    }

    @Test
    fun editingTheAddressLeavesASheetParked() {
        window = INNER
        show()
        load()
        val handle = parkHistory()
        compose.onNodeWithTag(ADDRESS_TAG).performClick()
        handle.assertDoesNotExist()
        back()
        handle.assertIsDisplayed()
        handle.performClick()
        compose.onNodeWithTag(HISTORY_SHEET_TAG).assertIsDisplayed()
    }

    @Test
    fun aMenuOpenAcrossAResizeFollowsThePill() {
        window = INNER
        show()
        load()
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        assertNear(bounds(BAR_TAG).right, bounds(MENU_TAG).right)

        // Multi-window shrinks the app to a column: Compact, with the pill centered.
        moveTo(WindowGeometry(widthDp = 420f, heightDp = 960f))
        compose.onNodeWithTag(MENU_TAG).assertIsDisplayed()
        assertNear(bounds(BAR_TAG).right, bounds(MENU_TAG).right)
    }

    private fun bounds(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true).getBoundsInRoot()

    private fun assertNear(
        expected: Dp,
        actual: Dp,
    ) = assertTrue("expected $expected, was $actual", abs(expected.value - actual.value) <= 1.5f)

    private fun SemanticsNodeInteraction.assertEditableText(text: String) =
        this.assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(text)))

    private companion object {
        /** The Galaxy Z Fold 7's screens at the default display size (see LayoutTierPolicyTest). */
        val COVER = WindowGeometry(widthDp = 411f, heightDp = 960f)
        val SIDEWAYS = WindowGeometry(widthDp = 960f, heightDp = 411f)
        val INNER =
            WindowGeometry(
                widthDp = 750f,
                heightDp = 832f,
                folds = listOf(Fold(FoldOrientation.Vertical, FoldState.Flat)),
            )
    }
}
