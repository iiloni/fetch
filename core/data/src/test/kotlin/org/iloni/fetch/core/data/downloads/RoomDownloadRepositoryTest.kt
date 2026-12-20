package org.iloni.fetch.core.data.downloads

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.data.TestClock
import org.iloni.fetch.core.data.testDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RoomDownloadRepositoryTest {
    private val database = testDatabase()
    private val clock = TestClock()
    private val repository = RoomDownloadRepository(database.downloads(), clock)

    @After
    fun closeDatabase() {
        database.close()
    }

    @Test
    fun aNewDownloadIsPendingWithUnknownSize() =
        runTest {
            val id = repository.add("https://example.com/a.pdf", "a.pdf", "application/pdf")

            val record = repository.get(id)!!
            assertEquals(DownloadStatus.Pending, record.status)
            assertEquals(DownloadRepository.UNKNOWN_SIZE, record.totalBytes)
            assertNull(record.systemDownloadId)
            assertNull(record.destinationUri)
            assertEquals(1_000L, record.createdAtEpochMs)
        }

    @Test
    fun updatesFollowTheSystemDownload() =
        runTest {
            val id = repository.add("https://example.com/a.pdf", "a.pdf", "application/pdf")
            val record = repository.get(id)!!

            repository.update(
                record.copy(
                    systemDownloadId = 77L,
                    status = DownloadStatus.Completed,
                    totalBytes = 2_048L,
                    destinationUri = "content://downloads/77",
                ),
            )

            val found = repository.findBySystemId(77L)!!
            assertEquals(id, found.id)
            assertEquals(DownloadStatus.Completed, found.status)
            assertEquals(2_048L, found.totalBytes)
            assertEquals("content://downloads/77", found.destinationUri)
            assertNull(repository.findBySystemId(78L))
        }

    @Test
    fun theListIsNewestFirstAndClearingKeepsActiveDownloads() =
        runTest {
            repository.add("https://example.com/1", "1", "text/plain", status = DownloadStatus.Completed)
            clock.now = 2_000L
            repository.add("https://example.com/2", "2", "text/plain", status = DownloadStatus.Running)
            clock.now = 3_000L
            repository.add("https://example.com/3", "3", "text/plain", status = DownloadStatus.Failed)
            clock.now = 4_000L
            repository.add("https://example.com/4", "4", "text/plain", status = DownloadStatus.Paused)

            assertEquals(listOf("4", "3", "2", "1"), repository.downloads().first().map { it.fileName })

            repository.clearFinished()
            assertEquals(listOf("4", "2"), repository.downloads().first().map { it.fileName })

            repository.delete(
                repository
                    .downloads()
                    .first()
                    .first()
                    .id,
            )
            assertEquals(listOf("2"), repository.downloads().first().map { it.fileName })
        }

    @Test
    fun anUnknownStoredStatusReadsAsFailed() =
        runTest {
            val id =
                database.downloads().insert(
                    DownloadRecordEntity(
                        systemDownloadId = null,
                        url = "https://example.com/x",
                        fileName = "x",
                        mimeType = "text/plain",
                        destinationUri = null,
                        totalBytes = 1L,
                        status = "Quarantined",
                        createdAtEpochMs = 1L,
                    ),
                )

            assertEquals(DownloadStatus.Failed, repository.get(id)!!.status)
        }
}
