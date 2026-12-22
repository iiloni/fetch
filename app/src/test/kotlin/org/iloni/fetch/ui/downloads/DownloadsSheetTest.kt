package org.iloni.fetch.ui.downloads

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.core.data.downloads.DownloadStatus
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.DownloadRequest
import org.iloni.fetch.downloads.DownloadItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DownloadsSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private val running = DownloadItem(3, "slides.pdf", "application/pdf", DownloadStatus.Running, 4_000_000, 1_000_000)
    private val completed = DownloadItem(2, "photo.jpg", "image/jpeg", DownloadStatus.Completed, 2_000_000)
    private val failed = DownloadItem(1, "archive.zip", "application/zip", DownloadStatus.Failed, -1)

    private val opened = mutableListOf<DownloadItem>()
    private val cancelled = mutableListOf<DownloadItem>()
    private val removed = mutableListOf<DownloadItem>()

    private fun show(items: List<DownloadItem>?) {
        compose.setContent {
            FetchTheme {
                DownloadsSheetContent(
                    items = items,
                    onOpen = { opened += it },
                    onCancel = { cancelled += it },
                    onRemove = { removed += it },
                )
            }
        }
    }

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
        assertTrue(removed.isEmpty())
    }

    @Test
    fun aFinishedDownloadCanBeRemovedFromTheList() {
        show(listOf(completed, failed))

        compose.onNodeWithContentDescription("Remove archive.zip from the list").performClick()

        assertEquals(listOf(failed), removed)
        assertTrue(opened.isEmpty())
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
}
