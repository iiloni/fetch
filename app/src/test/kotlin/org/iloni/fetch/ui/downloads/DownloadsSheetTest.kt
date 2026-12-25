package org.iloni.fetch.ui.downloads

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import org.iloni.fetch.core.data.downloads.DownloadStatus
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.DownloadRequest
import org.iloni.fetch.downloads.DownloadItem
import org.iloni.fetch.downloads.RenameResult
import org.iloni.fetch.ui.library.LibraryPeriod
import org.iloni.fetch.ui.library.groupByPeriod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZoneOffset

@RunWith(AndroidJUnit4::class)
class DownloadsSheetTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val running = DownloadItem(3, "slides.pdf", "application/pdf", DownloadStatus.Running, 4_000_000, 1_000_000)
    private val completed = DownloadItem(2, "photo.jpg", "image/jpeg", DownloadStatus.Completed, 2_000_000)
    private val failed = DownloadItem(1, "archive.zip", "application/zip", DownloadStatus.Failed, -1)

    private val opened = mutableListOf<DownloadItem>()
    private val cancelled = mutableListOf<DownloadItem>()
    private val shared = mutableListOf<List<String>>()
    private val deleted = mutableListOf<List<String>>()
    private val renamed = mutableListOf<Pair<String, String>>()

    /** What deleting and renaming come to. */
    private var kept = emptySet<Long>()
    private var deleting: CompletableDeferred<Unit>? = null
    private var renaming: RenameResult = RenameResult.Renamed("")
    private var items by mutableStateOf<List<DownloadItem>?>(null)

    private fun show(
        items: List<DownloadItem>?,
        direction: LayoutDirection = LayoutDirection.Ltr,
        reducedMotion: Boolean = false,
    ) {
        this.items = items
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                FetchTheme(reducedMotion = reducedMotion) {
                    DownloadsSheetContent(
                        items = this.items,
                        actions =
                            DownloadActions(
                                onOpen = { opened += it },
                                onCancel = { cancelled += it },
                                onShare = { files -> shared += files.map { it.fileName } },
                                onDelete = { gone ->
                                    deleted += gone.map { it.fileName }
                                    deleting?.await()
                                    this.items = this.items?.filter { it !in gone || it.id in kept }
                                    kept
                                },
                                onRename = { item, typed ->
                                    renamed += item.fileName to typed
                                    renaming
                                },
                            ),
                        zone = ZoneOffset.UTC,
                        clock = { NOW },
                    )
                }
            }
        }
    }

    private fun row(name: String) = compose.onNode(hasText(name) and hasTestTag(DOWNLOAD_ROW_TAG))

    private fun left(name: String) = row(name).fetchSemanticsNode().positionInRoot.x

    /** Drags the row [name] by [dx] dp, slowly enough not to be a flick. */
    private fun drag(
        name: String,
        dx: Float,
        lift: Boolean = true,
    ) {
        row(name).performTouchInput {
            down(Offset(centerX, centerY))
            repeat(STEPS) { moveBy(Offset(dx.dp.toPx() / STEPS, 0f), delayMillis = 32) }
            if (lift) up()
        }
        compose.waitForIdle()
    }

    private fun tap(tag: String) = compose.onNodeWithTag(tag).performClick()

    private fun openMenu(name: String) = compose.onNodeWithContentDescription("More options for $name").performClick()

    @Test
    fun anEmptyListSaysWhereDownloadsWillAppear() {
        show(emptyList())

        compose.onNodeWithText("Downloads").assertIsDisplayed()
        compose.onNodeWithText("Files you download appear here").assertIsDisplayed()
    }

    @Test
    fun nothingShowsWhileTheListLoads() {
        show(null)

        compose.onNodeWithText("Files you download appear here").assertDoesNotExist()
        compose.onAllNodesWithTag(DOWNLOAD_ROW_TAG).assertCountEquals(0)
    }

    @Test
    fun eachDownloadShowsItsNameSizeAndStatus() {
        show(listOf(running, completed, failed))

        compose.onAllNodesWithTag(DOWNLOAD_ROW_TAG).assertCountEquals(3)
        compose.onNodeWithText("slides.pdf").assertIsDisplayed()
        compose.onNodeWithText("1.0 MB of 4.0 MB · Downloading").assertIsDisplayed()
        compose.onNodeWithText("2.0 MB · Done").assertIsDisplayed()
        compose.onNodeWithText("Failed").assertIsDisplayed()
        compose.onNodeWithText("PDF").assertIsDisplayed()
    }

    @Test
    fun aPrivateDownloadIsMarked() {
        show(listOf(completed.copy(id = -1, isPrivate = true)))

        compose.onNodeWithText("Private").assertIsDisplayed()
    }

    @Test
    fun tappingAFinishedDownloadOpensIt() {
        show(listOf(running, completed))

        compose.onNodeWithText("photo.jpg").performClick()
        compose.onNodeWithText("slides.pdf").performClick()

        assertEquals(listOf(completed), opened)
    }

    @Test
    fun anUnfinishedDownloadCanBeCancelled() {
        show(listOf(running))

        compose
            .onNodeWithContentDescription("Cancel downloading slides.pdf")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        assertEquals(listOf(running), cancelled)
        assertTrue(deleted.isEmpty())
    }

    @Test
    fun oneThatCameToNothingLeavesTheListWithoutAsking() {
        show(listOf(completed, failed))

        compose.onNodeWithContentDescription("Remove archive.zip from the list").performClick()

        assertEquals(listOf(listOf("archive.zip")), deleted)
        compose.onNodeWithTag(DOWNLOAD_DELETE_DIALOG_TAG).assertDoesNotExist()
        assertTrue(opened.isEmpty())
    }

    // Groups

    @Test
    fun downloadsAreGroupedByHowLongAgoTheyWere() {
        val ages = listOf(-1L, 0, 1, 2, 6, 7, 29, 30, 400)
        val rows =
            ages.mapIndexed { index, days ->
                completed.copy(
                    id = index.toLong(),
                    createdAtEpochMs =
                        NOW - days * DAY,
                )
            }

        val groups = groupByPeriod(rows, LibraryPeriod.entries, NOW, ZoneOffset.UTC) { it.createdAtEpochMs }

        assertEquals(
            listOf(
                LibraryPeriod.Today to listOf(-1L, 0L),
                LibraryPeriod.Yesterday to listOf(1L),
                LibraryPeriod.Last7Days to listOf(2L, 6L),
                LibraryPeriod.Last30Days to listOf(7L, 29L),
                LibraryPeriod.Earlier to listOf(30L, 400L),
            ),
            groups.map { (period, of) -> period to of.map { (NOW - it.createdAtEpochMs) / DAY } },
        )
    }

    @Test
    fun onlyPeriodsWithDownloadsAreNamed() {
        show(listOf(completed.copy(createdAtEpochMs = NOW), failed.copy(createdAtEpochMs = NOW - 3 * DAY)))

        compose.onNodeWithText("Today").assertIsDisplayed()
        compose.onNodeWithText("Last 7 days").assertIsDisplayed()
        compose.onNodeWithText("Yesterday").assertDoesNotExist()
        compose.onNodeWithText("Earlier").assertDoesNotExist()
    }

    // The row's menu

    @Test
    fun aFilesMenuSharesRenamesAndDeletesIt() {
        show(listOf(completed, failed))

        openMenu("photo.jpg")
        tap(DOWNLOAD_SHARE_TAG)
        assertEquals(listOf(listOf("photo.jpg")), shared)

        openMenu("photo.jpg")
        tap(DOWNLOAD_RENAME_TAG)
        compose.onNodeWithTag(DOWNLOAD_RENAME_DIALOG_TAG).assertExists()
        compose.onNodeWithText("Cancel").performClick()

        openMenu("photo.jpg")
        tap(DOWNLOAD_DELETE_TAG)
        compose.onNodeWithText("Delete photo.jpg?").assertIsDisplayed()
        assertTrue("not before the user says so", deleted.isEmpty())
        tap(DOWNLOAD_DELETE_CONFIRM_TAG)
        assertEquals(listOf(listOf("photo.jpg")), deleted)
        row("photo.jpg").assertDoesNotExist()
    }

    @Test
    fun oneAndroidSavedCannotBeRenamed() {
        show(listOf(completed.copy(systemDownloadId = 7)))

        openMenu("photo.jpg")

        compose.onNodeWithTag(DOWNLOAD_SHARE_TAG).assertExists()
        compose.onNodeWithTag(DOWNLOAD_DELETE_TAG).assertExists()
        compose.onNodeWithTag(DOWNLOAD_RENAME_TAG).assertDoesNotExist()
    }

    @Test
    fun assistiveTechnologyIsOfferedWhatSwipesAndHoldsDo() {
        show(listOf(running, completed, failed))

        fun actions(name: String) =
            row(name)
                .fetchSemanticsNode()
                .config
                .getOrElse(SemanticsActions.CustomActions) { emptyList() }
        assertEquals(listOf("Share", "Rename", "Delete"), actions("photo.jpg").map { it.label })
        assertEquals(listOf("Remove from the list"), actions("archive.zip").map { it.label })
        assertTrue(actions("slides.pdf").isEmpty())

        compose.runOnIdle { actions("photo.jpg").first().action() }
        assertEquals(listOf(listOf("photo.jpg")), shared)
        row("archive.zip").performSemanticsAction(SemanticsActions.OnLongClick)
        compose.onNodeWithText("1 selected").assertIsDisplayed()
        row("archive.zip").assertIsOn()
        row("photo.jpg").assertIsOff()
    }

    // Swiping

    @Test
    fun aRowSwipedToTheEndIsSharedAndComesBack() {
        show(listOf(completed))
        val rest = left("photo.jpg")

        drag("photo.jpg", 60f, lift = false)
        assertEquals("it follows the finger", 60f, (left("photo.jpg") - rest) / compose.density.density, 20f)
        row("photo.jpg").performTouchInput { up() }
        compose.waitForIdle()
        assertEquals("short of the threshold, nothing", rest, left("photo.jpg"), 1f)
        assertTrue(shared.isEmpty())

        drag("photo.jpg", 160f)
        assertEquals(listOf(listOf("photo.jpg")), shared)
        assertEquals(rest, left("photo.jpg"), 1f)
        assertTrue(deleted.isEmpty() && opened.isEmpty())
    }

    @Test
    fun aRowSwipedToTheStartIsOnlyDeletedOnceTheUserSaysSo() {
        show(listOf(completed, failed))
        val rest = left("photo.jpg")

        drag("photo.jpg", -160f)
        compose.onNodeWithText("Delete photo.jpg?").assertIsDisplayed()
        assertTrue("out of the way meanwhile", left("photo.jpg") < rest - 100)
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        assertEquals("it is back", rest, left("photo.jpg"), 1f)
        assertTrue(deleted.isEmpty())

        drag("photo.jpg", -160f)
        tap(DOWNLOAD_DELETE_CONFIRM_TAG)
        assertEquals(listOf(listOf("photo.jpg")), deleted)
        row("photo.jpg").assertDoesNotExist()

        drag("archive.zip", -160f)
        assertEquals("nothing to ask about", listOf("archive.zip"), deleted.last())
    }

    @Test
    fun aRowThatCouldNotBeDeletedComesBack() {
        show(listOf(completed))
        val rest = left("photo.jpg")
        kept = setOf(completed.id)

        drag("photo.jpg", -160f)
        tap(DOWNLOAD_DELETE_CONFIRM_TAG)
        compose.waitForIdle()

        assertEquals(1, deleted.size)
        assertEquals(rest, left("photo.jpg"), 1f)
    }

    @Test
    fun rowsSwipedAwayWhileOthersAreDeletedKeepTheirPlaces() {
        val another = completed.copy(id = 4, fileName = "notes.txt")
        show(listOf(another, completed))
        val rest = left("photo.jpg")
        kept = setOf(another.id, completed.id)
        deleting = CompletableDeferred()
        for (name in listOf("notes.txt", "photo.jpg")) {
            drag(name, -160f)
            tap(DOWNLOAD_DELETE_CONFIRM_TAG)
            compose.waitForIdle()
        }

        deleting?.complete(Unit)
        compose.waitForIdle()

        assertEquals(2, deleted.size)
        for (name in listOf("notes.txt", "photo.jpg")) assertEquals("$name is back", rest, left(name), 1f)
    }

    @Test
    fun rowsDoNotMoveToASideWithNothingToDo() {
        show(listOf(running, failed))

        for ((name, dx) in listOf("slides.pdf" to 160f, "slides.pdf" to -160f, "archive.zip" to 160f)) {
            val rest = left(name)
            drag(name, dx, lift = false)
            assertEquals("$name by $dx", rest, left(name), 0f)
            row(name).performTouchInput { up() }
        }

        assertTrue(shared.isEmpty() && deleted.isEmpty() && cancelled.isEmpty())
    }

    @Test
    fun aSlowDragToASideWithNothingToDoIsNoHoldOrTap() {
        show(listOf(completed, failed))

        row("archive.zip").performTouchInput {
            down(center)
            moveBy(Offset(60.dp.toPx(), 0f))
            repeat(50) { move(delayMillis = 32) }
            up()
        }
        compose.onNodeWithText("1 selected").assertDoesNotExist()

        tap(DOWNLOAD_SELECT_TAG)
        drag("photo.jpg", 60f)
        compose.onNodeWithText("0 selected").assertIsDisplayed()
    }

    @Test
    fun aSwipeTheSystemTakesDoesNothing() {
        show(listOf(completed))
        val rest = left("photo.jpg")

        for (dx in listOf(160f, -160f)) {
            drag("photo.jpg", dx, lift = false)
            row("photo.jpg").performTouchInput { cancel() }
            compose.waitForIdle()
            assertEquals(rest, left("photo.jpg"), 1f)
        }

        assertTrue(shared.isEmpty())
        compose.onNodeWithTag(DOWNLOAD_DELETE_DIALOG_TAG).assertDoesNotExist()
    }

    @Test
    fun swipesFollowTheReadingDirection() {
        show(listOf(completed), direction = LayoutDirection.Rtl)

        drag("photo.jpg", -160f)
        assertEquals(listOf(listOf("photo.jpg")), shared)
        drag("photo.jpg", 160f)
        compose.onNodeWithText("Delete photo.jpg?").assertIsDisplayed()
    }

    @Test
    fun withReducedMotionASwipedRowIsBackAtOnce() {
        show(listOf(completed), reducedMotion = true)
        val rest = left("photo.jpg")
        compose.mainClock.autoAdvance = false

        row("photo.jpg").performTouchInput {
            down(center)
            repeat(STEPS) { moveBy(Offset(160.dp.toPx() / STEPS, 0f)) }
            up()
        }
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()

        assertEquals(1, shared.size)
        assertEquals(rest, left("photo.jpg"), 0f)
    }

    @Test
    fun aRowBeingSwipedMayChangeOrGo() {
        show(listOf(completed, failed))
        val rest = left("photo.jpg")

        // As when another finger starts selecting.
        drag("photo.jpg", 160f, lift = false)
        compose.onNodeWithTag(DOWNLOAD_SELECT_TAG).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(rest, left("photo.jpg"), 1f)
        row("photo.jpg").performTouchInput { up() }
        compose.waitForIdle()
        assertTrue("it is no swipe any more", shared.isEmpty())
        tap(DOWNLOAD_SELECT_END_TAG)

        drag("photo.jpg", 160f, lift = false)
        items = listOf(failed)
        compose.waitForIdle()
        row("photo.jpg").assertDoesNotExist()
        assertTrue(shared.isEmpty())
    }

    // Selecting

    @Test
    fun holdingARowSelectsItAndTapsSelectMore() {
        show(listOf(running, completed, failed))

        row("photo.jpg").performTouchInput { longClick() }
        compose.onNodeWithText("1 selected").assertIsDisplayed()
        row("archive.zip").performClick()
        row("slides.pdf").performClick()
        compose.onNodeWithText("2 selected").assertIsDisplayed()
        assertTrue("a tap opens nothing meanwhile", opened.isEmpty())

        // The one without a file is left out.
        tap(DOWNLOAD_BULK_SHARE_TAG)
        assertEquals(listOf(listOf("photo.jpg")), shared)
        compose.onNodeWithText("Downloads").assertIsDisplayed()
        compose.onNodeWithTag(DOWNLOAD_BULK_BAR_TAG).assertDoesNotExist()
    }

    @Test
    fun aSecondTapOnTheBarAsItLeavesDoesNothing() {
        show(listOf(completed, failed))
        row("photo.jpg").performTouchInput { longClick() }
        compose.waitForIdle()
        val share =
            compose
                .onNodeWithTag(DOWNLOAD_BULK_SHARE_TAG)
                .fetchSemanticsNode()
                .boundsInRoot.center
        compose.mainClock.autoAdvance = false

        repeat(2) {
            compose.onRoot().performTouchInput { click(share) }
            compose.mainClock.advanceTimeByFrame()
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()

        assertEquals(listOf(listOf("photo.jpg")), shared)
    }

    @Test
    fun allCanBeSelectedAndDeletedTogether() {
        val another = completed.copy(id = 4, fileName = "notes.txt")
        show(listOf(another, running, completed, failed))

        tap(DOWNLOAD_SELECT_TAG)
        compose.onNodeWithTag(DOWNLOAD_BULK_DELETE_TAG).assertIsNotEnabled()
        compose.onNodeWithTag(DOWNLOAD_BULK_SHARE_TAG).assertIsNotEnabled()
        tap(DOWNLOAD_SELECT_ALL_TAG)
        compose.onNodeWithText("3 selected").assertIsDisplayed()

        tap(DOWNLOAD_BULK_DELETE_TAG)
        compose.onNodeWithText("Delete 2 files?").assertIsDisplayed()
        compose.onNodeWithText("1 download without a file", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("3 selected").assertIsDisplayed()

        tap(DOWNLOAD_BULK_DELETE_TAG)
        tap(DOWNLOAD_DELETE_CONFIRM_TAG)
        assertEquals(listOf(listOf("notes.txt", "photo.jpg", "archive.zip")), deleted)
        compose.onNodeWithText("Downloads").assertIsDisplayed()
        row("slides.pdf").assertIsDisplayed()
    }

    @Test
    fun theSelectionKeepsUpWithTheList() {
        show(listOf(running, completed))
        tap(DOWNLOAD_SELECT_TAG)
        tap(DOWNLOAD_SELECT_ALL_TAG)
        compose.onNodeWithText("1 selected").assertIsDisplayed()

        // One finishes, and is there to be chosen.
        val done = running.copy(status = DownloadStatus.Completed)
        items = listOf(done, completed)
        row("slides.pdf").performClick()
        compose.onNodeWithText("2 selected").assertIsDisplayed()

        items = listOf(done)
        compose.onNodeWithText("1 selected").assertIsDisplayed()
        items = listOf(running.copy(id = 9))
        compose.waitForIdle()
        compose.onNodeWithText("Downloads").assertIsDisplayed()
    }

    @Test
    fun backEndsTheSelectionFirst() {
        show(listOf(completed))
        row("photo.jpg").performTouchInput { longClick() }

        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()

        compose.onNodeWithText("Downloads").assertIsDisplayed()
        row("photo.jpg").performClick()
        assertEquals(listOf(completed), opened)
    }

    // The dialogs

    @Test
    fun aDialogClosesOnceItsDownloadHasGone() {
        show(listOf(completed, failed))

        for (tag in listOf(
            DOWNLOAD_DELETE_TAG to DOWNLOAD_DELETE_DIALOG_TAG,
            DOWNLOAD_RENAME_TAG to DOWNLOAD_RENAME_DIALOG_TAG,
        )) {
            openMenu("photo.jpg")
            tap(tag.first)
            compose.onNodeWithTag(tag.second).assertExists()
            items = listOf(failed)
            compose.waitForIdle()
            compose.onNodeWithTag(tag.second).assertDoesNotExist()
            items = listOf(completed, failed)
            compose.waitForIdle()
            compose.onNodeWithTag(tag.second).assertDoesNotExist()
        }
        assertTrue(deleted.isEmpty())
    }

    private fun rename(typed: String) {
        openMenu("photo.jpg")
        tap(DOWNLOAD_RENAME_TAG)
        compose.onNodeWithTag(DOWNLOAD_NAME_TAG).performTextReplacement(typed)
    }

    @Test
    fun aNewNameStartsWithoutTheExtensionInTheWay() {
        show(listOf(completed))
        openMenu("photo.jpg")
        tap(DOWNLOAD_RENAME_TAG)

        compose.onNodeWithTag(DOWNLOAD_NAME_TAG).assertTextContains("photo.jpg").performTextInput("cat")
        compose.onNodeWithTag(DOWNLOAD_NAME_TAG).assertTextContains("cat.jpg")
        tap(DOWNLOAD_RENAME_CONFIRM_TAG)

        assertEquals(listOf("photo.jpg" to "cat.jpg"), renamed)
        compose.onNodeWithTag(DOWNLOAD_RENAME_DIALOG_TAG).assertDoesNotExist()
    }

    @Test
    fun theDialogSaysWhatIsMadeOfANameAndRefusesNone() {
        show(listOf(completed))
        rename("a/b")
        compose.onNodeWithText("The file will be called a_b.jpg").assertExists()

        compose.onNodeWithTag(DOWNLOAD_NAME_TAG).performTextReplacement("  ")
        compose.onNodeWithTag(DOWNLOAD_RENAME_CONFIRM_TAG).assertIsNotEnabled()

        compose.onNodeWithTag(DOWNLOAD_NAME_TAG).performTextReplacement("photo")
        tap(DOWNLOAD_RENAME_CONFIRM_TAG)
        assertTrue("it has that name", renamed.isEmpty())
        compose.onNodeWithTag(DOWNLOAD_RENAME_DIALOG_TAG).assertDoesNotExist()
    }

    @Test
    fun aTakenNameKeepsTheDialogOpenForAnother() {
        show(listOf(completed))
        renaming = RenameResult.NameTaken
        rename("cat")
        tap(DOWNLOAD_RENAME_CONFIRM_TAG)
        compose.onNodeWithText("Another file has this name").assertExists()

        renaming = RenameResult.Renamed("dog.jpg")
        compose.onNodeWithTag(DOWNLOAD_NAME_TAG).performTextReplacement("dog")
        compose.onNodeWithText("Another file has this name").assertDoesNotExist()
        tap(DOWNLOAD_RENAME_CONFIRM_TAG)

        assertEquals(listOf("cat", "dog"), renamed.map { it.second })
        compose.onNodeWithTag(DOWNLOAD_RENAME_DIALOG_TAG).assertDoesNotExist()
    }

    @Test
    fun theConfirmationNamesTheFileAndItsSite() {
        var answer = ""
        compose.setContent {
            FetchTheme {
                DownloadConfirmDialog(
                    request =
                        DownloadRequest(
                            url = "https://www.example.com/files/a.pdf",
                            fileName = "a.pdf",
                            mimeType = "application/pdf",
                            contentLength = 2_000_000,
                            isPrivate = true,
                        ),
                    onDownload = { answer = "download" },
                    onCancel = { answer = "cancel" },
                )
            }
        }

        compose.onNodeWithText("Download file?").assertIsDisplayed()
        compose.onNodeWithText("a.pdf").assertIsDisplayed()
        compose.onNodeWithText("From example.com · 2.0 MB").assertIsDisplayed()
        compose.onNodeWithText("This tab is private", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Download").performClick()
        assertEquals("download", answer)
        compose.onNodeWithTag(DOWNLOAD_CONFIRM_TAG).assertExists()
    }

    private fun showConfirmation(request: DownloadRequest) {
        compose.setContent { FetchTheme { DownloadConfirmDialog(request = request, onDownload = {}, onCancel = {}) } }
    }

    @Test
    fun aBlobDownloadNamesTheSiteThatMadeIt() {
        val url = "blob:https://www.sheets.example/0b1c-2d3e"
        showConfirmation(DownloadRequest(url, "export.csv", "text/csv", pageUrl = "https://other.example/"))

        compose.onNodeWithText("From sheets.example").assertIsDisplayed()
        compose.onNodeWithText("blob", substring = true).assertDoesNotExist()
    }

    @Test
    fun aDataDownloadNamesThePagesSite() {
        val url = "data:image/png;base64," + "iVBOR".repeat(1_000)
        showConfirmation(DownloadRequest(url, "chart.png", "image/png", 3_000, pageUrl = "https://charts.example/a"))

        compose.onNodeWithText("From charts.example · 3.0 kB").assertIsDisplayed()
        compose.onNodeWithText("iVBOR", substring = true).assertDoesNotExist()
    }

    @Test
    fun aDownloadFromNowhereInParticularIsFromThisPage() {
        showConfirmation(DownloadRequest("data:text/plain,hi", "note.txt", "text/plain", pageUrl = "about:blank"))

        compose.onNodeWithText("From this page").assertIsDisplayed()
    }

    @Test
    fun aDownloadOfUnknownSizeShowsWhatHasArrived() {
        show(listOf(running.copy(totalBytes = -1)))

        compose.onNodeWithText("1.0 MB · Downloading").assertIsDisplayed()
    }

    private companion object {
        /** Noon of a day. */
        const val DAY = 86_400_000L
        const val NOW = 20_000 * DAY + DAY / 2
        const val STEPS = 16
    }
}
