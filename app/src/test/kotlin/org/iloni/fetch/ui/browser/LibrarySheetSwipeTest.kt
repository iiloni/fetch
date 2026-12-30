package org.iloni.fetch.ui.browser

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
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
import kotlinx.coroutines.runBlocking
import org.iloni.fetch.core.data.bookmarks.Bookmark
import org.iloni.fetch.core.data.bookmarks.BookmarkFolder
import org.iloni.fetch.core.data.downloads.DownloadStatus
import org.iloni.fetch.core.data.history.HistoryEntry
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.downloads.InMemoryDownloadRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.testing.testDownloadManager
import org.iloni.fetch.ui.downloads.DOWNLOAD_ROW_TAG
import org.iloni.fetch.ui.library.BOOKMARK_FOLDER_ROW_TAG
import org.iloni.fetch.ui.library.BOOKMARK_LIST_TAG
import org.iloni.fetch.ui.library.BOOKMARK_PATH_TAG
import org.iloni.fetch.ui.library.FakeBookmarkRepository
import org.iloni.fetch.ui.library.FakeHistoryRepository
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.HISTORY_LIST_TAG
import org.iloni.fetch.ui.library.fakeLibrary
import org.iloni.fetch.ui.sites.ActiveSite
import org.iloni.fetch.ui.window.PARK_HANDLE_TAG
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    private val downloadRecords = InMemoryDownloadRepository()
    private val downloads = testDownloadManager(scope, repository = downloadRecords)
    private val history = FakeHistoryRepository()
    private val bookmarks = FakeBookmarkRepository()
    private var sheet by mutableStateOf<LibrarySheet?>(null)
    private var side by mutableStateOf<UrlPillSide?>(null)
    private var parked by mutableStateOf(false)
    private var handleShown by mutableStateOf(true)
    private val parks = mutableListOf<Boolean>()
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
                        side = this@LibrarySheetSwipeTest.side ?: UrlPillSide.Right,
                        floats = this@LibrarySheetSwipeTest.side != null,
                        barRoom = BAR_ROOM,
                        parked = parked,
                        onPark = {
                            parks += it
                            parked = it
                        },
                        handleShown = handleShown,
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
            LibrarySheet.Translate to TRANSLATE_SHEET_TAG,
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

    private val handle get() = compose.onNodeWithTag(PARK_HANDLE_TAG)

    private fun assertParked(label: String = "History, parked") {
        compose.waitForIdle()
        handle.assertIsDisplayed().assertContentDescriptionEquals(label)
        assertEquals("the window is still there, not closed", 0, dismissals)
        assertTrue(parked)
        compose.onNodeWithTag(LIBRARY_SCRIM_TAG).assertDoesNotExist()
    }

    /** Pushes the window at the right out by its header. */
    private fun park(shown: LibrarySheet = LibrarySheet.History) {
        sheetNode(shown).performTouchInput { sideways(header, 200f) }
        compose.waitForIdle()
    }

    @Test
    fun aWindowPushedOutOverItsSideIsParkedAndPulledBack() {
        show(LibrarySheet.History, side = UrlPillSide.Right)
        val rest = left()
        park()
        assertParked()
        assertEquals("one tick, at the threshold", listOf(HapticFeedbackType.GestureThresholdActivate), played)
        sheetNode().assertDoesNotExist()
        val bounds = handle.fetchSemanticsNode().boundsInRoot
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        assertEquals("at the edge", root.right, bounds.right, 1f)
        assertTrue("a handle, not a strip: $bounds", bounds.height < root.height / 4)

        handle.performTouchInput { sideways(center, -200f) }
        assertStaysOpen(rest)
        assertEquals(listOf(true, false), parks)
    }

    @Test
    fun theHandleStaysOnTheWindowsEdgeAsItIsPulled() {
        for (side in UrlPillSide.entries) {
            if (sheet == null) show(LibrarySheet.History, side = side)
            this.side = side
            parked = true
            compose.waitForIdle()
            val inward = if (side == UrlPillSide.Right) -1 else 1
            assertJoined(side)
            handle.performTouchInput { down(center) }
            repeat(4) {
                handle.performTouchInput { moveBy(Offset(inward * 40.dp.toPx(), 0f)) }
                compose.waitForIdle()
                assertJoined(side)
            }
            compose.onRoot().performTouchInput { up() }
            compose.waitForIdle()
        }
    }

    /** That there is no gap between the handle and the window. */
    private fun assertJoined(side: UrlPillSide) {
        val window = compose.onNodeWithTag(HISTORY_SHEET_TAG, useUnmergedTree = true).fetchSemanticsNode()
        val tab = handle.fetchSemanticsNode()
        if (side == UrlPillSide.Right) {
            assertEquals(window.positionInRoot.x, tab.positionInRoot.x + tab.size.width, 1.5f)
        } else {
            assertEquals(window.positionInRoot.x + window.size.width, tab.positionInRoot.x, 1.5f)
        }
    }

    @Test
    fun onTheLeftItIsParkedAtTheLeft() {
        show(LibrarySheet.Site, side = UrlPillSide.Left)
        val rest = left(LibrarySheet.Site)
        sheetNode(LibrarySheet.Site).performTouchInput { sideways(Offset(200.dp.toPx(), 36.dp.toPx()), -200f) }
        assertParked("Site settings, parked")
        assertEquals(0f, handle.fetchSemanticsNode().positionInRoot.x, 1f)
        handle.performTouchInput { sideways(center, 200f) }
        compose.waitForIdle()
        assertEquals(rest, left(LibrarySheet.Site), 1f)
        assertEquals(listOf(true, false), parks)
    }

    @Test
    fun aFlickOrATapIsEnough() {
        show(LibrarySheet.History, side = UrlPillSide.Right)
        val rest = left()
        sheetNode().performTouchInput { sideways(header, 100f, fling = true) }
        assertParked()
        handle.performTouchInput { sideways(center, -100f, fling = true) }
        assertStaysOpen(rest)
        park()
        handle.performClick()
        assertStaysOpen(rest)
        assertEquals(listOf(true, false, true, false), parks)
    }

    @Test
    fun aShortPullLeavesAParkedWindowParked() {
        show(LibrarySheet.History, side = UrlPillSide.Right)
        park()
        handle.performTouchInput { sideways(center, -50f) }
        assertParked()
        assertEquals(listOf(true), parks)
    }

    @Test
    fun aParkedWindowIsAsItWasLeft() {
        show(LibrarySheet.History, entries = 60, side = UrlPillSide.Right)
        list().performScrollToIndex(40)
        park()
        handle.performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Entry 40").assertIsDisplayed()
    }

    @Test
    fun aParkedWindowIsStillSwipedAway() {
        show(LibrarySheet.History, side = UrlPillSide.Right)
        park()
        handle.performTouchInput { dragFrom(center, -220f) }
        compose.waitForIdle()
        handle.assertDoesNotExist()
        assertEquals(1, dismissals)
        parked = false
        sheet = LibrarySheet.History
        compose.waitForIdle()
        sheetNode().assertIsDisplayed()
    }

    @Test
    fun theHandleStepsAsideAndComesBack() {
        show(LibrarySheet.History, side = UrlPillSide.Right)
        park()
        handleShown = false
        compose.waitForIdle()
        handle.assertDoesNotExist()
        handleShown = true
        assertParked()
    }

    @Test
    fun assistiveTechnologyParksItPullsItOutAndClosesIt() {
        fun SemanticsNodeInteraction.act(label: String) {
            val action =
                fetchSemanticsNode().config[SemanticsActions.CustomActions].single { it.label == label }
            compose.runOnIdle { action.action() }
            compose.waitForIdle()
        }
        show(LibrarySheet.History, side = UrlPillSide.Right)
        compose.onNodeWithText("History").act("Park at the edge")
        assertParked()
        handle.act("Close")
        assertEquals(1, dismissals)
        handle.assertDoesNotExist()
    }

    @Test
    fun aSheetAtTheBottomOffersNoParking() {
        show(LibrarySheet.History)
        assertFalse(SemanticsActions.CustomActions in compose.onNodeWithText("History").fetchSemanticsNode().config)
    }

    @Test
    fun withReducedMotionAParkedWindowIsBackAtOnce() {
        show(LibrarySheet.History, reducedMotion = true, side = UrlPillSide.Right)
        val rest = left()
        park()
        compose.mainClock.autoAdvance = false
        // As from the menu, or by a tap on the handle.
        compose.runOnUiThread {
            parked = false
            Snapshot.sendApplyNotifications()
        }
        // Long before a spring would be there.
        repeat(8) { compose.mainClock.advanceTimeByFrame() }
        val window = compose.onNodeWithTag(HISTORY_SHEET_TAG, useUnmergedTree = true)
        assertEquals(rest, window.fetchSemanticsNode().positionInRoot.x, 1f)
    }

    @Test
    fun aWindowStandsBetweenTheStatusBarAndTheBar() {
        show(LibrarySheet.History, side = UrlPillSide.Right)
        val window = sheetNode().fetchSemanticsNode().boundsInRoot
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        with(compose.density) {
            assertEquals(12.dp.toPx(), window.top, 1f)
            assertEquals(root.bottom - BAR_ROOM.toPx(), window.bottom, 1f)
        }
    }

    @Test
    fun aWindowDoesNotGoTowardThePageNorFromAShortPush() {
        show(LibrarySheet.History, side = UrlPillSide.Right)
        val rest = left()
        sheetNode().performTouchInput { sideways(Offset(250.dp.toPx(), 36.dp.toPx()), -200f) }
        assertStaysOpen(rest)
        sheetNode().performTouchInput { sideways(header, 40f) }
        assertStaysOpen(rest)
        assertTrue(parks.isEmpty())
    }

    @Test
    fun aSwipeOnARowNeverMovesTheWindow() {
        show(LibrarySheet.History, entries = 20, side = UrlPillSide.Right)
        val rest = left()
        for (row in 0..4) {
            compose.onNodeWithText("Entry $row").performTouchInput { sideways(center, 220f) }
            assertStaysOpen(rest)
        }
    }

    private fun showDownloads(side: UrlPillSide?) {
        runBlocking {
            repeat(30) {
                val status = if (it % 2 == 0) DownloadStatus.Completed else DownloadStatus.Running
                // Left to Android, so that this run does not take it for one it has lost.
                downloadRecords.add("https://example.com/", "file$it.pdf", "application/pdf", 1, it + 1L, null, status)
            }
        }
        show(LibrarySheet.Downloads, side = side)
    }

    private fun download(number: Int) = compose.onNode(hasText("file$number.pdf") and hasTestTag(DOWNLOAD_ROW_TAG))

    @Test
    fun aSwipeOnADownloadIsTheRowsAndNeverTheWindows() {
        showDownloads(UrlPillSide.Right)
        val rest = left(LibrarySheet.Downloads)
        // One that can be swiped, and one that is still arriving.
        for (row in listOf(28, 29)) {
            for (dx in listOf(220f, 60f)) {
                download(row).performTouchInput { sideways(center, dx) }
                compose.waitForIdle()
                assertEquals(rest, left(LibrarySheet.Downloads), 1f)
            }
        }
        download(28).performTouchInput { sideways(center, -220f) }
        compose.onNodeWithText("Delete file28.pdf?").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        assertEquals(rest, left(LibrarySheet.Downloads), 1f)
        assertTrue(parks.isEmpty())
        assertEquals(0, dismissals)
    }

    @Test
    fun aSwipeUpOrDownFromADownloadIsStillTheSheets() {
        for (side in listOf(null, UrlPillSide.Right)) {
            if (side == null) showDownloads(null) else this.side = side
            dismissals = 0
            sheet = LibrarySheet.Downloads
            compose.waitForIdle()
            // At its top the list has nothing to scroll that way.
            download(28).performTouchInput { dragFrom(center, 220f) }
            assertDismissed(LibrarySheet.Downloads)
        }
    }

    @Test
    fun backEndsSelectingDownloadsUnlessTheyAreParked() {
        showDownloads(UrlPillSide.Right)
        download(28).performTouchInput { longClick() }
        compose.onNodeWithText("1 selected").assertIsDisplayed()
        parked = true
        compose.waitForIdle()
        assertFalse("Back is the page's", compose.activity.onBackPressedDispatcher.hasEnabledCallbacks())
        parked = false
        compose.waitForIdle()
        compose.onNodeWithText("1 selected").assertIsDisplayed()

        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()

        compose.onNodeWithText("1 selected").assertDoesNotExist()
        sheetNode(LibrarySheet.Downloads).assertIsDisplayed()
    }

    @Test
    fun aWindowIsPushedFromAnywhereAroundItsRows() {
        show(LibrarySheet.History, entries = 2, side = UrlPillSide.Right)
        // The day's heading, and the empty room under the rows.
        for (from in listOf<TouchInjectionScope.() -> Offset>({ Offset(60.dp.toPx(), 12.dp.toPx()) }, { center })) {
            list().performTouchInput { sideways(from(), 200f) }
            assertParked()
            handle.performClick()
            compose.waitForIdle()
        }
        // An empty list has nothing but background.
        history.state.value = emptyList()
        compose.waitForIdle()
        sheetNode().performTouchInput { sideways(center, 200f) }
        assertParked()
    }

    @Test
    fun anEmptyWindowGoesUpAndDownFromItsBackground() {
        show(LibrarySheet.History, side = UrlPillSide.Right)
        sheetNode().performTouchInput { dragFrom(center, 220f) }
        assertDismissed()
        dismissals = 0
        sheet = LibrarySheet.History
        compose.waitForIdle()
        sheetNode().performTouchInput { dragFrom(center, -220f) }
        assertDismissed()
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
    fun aParkedWindowStaysParkedAcrossAFold() {
        show(LibrarySheet.History, side = UrlPillSide.Right)
        park()
        side = null
        assertParked()
        handle.performTouchInput { sideways(center, -200f) }
        compose.waitForIdle()
        sheetNode().assertIsDisplayed()
        assertEquals(8f * compose.density.density, left(), 1f)
    }

    private companion object {
        const val STEPS = 20
        val BAR_ROOM = 80.dp
        const val FOLDERS = 12
        const val FLING_STEPS = 5
    }
}
