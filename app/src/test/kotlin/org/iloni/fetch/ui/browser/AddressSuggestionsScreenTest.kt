package org.iloni.fetch.ui.browser

import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.browser.FaviconStore
import org.iloni.fetch.core.data.bookmarks.Bookmark
import org.iloni.fetch.core.data.history.HistoryEntry
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.solidIcon
import org.iloni.fetch.testing.temporaryDirectory
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.Fold
import org.iloni.fetch.tier.FoldOrientation
import org.iloni.fetch.tier.FoldState
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.FAVICON_TAG
import org.iloni.fetch.ui.bar.ADDRESS_FIELD_TAG
import org.iloni.fetch.ui.bar.ADDRESS_TAG
import org.iloni.fetch.ui.bar.BAR_TAG
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.bar.SUGGESTIONS_TAG
import org.iloni.fetch.ui.bar.SUGGESTION_MONOGRAM_TAG
import org.iloni.fetch.ui.bar.SUGGESTION_TAG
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
import org.robolectric.annotation.Config
import kotlin.math.abs
import kotlin.math.roundToInt

/** Suggestions over the editing pill (spec: The bar), in both tiers and in private tabs. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class AddressSuggestionsScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val favicons = FaviconStore(temporaryDirectory(), io = Dispatchers.Unconfined)

    /** What the browser records, apart from what the field suggests. */
    private val recorded = FakeHistoryRepository()
    private val controller: BrowserController =
        testBrowserController(engine, scope, history = recorded, favicons = favicons)

    private val shortcuts =
        FakeShortcutRepository().apply { runBlocking { pin("Pinned", "https://example.net/") } }
    private val bookmarks =
        FakeBookmarkRepository(listOf(Bookmark(1, "Bookmarked", "https://example.org/saved", null, 0, 0)))
    private val history =
        FakeHistoryRepository(
            listOf(HistoryEntry(1, "https://example.com/read", "Visited", System.currentTimeMillis(), 1)),
        )
    private var window by mutableStateOf(PHONE)
    private var covered by mutableStateOf(false)

    @After
    fun stopController() {
        scope.cancel()
    }

    // Opening

    @Test
    fun nothingIsSuggestedUntilSomethingIsTyped() {
        show()
        edit()
        assertClosed()

        type("exam")
        awaitRows(3)
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).performTextClearance()
        assertClosed()
    }

    @Test
    fun aPagesOwnAddressIsNotSearchedForUntilItChanges() {
        show()
        load("https://example.com/read")
        edit()
        compose.mainClock.advanceTimeBy(SETTLE_MS)
        assertClosed()

        compose.onNodeWithTag(ADDRESS_FIELD_TAG).performTextReplacement("example.org")
        awaitRows(1)
        row("Bookmarked").assertIsDisplayed()
    }

    @Test
    fun textThatMatchesNothingShowsNoPanel() {
        show()
        edit()
        type("exam")
        awaitRows(3)
        type("zzz")
        compose.waitUntil { panelCount() == 0 }
    }

    // The rows

    @Test
    fun rowsNameTheirPageAddressAndSourceWithTheBestOneNearestThePill() {
        show()
        edit()
        type("exam")
        awaitRows(3)

        row("Pinned").assert(hasText("example.net")).assert(hasContentDescription("Pinned shortcut"))
        row("Bookmarked").assert(hasText("example.org/saved")).assert(hasContentDescription("Bookmark"))
        row("Visited").assert(hasText("example.com/read")).assert(hasContentDescription("History"))

        val best = row("Pinned").getBoundsInRoot()
        val second = row("Bookmarked").getBoundsInRoot()
        val third = row("Visited").getBoundsInRoot()
        assertTrue(third.bottom <= second.top && second.bottom <= best.top)
        // Read out best first all the same.
        assertEquals(listOf(0f, 1f, 2f), listOf("Pinned", "Bookmarked", "Visited").map(::traversalIndex))
    }

    @Test
    fun everyRowIsALabeledTouchTarget() {
        show()
        edit()
        type("exam")
        awaitRows(3)
        for (title in listOf("Pinned", "Bookmarked", "Visited")) {
            row(title)
                .assertHasClickAction()
                .assertHeightIsAtLeast(48.dp)
                .assert(
                    SemanticsMatcher("is labeled Open") {
                        it.config.getOrNull(SemanticsActions.OnClick)?.label == "Open"
                    },
                )
        }
        compose.onNodeWithTag(SUGGESTIONS_TAG).assert(
            SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Suggestions"),
        )
    }

    @Test
    fun aSiteShowsItsIconAndOneWithoutItsInitial() {
        runBlocking { favicons.save("https://example.net/", isPrivate = false, solidIcon(0xFF00AA00.toInt())) }
        show()
        edit()
        type("exam")
        awaitRows(3)
        // The new tab page behind shows it too, on its shortcut.
        val icons = hasTestTag(FAVICON_TAG) and hasAnyAncestor(hasTestTag(SUGGESTIONS_TAG))
        compose.waitUntil { compose.onAllNodes(icons, useUnmergedTree = true).fetchSemanticsNodes().size == 1 }
        assertEquals(2, count(SUGGESTION_MONOGRAM_TAG))
    }

    // Opening a page

    @Test
    fun aTapOpensThePageAndEndsEditing() {
        show()
        edit()
        type("exam")
        awaitRows(3)
        row("Bookmarked").performClick()

        compose.waitForIdle()
        assertEquals(listOf("https://example.org/saved"), engine.session.loadedUrls)
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertDoesNotExist()
        assertClosed()
    }

    // Leaving

    @Test
    fun submittingWhatWasTypedClosesThePanel() {
        show()
        edit()
        type("example.com")
        awaitRows(1)
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).performImeAction()
        assertClosed()
        assertEquals(listOf("https://example.com"), engine.session.loadedUrls)
    }

    @Test
    fun backClosesThePanelWithEditing() {
        show()
        edit()
        type("exam")
        awaitRows(3)
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertDoesNotExist()
        assertClosed()
        assertTrue(engine.sessions.all { it.loadedUrls.isEmpty() })
    }

    @Test
    fun aTapOutsideClosesThePanelWithEditing() {
        show()
        load("https://page.test/")
        edit()
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).performTextReplacement("exam")
        awaitRows(3)
        compose.onNodeWithTag(EDITING_SCRIM_TAG).performClick()
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertDoesNotExist()
        assertClosed()
    }

    @Test
    fun anotherTabShowingEndsEditing() {
        show()
        load("https://page.test/")
        edit()
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).performTextReplacement("exam")
        awaitRows(3)
        compose.runOnIdle { controller.openFromApp("https://elsewhere.test/") }
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertDoesNotExist()
        assertClosed()
    }

    @Test
    fun aNewTabKeepsTheFieldItOpensWith() {
        show()
        load("https://page.test/")
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        compose.onNodeWithTag(MENU_NEW_TAB_TAG).performClick()
        type("exam")
        awaitRows(3)
    }

    @Test
    fun settingsOverTheBrowserHidesThePanel() {
        show()
        edit()
        type("exam")
        awaitRows(3)
        covered = true
        assertClosed()
    }

    // Private tabs

    @Test
    fun aPrivateTabIsOfferedSavedPagesButNeverHistory() {
        runBlocking { favicons.save("https://example.net/", isPrivate = false, solidIcon(0xFF00AA00.toInt())) }
        show()
        compose.runOnIdle { controller.openTab(isPrivate = true) }
        edit()
        type("exam")
        awaitRows(2)
        row("Pinned").assertIsDisplayed()
        row("Bookmarked").assertIsDisplayed()
        // Regular browsing's icon would tell that the site was visited.
        assertEquals(0, count(FAVICON_TAG))
        assertEquals(2, count(SUGGESTION_MONOGRAM_TAG))

        row("Pinned").performClick()
        compose.runOnIdle { engine.session.finishLoading(title = "Example") }
        assertTrue(engine.session.isPrivate)
        assertEquals(listOf("https://example.net/"), engine.session.loadedUrls)
        assertEquals(emptyList<String>(), recorded.writes)
        assertEquals(emptyList<String>(), history.writes)
    }

    @Test
    fun whatARegularTabFoundIsGoneAtOnceInAPrivateOne() {
        show()
        edit()
        type("exam")
        awaitRows(3)
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { controller.openTab(isPrivate = true) }
        repeat(2) { compose.mainClock.advanceTimeByFrame() }
        compose.onNodeWithText("Visited").assertDoesNotExist()
        compose.mainClock.autoAdvance = true
    }

    // Layout

    @Test
    fun thePanelSitsOnThePillAsWideAsItIsInCompact() {
        show()
        edit()
        type("exam")
        awaitRows(3)
        assertOnThePill()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun thePanelSitsOnTheCenteredFieldInExpanded() {
        window = TABLET
        show()
        load("https://page.test/")
        edit()
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).performTextReplacement("exam")
        awaitRows(3)
        assertOnThePill()
        val panel = compose.onNodeWithTag(SUGGESTIONS_TAG).getBoundsInRoot()
        assertNear(640.dp, panel.width)
        assertNear(640.dp, (panel.left + panel.right) / 2)

        row("Visited").performClick()
        compose.waitForIdle()
        assertEquals("https://example.com/read", engine.session.loadedUrls.last())
        assertClosed()
    }

    @Test
    @Config(qualifiers = "w750dp-h960dp")
    fun aFoldMovesThePanelWithThePill() {
        window = COVER
        show()
        edit()
        type("exam")
        awaitRows(3)
        assertOnThePill()
        window = INNER
        compose.waitForIdle()
        compose.onAllNodesWithTag(SUGGESTION_TAG).assertCountEquals(3)
        assertOnThePill()
    }

    @Test
    fun theKeyboardLiftsThePanelWithThePill() {
        show()
        edit()
        type("exam")
        awaitRows(3)
        giveTheWindowAKeyboard(300.dp)
        assertOnThePill()
        assertTrue(compose.onNodeWithTag(BAR_TAG).getBoundsInRoot().bottom <= 614.dp)
    }

    @Test
    @Config(qualifiers = "w914dp-h411dp-land")
    fun aShortWindowKeepsTheBestMatchInViewAboveTheKeyboard() {
        window = LANDSCAPE
        show()
        edit()
        type("exam")
        awaitRows(3)
        giveTheWindowAKeyboard(220.dp)

        assertOnThePill()
        val panel = compose.onNodeWithTag(SUGGESTIONS_TAG).getBoundsInRoot()
        assertTrue("top ${panel.top}", panel.top >= 0.dp)
        val best = row("Pinned").assertIsDisplayed().getBoundsInRoot()
        assertTrue(best.top >= panel.top && best.bottom <= panel.bottom)
    }

    @Test
    @Config(qualifiers = "w914dp-h411dp-land")
    fun aWindowWithoutRoomForARowShowsNone() {
        window = LANDSCAPE
        show()
        edit()
        giveTheWindowAKeyboard(300.dp)
        type("exam")
        compose.mainClock.advanceTimeBy(SETTLE_MS)
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithTag(SUGGESTION_TAG).fetchSemanticsNodes().none { it.layoutInfo.isPlaced })
    }

    private fun show() {
        compose.setContent {
            FetchTheme {
                BrowserScreen(
                    controller = controller,
                    settings = FakeSettingsRepository(),
                    window = window,
                    shortcuts = shortcuts,
                    library = fakeLibrary(bookmarks, history),
                    covered = covered,
                )
            }
        }
    }

    private fun load(url: String) {
        compose.runOnIdle {
            controller.openSession().loadUrl(url)
            engine.session.finishLoading(title = "A page")
        }
    }

    private fun edit() {
        compose.onNodeWithTag(ADDRESS_TAG).performClick()
        compose.waitForIdle()
    }

    private fun type(text: String) = compose.onNodeWithTag(ADDRESS_FIELD_TAG).performTextInput(text)

    private fun row(title: String) = compose.onNode(hasTestTag(SUGGESTION_TAG) and hasText(title))

    private fun count(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size

    private fun panelCount() = count(SUGGESTIONS_TAG)

    /** They are ranked off the main thread, so they take a moment. */
    private fun awaitRows(count: Int) {
        compose.waitUntil { count(SUGGESTION_TAG) == count }
        compose.waitForIdle()
    }

    private fun assertClosed() {
        compose.waitForIdle()
        compose.onNodeWithTag(SUGGESTIONS_TAG).assertDoesNotExist()
    }

    private fun traversalIndex(title: String): Float? =
        row(title).fetchSemanticsNode().config.getOrNull(SemanticsProperties.TraversalIndex)

    private fun assertOnThePill() {
        val pill = compose.onNodeWithTag(BAR_TAG).getBoundsInRoot()
        val panel = compose.onNodeWithTag(SUGGESTIONS_TAG).getBoundsInRoot()
        assertNear(pill.top - 8.dp, panel.bottom)
        assertNear(pill.left, panel.left)
        assertNear(pill.right, panel.right)
    }

    private fun assertNear(
        expected: Dp,
        actual: Dp,
    ) = assertTrue("expected $expected, was $actual", abs((expected - actual).value) <= 1f)

    private fun giveTheWindowAKeyboard(height: Dp) {
        compose.waitForIdle()
        compose.runOnUiThread {
            val ime = WindowInsetsCompat.Type.ime()
            val insets =
                WindowInsetsCompat
                    .Builder()
                    .setInsets(ime, Insets.of(0, 0, 0, (height.value * compose.density.density).roundToInt()))
                    .setVisible(ime, true)
                    .build()
            val content = compose.activity.findViewById<ViewGroup>(android.R.id.content)
            ViewCompat.dispatchApplyWindowInsets(content.getChildAt(0), insets)
        }
        compose.waitForIdle()
    }

    private companion object {
        val PHONE = WindowGeometry(widthDp = 411f, heightDp = 914f)
        val LANDSCAPE = WindowGeometry(widthDp = 914f, heightDp = 411f)
        val TABLET = WindowGeometry(widthDp = 1280f, heightDp = 800f)
        val COVER = WindowGeometry(widthDp = 411f, heightDp = 960f)
        val INNER =
            WindowGeometry(
                widthDp = 750f,
                heightDp = 832f,
                folds = listOf(Fold(FoldOrientation.Vertical, FoldState.Flat)),
            )

        /** Long enough for a lookup nobody should have started to show. */
        const val SETTLE_MS = 1_000L
    }
}
