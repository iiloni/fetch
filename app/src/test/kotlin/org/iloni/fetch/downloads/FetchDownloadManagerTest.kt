package org.iloni.fetch.downloads

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.data.downloads.DownloadStatus
import org.iloni.fetch.core.engine.DownloadRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FetchDownloadManagerTest {
    private val system = FakeSystemDownloadManager()
    private val repository = InMemoryDownloadRepository(clock = { 1_000L })
    private val errors = mutableListOf<String>()

    private val pdf =
        DownloadRequest(
            url = "https://example.com/files/q4",
            fileName = "../Q4: report",
            mimeType = "application/pdf",
            contentLength = 4_096,
            requestHeaders = mapOf("User-Agent" to "UA", "Referer" to "https://example.com/"),
        )

    private fun TestScope.manager() =
        FetchDownloadManager(
            system = system,
            repository = repository,
            scope = this,
            io = StandardTestDispatcher(testScheduler),
            types = TestFileTypes,
            clock = { 2_000L },
            onError = { message, _ -> errors += message },
        )

    @Test
    fun aRequestWaitsForTheUser() =
        runTest {
            val manager = manager()

            manager.request(pdf)
            advanceUntilIdle()

            val pending = manager.pending.value!!
            assertEquals(pdf.url, pending.url)
            assertEquals("the user confirms the name that will be saved", "Q4_ report.pdf", pending.fileName)
            assertTrue(system.enqueued.isEmpty())
        }

    @Test
    fun confirmingHandsASanitizedRequestToTheSystemAndRecordsIt() =
        runTest {
            val manager = manager()
            val notices = mutableListOf<DownloadNotice>()
            val collector = launch(UnconfinedTestDispatcher(testScheduler)) { manager.notices.toList(notices) }

            manager.request(pdf)
            manager.confirm(manager.pending.value!!)
            advanceUntilIdle()

            assertNull(manager.pending.value)
            val spec = system.enqueued.single()
            assertEquals("https://example.com/files/q4", spec.url)
            assertEquals("Q4_ report.pdf", spec.fileName)
            assertEquals("application/pdf", spec.mimeType)
            assertEquals(pdf.requestHeaders, spec.headers)
            val record = repository.records.value.single()
            assertEquals("Q4_ report.pdf", record.fileName)
            assertEquals(100L, record.systemDownloadId)
            assertEquals(4_096L, record.totalBytes)
            assertEquals(DownloadStatus.Pending, record.status)
            assertEquals(listOf<DownloadNotice>(DownloadNotice.Started("Q4_ report.pdf")), notices)
            collector.cancel()
        }

    @Test
    fun decliningDropsTheRequest() =
        runTest {
            val manager = manager()
            val other = pdf.copy(url = "https://example.com/other")

            manager.request(pdf)
            manager.request(other)
            manager.decline(manager.pending.value!!)
            advanceUntilIdle()

            assertEquals(other.url, manager.pending.value?.url)
            assertTrue(system.enqueued.isEmpty())
        }

    @Test
    fun aPageCannotPileUpRequests() =
        runTest {
            val manager = manager()

            repeat(10) { manager.request(pdf.copy(url = "https://example.com/$it")) }
            manager.request(pdf.copy(url = "https://example.com/0"))
            var asked = 0
            while (manager.pending.value != null) {
                manager.decline(manager.pending.value!!)
                asked++
            }

            assertEquals(FetchDownloadManager.MAX_WAITING, asked)
        }

    @Test
    fun aDownloadThePageAlreadyConfirmedStartsAtOnce() =
        runTest {
            val manager = manager()

            manager.request(pdf.copy(skipConfirmation = true))
            advanceUntilIdle()

            assertNull(manager.pending.value)
            assertEquals(1, system.enqueued.size)
        }

    @Test
    fun aDownloadTheSystemCannotFetchIsRefusedWithANotice() =
        runTest {
            val manager = manager()
            val notices = mutableListOf<DownloadNotice>()
            val collector = launch(UnconfinedTestDispatcher(testScheduler)) { manager.notices.toList(notices) }
            val blob = DownloadRequest("blob:https://example.com/1-2", "export.csv", "text/csv")

            manager.request(blob)
            advanceUntilIdle()

            assertNull("nothing to confirm that cannot be saved", manager.pending.value)
            assertTrue(system.enqueued.isEmpty())
            assertTrue(repository.records.value.isEmpty())
            assertEquals(listOf<DownloadNotice>(DownloadNotice.Unsupported("export.csv")), notices)
            collector.cancel()
        }

    @Test
    fun aRefusalFromTheSystemIsReportedAndNotRecorded() =
        runTest {
            val manager = manager()
            val notices = mutableListOf<DownloadNotice>()
            val collector = launch(UnconfinedTestDispatcher(testScheduler)) { manager.notices.toList(notices) }
            system.refuse = IllegalStateException("no external storage")

            manager.request(pdf.copy(skipConfirmation = true))
            advanceUntilIdle()

            assertTrue(repository.records.value.isEmpty())
            assertEquals(listOf<DownloadNotice>(DownloadNotice.Failed("Q4_ report.pdf")), notices)
            assertEquals(1, errors.size)
            collector.cancel()
        }

    @Test
    fun aPrivateDownloadIsKeptInMemoryOnlyAndForgottenWithPrivateBrowsing() =
        runTest {
            val manager = manager()

            manager.request(pdf.copy(isPrivate = true, skipConfirmation = true))
            advanceUntilIdle()

            assertTrue("nothing about it is written", repository.records.value.isEmpty())
            val item = manager.items.first().single()
            assertTrue(item.isPrivate)
            assertTrue(item.id < 0)
            assertEquals(2_000L, item.createdAtEpochMs)

            manager.forgetPrivate()
            assertTrue(manager.items.first().isEmpty())
            assertEquals("the system keeps the file", 1, system.enqueued.size)
            assertTrue(system.removed.isEmpty())
        }

    @Test
    fun refreshingFollowsTheSystem() =
        runTest {
            val manager = manager()
            manager.request(pdf.copy(skipConfirmation = true))
            manager.request(pdf.copy(url = "https://example.com/b", isPrivate = true, skipConfirmation = true))
            advanceUntilIdle()
            system.states[100] = SystemDownloadInfo(SystemDownloadState.Running, bytesSoFar = 1_024, totalBytes = 8_192)
            system.states[101] = SystemDownloadInfo(SystemDownloadState.Failed)

            manager.refresh()
            advanceUntilIdle()

            val items = manager.items.first()
            val regular = items.first { !it.isPrivate }
            assertEquals(DownloadStatus.Running, regular.status)
            assertEquals(1_024L, regular.bytesSoFar)
            assertEquals(8_192L, regular.totalBytes)
            assertEquals(DownloadStatus.Failed, items.first { it.isPrivate }.status)

            system.states[100] =
                SystemDownloadInfo(SystemDownloadState.Successful, 8_192, 8_192, "file:///storage/Download/Q4.pdf")
            manager.refresh()
            advanceUntilIdle()
            val record = repository.records.value.single()
            assertEquals(DownloadStatus.Completed, record.status)
            assertEquals("file:///storage/Download/Q4.pdf", record.destinationUri)

            val queries = system.queries
            manager.refresh()
            assertEquals("finished downloads are not asked about again", queries, system.queries)
        }

    @Test
    fun aDownloadTheSystemForgotWasCancelled() =
        runTest {
            val manager = manager()
            manager.request(pdf.copy(skipConfirmation = true))
            advanceUntilIdle()
            system.states.clear()

            manager.refresh()
            advanceUntilIdle()

            assertEquals(
                DownloadStatus.Cancelled,
                repository.records.value
                    .single()
                    .status,
            )
        }

    @Test
    fun cancellingStopsTheSystemDownloadAndKeepsTheEntry() =
        runTest {
            val manager = manager()
            manager.request(pdf.copy(skipConfirmation = true))
            advanceUntilIdle()

            manager.cancel(manager.items.first().single())
            advanceUntilIdle()

            assertEquals(listOf(100L), system.removed)
            assertEquals(
                DownloadStatus.Cancelled,
                repository.records.value
                    .single()
                    .status,
            )
        }

    @Test
    fun cancellingADownloadThatJustFinishedKeepsItsFile() =
        runTest {
            val manager = manager()
            manager.request(pdf.copy(skipConfirmation = true))
            advanceUntilIdle()
            val shown = manager.items.first().single()
            system.states[100] = SystemDownloadInfo(SystemDownloadState.Successful, 4_096, 4_096)

            manager.cancel(shown)
            advanceUntilIdle()

            assertTrue(system.removed.isEmpty())
            assertEquals(
                DownloadStatus.Completed,
                repository.records.value
                    .single()
                    .status,
            )
        }

    @Test
    fun removingAFinishedDownloadForgetsItButKeepsTheFile() =
        runTest {
            val manager = manager()
            manager.request(pdf.copy(skipConfirmation = true))
            advanceUntilIdle()
            system.states[100] = SystemDownloadInfo(SystemDownloadState.Successful, 4_096, 4_096)
            manager.refresh()
            advanceUntilIdle()

            manager.remove(manager.items.first().single())
            advanceUntilIdle()

            assertTrue(repository.records.value.isEmpty())
            assertTrue("removing a finished download from the system would delete it", system.removed.isEmpty())
        }

    @Test
    fun removingAnUnfinishedDownloadCancelsIt() =
        runTest {
            val manager = manager()
            manager.request(pdf.copy(skipConfirmation = true))
            advanceUntilIdle()

            manager.remove(manager.items.first().single())
            advanceUntilIdle()

            assertEquals(listOf(100L), system.removed)
            assertTrue(repository.records.value.isEmpty())
        }

    @Test
    fun aFinishedFileOpensThroughTheSystemsAddress() =
        runTest {
            val manager = manager()
            manager.request(pdf.copy(skipConfirmation = true))
            advanceUntilIdle()
            val running = manager.items.first().single()
            assertNull("only a finished file opens", manager.openIntent(running))

            system.states[100] = SystemDownloadInfo(SystemDownloadState.Successful, 4_096, 4_096)
            manager.refresh()
            advanceUntilIdle()
            val intent = manager.openIntent(manager.items.first().single())!!

            assertEquals(Intent.ACTION_VIEW, intent.action)
            assertEquals("content://downloads/all_downloads/100", intent.dataString)
            assertEquals("application/pdf", intent.type)
            assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        }
}
