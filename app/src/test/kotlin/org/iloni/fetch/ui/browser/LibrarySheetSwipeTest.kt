package org.iloni.fetch.ui.browser

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.core.data.bookmarks.Bookmark
import org.iloni.fetch.core.data.bookmarks.BookmarkFolder
import org.iloni.fetch.core.data.history.HistoryEntry
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.testing.testDownloadManager
import org.iloni.fetch.ui.library.BOOKMARK_FOLDER_ROW_TAG
import org.iloni.fetch.ui.library.BOOKMARK_LIST_TAG
import org.iloni.fetch.ui.library.BOOKMARK_PATH_TAG
import org.iloni.fetch.ui.library.FakeBookmarkRepository
import org.iloni.fetch.ui.library.FakeHistoryRepository
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.HISTORY_LIST_TAG
import org.iloni.fetch.ui.library.fakeLibrary
import org.iloni.fetch.ui.sites.ActiveSite
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The sheets' swipe up or down to dismiss, and sideways at the side of a wide screen, against their lists and rows. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class LibrarySheetSwipeTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller = testBrowserController(FakeBrowserEngine(), scope)
    private val downloads = testDownloadManager(scope)
    private val history = FakeHistoryRepository()
    private val bookmarks = FakeBookmarkRepository()
    private var sheet by mutableStateOf<LibrarySheet?>(null)
    private var side by mutableStateOf<UrlPillSide?>(null)
    private var dismissals = 0
    private var opened = 0
    private val played = mutableListOf<HapticFeedbackType>()

    @After
    fun stopScope() {
        scope.cancel()
    }

    private fun show(
        shown: LibrarySheet,
        entries: Int = 0,
        reducedMotion: Boolean = false,
        side: UrlPillSide? = null,
    ) {
        this.side = side
        history.state.value =
            List(entries) { HistoryEntry(it + 1L, "https://site$it.example/", "Entry $it", 1_000_000L - it, 1) }
        // All in the last of several folders, each in the one before.
        bookmarks.folders.value =
            List(FOLDERS) { BookmarkFolder(it + 1L, "A long name $it", it.toLong().takeIf { id -> id > 0 }, 0, 0) }
        bookmarks.state.value =
            List(entries) {
                Bookmark(it + 1L, "Saved ${it + 10}", "https://site$it.example/", FOLDERS.toLong(), 0, 0)
            }
        sheet = shown
        val feedback =
            object : HapticFeedback {
                override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                    played += hapticFeedbackType
                }
            }
        val library = fakeLibrary(bookmarks, history)
        val shortcuts = FakeShortcutRepository()
        val site =
            ActiveSite(
                controller.siteSettings,
                controller.siteData,
                "https://example.com",
                isPrivate = false,
                isSecure = true,
            )
        compose.setContent {
            CompositionLocalProvider(LocalHapticFeedback provides feedback) {
                FetchTheme(reducedMotion = reducedMotion) {
                    LibrarySheetHost(
                        sheet = sheet,
                        library = library,
                        shortcuts = shortcuts,
                        onOpen = { opened++ },
                        onDismiss = {
                            dismissals++
                            sheet = null
                        },
                        downloads = downloads,
                        site = site,
                        side = this@LibrarySheetSwipeTest.side,
                    )
                }
            }
        }
        compose.waitForIdle()
        played.clear()
    }

    private val tags =
        mapOf(
            LibrarySheet.Bookmarks to BOOKMARKS_SHEET_TAG,
            LibrarySheet.History to HISTORY_SHEET_TAG,
            LibrarySheet.Downloads to DOWNLOADS_SHEET_TAG,
            LibrarySheet.Site to SITE_SHEET_TAG,
        )

    private fun sheetNode(shown: LibrarySheet = LibrarySheet.History) = compose.onNodeWithTag(tags.getValue(shown))

    private fun top(shown: LibrarySheet = LibrarySheet.History) = sheetNode(shown).fetchSemanticsNode().positionInRoot.y

    /** On the header, clear of its button. */
    private val TouchInjectionScope.header get() = Offset(60.dp.toPx(), 36.dp.toPx())

    /** Drags by [dy] dp in small steps and holds still at the end, or in a few quick ones to [fling]. */
    private fun TouchInjectionScope.dragFrom(
        start: Offset,
        dy: Float,
        fling: Boolean = false,
        lift: Boolean = true,
    ) {
        down(start)
        val steps = if (fling) FLING_STEPS else STEPS
        repeat(steps) { moveBy(Offset(0f, dy.dp.toPx() / steps)) }
        if (!fling) repeat(10) { move(delayMillis = 20) }
        if (lift) up()
    }

    private fun assertDismissed(shown: LibrarySheet = LibrarySheet.History) {
        compose.waitForIdle()
        sheetNode(shown).assertDoesNotExist()
        assertEquals("told once", 1, dismissals)
    }

    private fun assertOpenAt(
        rest: Float,
        shown: LibrarySheet = LibrarySheet.History,
    ) {
        compose.waitForIdle()
        sheetNode(shown).assertIsDisplayed()
        assertEquals("back in its place", rest, top(shown), 1f)
        assertEquals(0, dismissals)
    }

    private fun dismissesByHeader(
        shown: LibrarySheet,
        dy: Float,
    ) {
        show(shown)
        sheetNode(shown).performTouchInput { dragFrom(header, dy) }
        assertDismissed(shown)
        assertEquals("one tick, at the threshold", listOf(HapticFeedbackType.GestureThresholdActivate), played)
    }

    @Test
    fun swipingTheBookmarksSheetDownDismissesIt() = dismissesByHeader(LibrarySheet.Bookmarks, 220f)

    @Test
    fun swipingTheBookmarksSheetUpDismissesIt() = dismissesByHeader(LibrarySheet.Bookmarks, -220f)

    @Test
    fun swipingTheHistorySheetDownDismissesIt() = dismissesByHeader(LibrarySheet.History, 220f)

    @Test
    fun swipingTheHistorySheetUpDismissesIt() = dismissesByHeader(LibrarySheet.History, -220f)

    @Test
    fun swipingTheDownloadsSheetDownDismissesIt() = dismissesByHeader(LibrarySheet.Downloads, 220f)

    @Test
    fun swipingTheDownloadsSheetUpDismissesIt() = dismissesByHeader(LibrarySheet.Downloads, -220f)

    @Test
    fun swipingTheSiteSheetDownDismissesIt() = dismissesByHeader(LibrarySheet.Site, 220f)

    @Test
    fun swipingTheSiteSheetUpDismissesIt() = dismissesByHeader(LibrarySheet.Site, -220f)

    @Test
    fun theSiteSheetsControlsCarryItWhenTheyDoNotScroll() {
        show(LibrarySheet.Site)
        sheetNode(LibrarySheet.Site).performTouchInput { dragFrom(center, 220f) }
        assertDismissed(LibrarySheet.Site)
    }

    @Test
    fun aShortDragFollowsTheFingerAndSpringsBack() {
        show(LibrarySheet.History)
        val rest = top()
        for (dy in listOf(80f, -80f)) {
            sheetNode().performTouchInput { dragFrom(header, dy, lift = false) }
            compose.waitForIdle()
            val moved = (top() - rest) / compose.density.density
            // Less the touch slop, which starts the drag.
            assertEquals("follows the finger", dy, moved, 20f)
            sheetNode().performTouchInput { up() }
            assertOpenAt(rest)
        }
        assertTrue("no tick short of the threshold", played.isEmpty())
    }

    @Test
    fun aFlickDismissesShortOfTheThreshold() {
        show(LibrarySheet.History)
        sheetNode().performTouchInput { dragFrom(header, 100f, fling = true) }
        assertDismissed()
        assertEquals(listOf(HapticFeedbackType.GestureThresholdActivate), played)
    }

    @Test
    fun aFlickBackKeepsTheSheet() {
        show(LibrarySheet.History)
        val rest = top()
        sheetNode().performTouchInput {
            dragFrom(header, 260f, lift = false)
            repeat(4) { moveBy(Offset(0f, -20.dp.toPx())) }
            up()
        }
        assertOpenAt(rest)
    }

    @Test
    fun aGestureTheSystemCancelsKeepsTheSheet() {
        show(LibrarySheet.History)
        val rest = top()
        sheetNode().performTouchInput {
            dragFrom(header, 220f, fling = true, lift = false)
            cancel()
        }
        assertOpenAt(rest)
    }

    private fun leavesInOneMotion(
        dy: Float,
        reducedMotion: Boolean,
    ) {
        show(LibrarySheet.History, reducedMotion = reducedMotion)
        val direction = if (dy > 0f) 1 else -1
        compose.mainClock.autoAdvance = false
        sheetNode().performTouchInput { dragFrom(header, dy) }
        assertEquals("dismissed as the finger lifts", 1, dismissals)

        val tops = mutableListOf<Float>()
        while (compose.onAllNodesWithTag(HISTORY_SHEET_TAG).fetchSemanticsNodes().isNotEmpty()) {
            assertTrue("gone within two seconds", tops.size < 125)
            tops += top() * direction
            compose.mainClock.advanceTimeByFrame()
        }
        assertEquals("never turns back", tops.sorted(), tops)
        val height =
            compose.activity.window.decorView.height
                .toFloat()
        // Up, the sheet's foot leaves past the top; it is 85% of the space, so its top is well above.
        assertTrue("off the screen: ${tops.last()}", tops.last() > if (dy > 0f) height * 0.95f else height * 0.5f)
        assertEquals(1, dismissals)
    }

    @Test
    fun aDismissedSheetLeavesDownwardsInOneMotion() = leavesInOneMotion(220f, reducedMotion = false)

    @Test
    fun aDismissedSheetLeavesUpwardsInOneMotion() = leavesInOneMotion(-220f, reducedMotion = false)

    @Test
    fun withReducedMotionASheetLeavesWithoutTurningBack() = leavesInOneMotion(220f, reducedMotion = true)

    @Test
    fun withReducedMotionAShortDragReturnsWithoutOvershoot() {
        show(LibrarySheet.History, reducedMotion = true)
        val rest = top()
        compose.mainClock.autoAdvance = false
        sheetNode().performTouchInput {
            dragFrom(header, 80f, lift = false)
            // Thrown back towards its place.
            repeat(2) { moveBy(Offset(0f, -15.dp.toPx())) }
            up()
        }
        repeat(125) {
            assertTrue("never past its place", top() >= rest - 1f)
            compose.mainClock.advanceTimeByFrame()
        }
        compose.mainClock.autoAdvance = true
        assertOpenAt(rest)
    }

    @Test
    fun aSheetOpenedAgainOnItsWayOutComesBack() {
        show(LibrarySheet.History)
        val rest = top()
        compose.mainClock.autoAdvance = false
        sheetNode().performTouchInput { dragFrom(header, 220f) }
        repeat(4) { compose.mainClock.advanceTimeByFrame() }
        sheet = LibrarySheet.Bookmarks
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(rest, top(LibrarySheet.Bookmarks), 1f)

        sheetNode(LibrarySheet.Bookmarks).performTouchInput { dragFrom(header, 220f) }
        compose.waitForIdle()
        sheetNode(LibrarySheet.Bookmarks).assertDoesNotExist()
        assertEquals(2, dismissals)
    }

    @Test
    fun aSheetOpensInItsPlaceAfterOneWasSwipedAway() {
        show(LibrarySheet.History)
        val rest = top()
        sheetNode().performTouchInput { dragFrom(header, 220f) }
        assertDismissed()
        sheet = LibrarySheet.History
        compose.waitForIdle()
        assertEquals(rest, top(), 1f)
    }

    // Lists

    private fun list(tag: String = HISTORY_LIST_TAG): SemanticsNodeInteraction = compose.onNodeWithTag(tag)

    @Test
    fun scrollingAListLeavesTheSheetInPlace() {
        show(LibrarySheet.History, entries = 60)
        val rest = top()
        list().performTouchInput { dragFrom(center, -300f) }
        assertOpenAt(rest)
        compose.onNodeWithText("Entry 0").assertDoesNotExist()

        // Back to the top and on: the same gesture scrolled the list, so it stops there.
        list().performTouchInput { dragFrom(Offset(centerX, 20.dp.toPx()), 500f) }
        assertOpenAt(rest)
        compose.onNodeWithText("Entry 0").assertIsDisplayed()
        assertEquals("no row was tapped", 0, opened)
    }

    @Test
    fun aFlungListStopsAtItsEndWithoutMovingTheSheet() {
        show(LibrarySheet.History, entries = 20)
        val rest = top()
        list().performTouchInput { dragFrom(center, -300f, fling = true) }
        assertOpenAt(rest)
        compose.onNodeWithText("Entry 19").assertIsDisplayed()
    }

    @Test
    fun pullingAListDownFromItsTopDismisses() {
        show(LibrarySheet.History, entries = 60)
        list().performTouchInput { dragFrom(center, 220f) }
        assertDismissed()
        assertEquals("no row was tapped", 0, opened)
    }

    @Test
    fun pullingAListUpFromItsEndDismisses() {
        show(LibrarySheet.History, entries = 60)
        // All the way, past the room its last row keeps from the dock: the day's heading is the first item.
        list().performScrollToIndex(60)
        list().performTouchInput { dragFrom(center, -220f) }
        assertDismissed()
    }

    @Test
    fun aListThatFitsIsPulledEitherWay() {
        show(LibrarySheet.History, entries = 2)
        list().performTouchInput { dragFrom(center, -220f) }
        assertDismissed()
        sheet = LibrarySheet.History
        compose.waitForIdle()
        list().performTouchInput { dragFrom(center, 220f) }
        compose.waitForIdle()
        sheetNode().assertDoesNotExist()
        assertEquals(2, dismissals)
    }

    @Test
    fun aSheetPulledAndPushedBackHandsTheRestToItsList() {
        show(LibrarySheet.History, entries = 60)
        val rest = top()
        list().performTouchInput {
            dragFrom(center, 100f, lift = false)
            repeat(STEPS) { moveBy(Offset(0f, -300.dp.toPx() / STEPS)) }
            repeat(10) { move(delayMillis = 20) }
            up()
        }
        assertOpenAt(rest)
        compose.onNodeWithText("Entry 0").assertDoesNotExist()
    }

    @Test
    fun aHistoryRowStillSwipesAway() {
        show(LibrarySheet.History, entries = 5)
        val rest = top()
        compose.onNodeWithText("Entry 1").performTouchInput { swipeLeft() }
        assertOpenAt(rest)
        compose.onNodeWithText("Entry 1").assertDoesNotExist()
    }

    @Test
    fun theFolderPathStillScrollsAndCarriesTheSheet() {
        show(LibrarySheet.Bookmarks, entries = 30)
        val rest = top(LibrarySheet.Bookmarks)
        repeat(FOLDERS) {
            compose.onNode(hasText("A long name $it") and hasTestTag(BOOKMARK_FOLDER_ROW_TAG)).performClick()
        }
        // It opens at its end, where the open folder is.
        val top = compose.onNode(hasText("Bookmarks") and hasAnyAncestor(hasTestTag(BOOKMARK_PATH_TAG)))
        val before = top.fetchSemanticsNode().positionInRoot.x
        compose.onNodeWithTag(BOOKMARK_PATH_TAG).performTouchInput {
            down(center)
            repeat(STEPS) { moveBy(Offset(10.dp.toPx(), 0f)) }
            up()
        }
        assertOpenAt(rest, LibrarySheet.Bookmarks)
        assertTrue("the path opens at its end, not at $before", before < 0f)
        assertTrue("the path scrolled", top.fetchSemanticsNode().positionInRoot.x > before)

        list(BOOKMARK_LIST_TAG).performTouchInput { dragFrom(center, 220f) }
        assertDismissed(LibrarySheet.Bookmarks)
    }

    // At the side of a wide screen

    private fun left(shown: LibrarySheet = LibrarySheet.History) =
        sheetNode(shown).fetchSemanticsNode().positionInRoot.x

    private fun TouchInjectionScope.sideways(
        start: Offset,
        dx: Float,
        fling: Boolean = false,
    ) {
        down(start)
        val steps = if (fling) FLING_STEPS else STEPS
        repeat(steps) { moveBy(Offset(dx.dp.toPx() / steps, 0f)) }
        if (!fling) repeat(10) { move(delayMillis = 20) }
        up()
    }

    private fun assertStaysOpen(from: Float) {
        compose.waitForIdle()
        assertEquals(from, left(), 1f)
        assertEquals(0, dismissals)
    }

    @Test
    fun aWindowGoesOutOverItsOwnSide() {
        show(LibrarySheet.History, side = UrlPillSide.Right)
        sheetNode().performTouchInput { sideways(header, 200f) }
        assertDismissed()
    }

    @Test
    fun aWindowOnTheLeftGoesOutOverTheLeft() {
        show(LibrarySheet.Site, side = UrlPillSide.Left)
        sheetNode(LibrarySheet.Site).performTouchInput { sideways(Offset(200.dp.toPx(), 36.dp.toPx()), -200f) }
        assertDismissed(LibrarySheet.Site)
    }

    @Test
    fun aFlickSidewaysIsEnough() {
        show(LibrarySheet.History, side = UrlPillSide.Right)
        sheetNode().performTouchInput { sideways(header, 100f, fling = true) }
        assertDismissed()
    }

    @Test
    fun aWindowDoesNotGoTowardThePageNorFromAShortPull() {
        show(LibrarySheet.History, side = UrlPillSide.Right)
        val rest = left()
        sheetNode().performTouchInput { sideways(Offset(250.dp.toPx(), 36.dp.toPx()), -200f) }
        assertStaysOpen(rest)
        sheetNode().performTouchInput { sideways(header, 40f) }
        assertStaysOpen(rest)
    }

    @Test
    fun aSwipeOnARowNeverMovesTheWindow() {
        show(LibrarySheet.History, entries = 20, side = UrlPillSide.Right)
        val rest = left()
        sheetNode().performTouchInput { sideways(Offset(60.dp.toPx(), 200.dp.toPx()), 220f) }
        assertStaysOpen(rest)
    }

    @Test
    fun aListScrolledAskewStillScrolls() {
        show(LibrarySheet.Bookmarks, entries = 60, side = UrlPillSide.Right)
        repeat(FOLDERS) {
            compose.onNode(hasText("A long name $it") and hasTestTag(BOOKMARK_FOLDER_ROW_TAG)).performClick()
        }
        val rest = left(LibrarySheet.Bookmarks)
        sheetNode(LibrarySheet.Bookmarks).performTouchInput {
            down(Offset(60.dp.toPx(), 500.dp.toPx()))
            // Sideways first, by more than it takes for a drag, then up.
            repeat(4) { moveBy(Offset(8.dp.toPx(), 0f)) }
            repeat(STEPS) { moveBy(Offset(0f, -300.dp.toPx() / STEPS)) }
            up()
        }
        compose.waitForIdle()
        assertEquals(rest, left(LibrarySheet.Bookmarks), 1f)
        compose.onNodeWithText("Saved 10").assertDoesNotExist()
    }

    @Test
    fun aWindowStillGoesUpAndDown() {
        show(LibrarySheet.History, side = UrlPillSide.Right)
        sheetNode().performTouchInput { dragFrom(header, 220f) }
        assertDismissed()
        dismissals = 0
        sheet = LibrarySheet.History
        compose.waitForIdle()
        sheetNode().performTouchInput { dragFrom(header, -220f) }
        assertDismissed()
    }

    @Test
    fun aSheetAtTheBottomDoesNotGoSideways() {
        show(LibrarySheet.History)
        val rest = left()
        sheetNode().performTouchInput { sideways(header, 200f) }
        assertStaysOpen(rest)
    }

    @Test
    fun aTapBesideAWindowClosesIt() {
        show(LibrarySheet.History, side = UrlPillSide.Left)
        compose.onNodeWithTag(LIBRARY_SCRIM_TAG).performTouchInput { click(Offset(width - 5f, 20f)) }
        assertDismissed()
    }

    @Test
    fun aWindowFoldedUnderTheFingerIsBackInItsPlace() {
        show(LibrarySheet.History, side = UrlPillSide.Right)
        sheetNode().performTouchInput {
            down(header)
            repeat(STEPS) { moveBy(Offset(100.dp.toPx() / STEPS, 0f)) }
        }
        side = null
        compose.waitForIdle()
        val rest = left()
        compose.onRoot().performTouchInput { up() }
        assertStaysOpen(rest)
        side = UrlPillSide.Right
        compose.waitForIdle()
        assertTrue(left() > rest)
    }

    @Test
    fun foldedOnItsWayOutAWindowStillGoesAndTheNextOneOpensInPlace() {
        show(LibrarySheet.History, side = UrlPillSide.Right)
        compose.mainClock.autoAdvance = false
        sheetNode().performTouchInput { sideways(header, 200f) }
        side = null
        compose.mainClock.autoAdvance = true
        assertDismissed()
        side = UrlPillSide.Left
        sheet = LibrarySheet.History
        compose.waitForIdle()
        assertEquals(12f * compose.density.density, left(), 1f)
    }

    private companion object {
        const val STEPS = 20
        const val FOLDERS = 12
        const val FLING_STEPS = 5
    }
}
