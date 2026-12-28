package org.iloni.fetch.downloads

import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.iloni.fetch.core.data.downloads.DownloadStatus
import org.iloni.fetch.core.engine.DownloadRequest
import org.iloni.fetch.core.engine.downloadRequestOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.Executors

@RunWith(AndroidJUnit4::class)
class FetchDownloadManagerTest {
    private val storage = FakeDownloadStorage()
    private val system = FakeSystemDownloadManager()
    private val repository = InMemoryDownloadRepository(clock = { 1_000L })
    private val errors = mutableListOf<String>()
    private val notices = mutableListOf<DownloadNotice>()

    private val body = TestBody(CONTENT)
    private val pdf =
        DownloadRequest(
            url = "https://example.com/files/q4",
            fileName = "../Q4: report",
            mimeType = "application/pdf",
            contentLength = CONTENT.length.toLong(),
            pageUrl = "https://example.com/",
            body = body,
        )

    private val record get() = repository.records.value.single()
    private val file get() = storage.files.values.single()

    private fun TestScope.manager(scope: CoroutineScope = this) =
        FetchDownloadManager(
            storage = storage,
            system = system,
            repository = repository,
            scope = scope,
            io = StandardTestDispatcher(testScheduler),
            types = TestFileTypes,
            clock = { 2_000L },
            onError = { message, _ -> errors += message },
        ).also { manager ->
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { manager.notices.toList(notices) }
        }

    /**
     * Runs [block] with a manager whose copies run on a thread of their own, as they do in the
     * app, so a response can arrive bit by bit. What a test waits for, it waits for by name.
     */
    private fun whileArriving(block: suspend CoroutineScope.(FetchDownloadManager) -> Unit) =
        runBlocking {
            val threads = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
            val scope = CoroutineScope(coroutineContext + Job())
            try {
                val manager =
                    FetchDownloadManager(
                        storage = storage,
                        system = system,
                        repository = repository,
                        scope = scope,
                        io = threads.asCoroutineDispatcher(),
                        types = TestFileTypes,
                        clock = { 2_000L },
                        onError = { message, _ -> errors += message },
                    )
                withTimeout(TIMEOUT_MS) { block(manager) }
            } finally {
                scope.cancel()
                threads.shutdown()
            }
        }

    private suspend fun FetchDownloadManager.await(condition: (DownloadItem) -> Boolean): DownloadItem =
        items.first { list -> list.any(condition) }.first(condition)

    // Asking the user

    @Test
    fun aRequestWaitsForTheUser() =
        runTest {
            val manager = manager()

            manager.request(pdf)
            advanceUntilIdle()

            val pending = manager.pending.value!!
            assertEquals(pdf.url, pending.url)
            assertEquals("the user confirms the name that will be saved", "Q4_ report.pdf", pending.fileName)
            assertTrue(storage.files.isEmpty())
            assertFalse("still to be read", body.isClosed)
        }

    @Test
    fun decliningDropsTheRequestAndItsBody() =
        runTest {
            val manager = manager()
            val other = pdf.copy(url = "https://example.com/other", body = TestBody("other"))

            manager.request(pdf)
            manager.request(other)
            manager.decline(manager.pending.value!!)
            advanceUntilIdle()

            assertEquals(other.url, manager.pending.value?.url)
            assertTrue(body.isClosed)
            assertFalse((other.body as TestBody).isClosed)
            assertTrue(storage.files.isEmpty())
        }

    @Test
    fun aPageCannotPileUpRequestsAndTheRestAreClosed() =
        runTest {
            val manager = manager()
            val bodies = List(10) { TestBody("$it") }

            bodies.forEachIndexed { index, body ->
                manager.request(pdf.copy(url = "https://example.com/$index", body = body))
            }

            val expected = List(10) { it >= FetchDownloadManager.MAX_WAITING }
            assertEquals(expected, bodies.map { it.isClosed })
            repeat(FetchDownloadManager.MAX_WAITING) { manager.decline(manager.pending.value!!) }
            assertNull(manager.pending.value)
            assertTrue(bodies.all { it.isClosed })
        }

    @Test
    fun theSameAddressIsAskedAboutOnce() =
        runTest {
            val manager = manager()
            val again = TestBody(CONTENT)

            manager.request(pdf)
            manager.request(pdf.copy(body = again))

            assertTrue(again.isClosed)
            assertFalse("the first still waits", body.isClosed)
            manager.decline(manager.pending.value!!)
            assertNull(manager.pending.value)
        }

    @Test
    fun aDownloadThePageAlreadyConfirmedStartsAtOnce() =
        runTest {
            val manager = manager()

            manager.request(pdf.copy(skipConfirmation = true))
            assertNull(manager.pending.value)
            advanceUntilIdle()

            assertEquals(DownloadStatus.Completed, record.status)
        }

    @Test
    fun whoeverAskedHearsOnceItIsSettled() =
        runTest {
            val manager = manager()
            val settled = mutableListOf<String>()

            fun ask(
                name: String,
                request: DownloadRequest = pdf.copy(url = "https://example.com/$name", body = TestBody(name)),
            ) = manager.request(request) {
                settled += if (manager.isSaving.value) "$name started" else name
            }

            ask("declined")
            ask("confirmed")
            assertEquals("the user is still to answer", emptyList<String>(), settled)
            ask("declined")
            assertEquals("asked about already", listOf("declined"), settled)
            ask("nothing", pdf.copy(body = null))
            settled.clear()

            manager.decline(manager.pending.value!!)
            assertEquals(listOf("declined"), settled)
            manager.confirm(manager.pending.value!!)
            assertEquals(listOf("declined", "confirmed started"), settled)
            advanceUntilIdle()
            assertEquals("once", 2, settled.size)
        }

    @Test
    fun aResponseWithoutABodyFailsWithoutAsking() =
        runTest {
            val manager = manager()

            manager.request(pdf.copy(body = null))
            advanceUntilIdle()

            assertNull(manager.pending.value)
            assertTrue(repository.records.value.isEmpty())
            assertEquals(listOf<DownloadNotice>(DownloadNotice.Failed("Q4_ report.pdf")), notices)
        }

    @Test
    fun whatStillWaitsWhenTheManagerEndsIsClosed() =
        runTest {
            val scope = CoroutineScope(coroutineContext + Job())
            val manager = manager(scope)
            manager.request(pdf)
            advanceUntilIdle()

            scope.cancel()
            advanceUntilIdle()

            assertTrue(body.isClosed)
        }

    // Saving

    @Test
    fun aConfirmedDownloadIsSavedFromTheEnginesOwnResponse() {
        val data = "data:application/pdf;base64," + "QUJD".repeat(1_000)
        val addresses =
            mapOf(
                "https://example.com/account/statement?id=7" to "https://example.com/account/statement?id=7",
                "http://example.com/a" to "http://example.com/a",
                "blob:https://example.com/1-2" to "blob:https://example.com/1-2",
                // The address is the whole file: the list keeps only its type.
                data to "data:application/pdf",
            )
        for ((url, kept) in addresses) {
            storage.files.clear()
            repository.records.value = emptyList()
            notices.clear()
            val body = TestBody(CONTENT)
            runTest {
                val manager = manager()

                manager.request(pdf.copy(url = url, body = body))
                manager.confirm(manager.pending.value!!)
                advanceUntilIdle()

                assertNull(manager.pending.value)
                assertEquals(url, "Q4_ report.pdf", file.name)
                assertEquals(CONTENT, file.bytes.toString())
                assertFalse("other apps may see it", file.isPending)
                assertTrue(body.isClosed)
                assertEquals(kept, record.url)
                assertEquals(DownloadStatus.Completed, record.status)
                assertEquals(
                    storage.files.keys
                        .single()
                        .toString(),
                    record.destinationUri,
                )
                assertNull(record.systemDownloadId)
                assertEquals(listOf("Q4_ report.pdf", "Q4_ report.pdf"), notices.map { it.fileName })
                assertTrue(notices.first() is DownloadNotice.Started)
                assertEquals(record.destinationUri, (notices.last() as DownloadNotice.Completed).item.destinationUri)
                assertTrue(errors.isEmpty())
            }
        }
    }

    @Test
    fun progressIsReportedAsTheResponseArrives() =
        whileArriving { manager ->
            val body = ArrivingBody()
            assertFalse(manager.isSaving.value)
            manager.request(pdf.copy(contentLength = 10, body = body, skipConfirmation = true))
            assertTrue("before Fetch can leave the screen", manager.isSaving.value)

            body.send("1234")
            val started = manager.await { it.bytesSoFar == 4L }
            assertEquals(DownloadStatus.Running, started.status)
            assertEquals(10L, started.totalBytes)
            assertTrue("no other app sees half a file", file.isPending)

            body.send("56789")
            manager.await { it.bytesSoFar == 9L }
            body.send("0")
            body.end()
            val done = manager.await { it.status == DownloadStatus.Completed }

            assertEquals(10L, done.totalBytes)
            assertFalse(file.isPending)
            manager.isSaving.first { !it }
            assertEquals("the system was never asked", 0, system.queries)
        }

    @Test
    fun aLengthTheSiteDidNotGiveOrGotWrongIsUnknownUntilTheEnd() =
        whileArriving { manager ->
            for (length in listOf(DownloadRequest.UNKNOWN_LENGTH, 2L)) {
                val body = ArrivingBody()
                manager.request(pdf.copy(contentLength = length, body = body, skipConfirmation = true))

                body.send("12345")
                assertEquals(-1L, manager.await { it.bytesSoFar == 5L }.totalBytes)
                body.end()
                val done = manager.await { it.status == DownloadStatus.Completed }

                assertEquals(5L, done.totalBytes)
                manager.delete(listOf(done))
                manager.items.first { it.isEmpty() }
            }
        }

    @Test
    fun aFileThatCannotBeMadeIsReportedAndNotListed() =
        runTest {
            val manager = manager()
            storage.refuseToCreate = IllegalStateException("no external storage")

            manager.request(pdf.copy(skipConfirmation = true))
            advanceUntilIdle()

            assertTrue(repository.records.value.isEmpty())
            assertEquals(listOf<DownloadNotice>(DownloadNotice.Failed("Q4_ report.pdf")), notices)
            assertEquals(1, errors.size)
            assertTrue(body.isClosed)
        }

    @Test
    fun aFileSavedUnderAnotherNameIsListedByIt() =
        runTest {
            val manager = manager()
            storage.publishedName = "Q4_ report (1).pdf"

            manager.request(pdf.copy(skipConfirmation = true))
            manager.request(pdf.copy(isPrivate = true, body = TestBody(CONTENT), skipConfirmation = true))
            advanceUntilIdle()

            assertEquals(List(2) { "Q4_ report (1).pdf" }, manager.items.first().map { it.fileName })
            assertEquals(
                List(2) { "Q4_ report (1).pdf" },
                notices.filterIsInstance<DownloadNotice.Completed>().map { it.fileName },
            )
        }

    @Test
    fun aFullDiskOrAFileThatCannotBePublishedFailsAndLeavesNothing() {
        val breakages =
            listOf<() -> Unit>(
                { storage.capacity = 3 },
                {
                    storage.capacity = Int.MAX_VALUE
                    storage.refuseToPublish = IOException("gone")
                },
            )
        for (breakIt in breakages) {
            breakIt()
            repository.records.value = emptyList()
            notices.clear()
            val body = TestBody(CONTENT)
            runTest {
                val manager = manager()

                manager.request(pdf.copy(body = body, skipConfirmation = true))
                advanceUntilIdle()

                assertEquals(DownloadStatus.Failed, record.status)
                assertNull(record.destinationUri)
                assertTrue(storage.files.isEmpty())
                assertTrue(body.isClosed)
                assertEquals(DownloadNotice.Failed("Q4_ report.pdf"), notices.last())
            }
        }
    }

    @Test
    fun aResponseThatBreaksOffFailsAndLeavesNothing() =
        whileArriving { manager ->
            val body = ArrivingBody()
            manager.request(pdf.copy(body = body, skipConfirmation = true))
            body.send("half")
            manager.await { it.bytesSoFar == 4L }

            body.breakOff()
            manager.await { it.status == DownloadStatus.Failed }

            assertTrue(storage.files.isEmpty())
            assertNull(record.destinationUri)
        }

    @Test
    fun aResponseThatEndsShortOfItsLengthFailsAndLeavesNothing() {
        for (isPrivate in listOf(false, true)) {
            runTest {
                val manager = manager()
                notices.clear()
                errors.clear()
                val body = TestBody(CONTENT)
                val announced = CONTENT.length + 1L

                manager.request(
                    pdf.copy(contentLength = announced, isPrivate = isPrivate, body = body, skipConfirmation = true),
                )
                advanceUntilIdle()

                val item = manager.items.first().first { it.isPrivate == isPrivate }
                assertEquals("private: $isPrivate", DownloadStatus.Failed, item.status)
                assertEquals("what the site announced, not what came", announced, item.totalBytes)
                assertNull(item.destinationUri)
                assertNull(manager.openIntent(item))
                assertTrue("the piece is deleted", storage.files.isEmpty())
                assertTrue(notices.last() is DownloadNotice.Failed)
                assertTrue(notices.none { it is DownloadNotice.Completed })
                assertTrue(body.isClosed)
                assertEquals(1, errors.size)
            }
        }
    }

    @Test
    fun aResponseThatIsNotShortOfItsLengthIsWhole() {
        val size = CONTENT.length.toLong()
        for (announced in listOf(size, size - 1, 0L, DownloadRequest.UNKNOWN_LENGTH)) {
            for (isPrivate in listOf(false, true)) {
                storage.files.clear()
                runTest {
                    val manager = manager()
                    val body = TestBody(CONTENT)

                    manager.request(
                        pdf.copy(
                            contentLength = announced,
                            isPrivate = isPrivate,
                            body = body,
                            skipConfirmation = true,
                        ),
                    )
                    advanceUntilIdle()

                    val item = manager.items.first().first { it.isPrivate == isPrivate }
                    assertEquals("announced: $announced", DownloadStatus.Completed, item.status)
                    assertEquals(size, item.totalBytes)
                    assertEquals(CONTENT, file.bytes.toString())
                    assertFalse(file.isPending)
                    assertTrue(errors.isEmpty())
                }
            }
        }
    }

    @Test
    fun anEncodedResponseIsWholeThoughItsLengthIsNotTheFiles() =
        runTest {
            val manager = manager()
            val headers =
                mapOf(
                    "Content-Encoding" to "gzip",
                    "Content-Length" to "${CONTENT.length + 20}",
                    "Content-Type" to "text/csv",
                )

            manager.request(downloadRequestOf(pdf.url, headers, null, false, skipConfirmation = true, body = body))
            advanceUntilIdle()

            assertEquals(DownloadStatus.Completed, record.status)
            assertEquals(CONTENT, file.bytes.toString())
        }

    // Stopping

    @Test
    fun cancellingMidwayStopsAtOnceThoughTheEngineStillWaitsForBytes() =
        whileArriving { manager ->
            val body = ArrivingBody()
            manager.request(pdf.copy(body = body, skipConfirmation = true))
            body.send("half")
            val item = manager.await { it.bytesSoFar == 4L }

            // Nothing more arrives, and closing the body does not end the read.
            manager.cancel(item)
            manager.await { it.status == DownloadStatus.Cancelled }

            assertTrue(body.isClosed)
            assertTrue(storage.files.isEmpty())
            assertNull(record.destinationUri)
            assertTrue("cancelling is no error", errors.isEmpty())
            body.end()
        }

    @Test
    fun anUnfinishedDownloadIsNotDeletedNorOneThatHasFinishedSinceTheUserLooked() =
        whileArriving { manager ->
            val body = ArrivingBody()
            manager.request(pdf.copy(contentLength = 4, body = body, skipConfirmation = true))
            body.send("half")
            val running = manager.await { it.bytesSoFar == 4L }
            assertEquals(1, manager.delete(listOf(running)).kept.size)

            body.end()
            manager.await { it.status == DownloadStatus.Completed }

            // They were asked about neither.
            assertEquals(1, manager.delete(listOf(running)).kept.size)
            assertEquals(1, manager.delete(listOf(running.copy(status = DownloadStatus.Failed))).kept.size)
            assertEquals("half", file.bytes.toString())
            assertEquals(DownloadStatus.Completed, record.status)
        }

    @Test
    fun cancellingADownloadThatJustFinishedKeepsItsFile() =
        whileArriving { manager ->
            val body = ArrivingBody()
            manager.request(pdf.copy(contentLength = 3, body = body, skipConfirmation = true))
            body.send("all")
            val shown = manager.await { it.bytesSoFar == 3L }
            body.end()
            manager.await { it.status == DownloadStatus.Completed }

            manager.cancel(shown)

            assertEquals("all", file.bytes.toString())
            assertEquals(DownloadStatus.Completed, record.status)
        }

    // Deleting

    /** Downloads [names], and has another file in the folder that is none of them. */
    private suspend fun TestScope.saved(
        manager: FetchDownloadManager,
        vararg names: String,
        isPrivate: Boolean = false,
    ): List<DownloadItem> {
        names.forEach { name ->
            manager.request(
                pdf.copy(fileName = name, body = TestBody(CONTENT), isPrivate = isPrivate, skipConfirmation = true),
            )
            advanceUntilIdle()
        }
        return names.map { name -> manager.items.first().single { it.fileName == name } }
    }

    private val savedNames get() =
        storage.files.values
            .map { it.name }
            .sorted()

    @Test
    fun deletingADownloadDeletesItsFileAndNoOther() =
        runTest {
            storage.add("a.pdf", "another app's", isPending = false)
            val manager = manager()
            val deleted = mutableListOf<DownloadItem>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { manager.deleted.toList(deleted) }
            for (isPrivate in listOf(false, true)) {
                val (a, _) = saved(manager, "a.pdf", "b.pdf", isPrivate = isPrivate)

                assertEquals(DeletionResult(), manager.delete(listOf(a)))

                assertEquals(listOf("b.pdf"), manager.items.first().map { it.fileName })
                assertNull(storage.files[Uri.parse(a.destinationUri)])
                assertEquals(listOf("a.pdf", "b.pdf"), savedNames)
                assertEquals(a.id, deleted.last().id)
                manager.delete(manager.items.first())
            }
        }

    @Test
    fun anEntryWithoutAFileOnlyGoesItself() =
        runTest {
            seed(DownloadStatus.Failed)
            seed(DownloadStatus.Cancelled)
            val manager = manager()
            advanceUntilIdle()
            saved(manager, "a.pdf")

            val result = manager.delete(manager.items.first().filter { !it.hasFile })

            assertEquals(DeletionResult(), result)
            assertEquals(listOf("a.pdf"), manager.items.first().map { it.fileName })
            assertEquals(listOf("a.pdf"), savedNames)
        }

    @Test
    fun aFileAlreadyGoneIsSaidToBeAndItsEntryGoes() =
        runTest {
            val manager = manager()
            val (a, b) = saved(manager, "a.pdf", "b.pdf")
            storage.files.remove(Uri.parse(a.destinationUri))

            val result = manager.delete(listOf(a, b))

            assertEquals(listOf(a.id), result.missing.map { it.id })
            assertTrue(result.kept.isEmpty())
            assertTrue(manager.items.first().isEmpty())
        }

    @Test
    fun aFileThatCannotBeDeletedKeepsItsEntry() =
        runTest {
            val manager = manager()
            val items = saved(manager, "a.pdf", "b.pdf")
            storage.refuseToDelete = SecurityException("not Fetch's")

            val result = manager.delete(items)

            assertEquals(items.map { it.id }, result.kept.map { it.id })
            assertEquals(2, manager.items.first().size)
            assertEquals(2, errors.size)
            assertEquals(listOf("a.pdf", "b.pdf"), savedNames)
        }

    @Test
    fun anEntryThatCannotBeTakenOffTheListIsSaidToStay() =
        runTest {
            val manager = manager()
            val items = saved(manager, "a.pdf")
            repository.refuseToDelete = IOException("No space left on device")

            val result = manager.delete(items)

            assertEquals(DeletionResult(stillListed = items), result.copy(stillListed = items))
            assertEquals(items.map { it.id }, result.stillListed.map { it.id })
            assertTrue("its file is gone all the same", storage.files.isEmpty())
        }

    @Test
    fun deletingGoesOnThoughWhoeverAskedIsGone() =
        runTest {
            val manager = manager()
            val items = saved(manager, "a.pdf", "b.pdf")

            val asking = launch(UnconfinedTestDispatcher(testScheduler)) { manager.delete(items) }
            asking.cancel()
            advanceUntilIdle()

            assertTrue(storage.files.isEmpty())
            assertTrue(manager.items.first().isEmpty())
        }

    @Test
    fun deletingWhatHasLeftTheListDoesNothing() =
        runTest {
            val manager = manager()
            val items = saved(manager, "a.pdf", isPrivate = true)
            manager.forgetPrivate()

            assertEquals(DeletionResult(), manager.delete(items))

            assertEquals("the file stays, as all of private browsing's do", listOf("a.pdf"), savedNames)
        }

    // Renaming

    @Test
    fun renamingADownloadRenamesItsFileAndItsEntry() =
        runTest {
            val manager = manager()
            for (isPrivate in listOf(false, true)) {
                val (item) = saved(manager, "a.pdf", isPrivate = isPrivate)

                assertEquals(RenameResult.Renamed("Q4_ b.pdf"), manager.rename(item, " Q4: b"))

                val renamed = manager.items.first().single()
                assertEquals("Q4_ b.pdf", renamed.fileName)
                assertEquals("application/pdf", renamed.mimeType)
                assertEquals("the same file", item.destinationUri, renamed.destinationUri)
                assertEquals(listOf("Q4_ b.pdf"), savedNames)

                manager.rename(renamed, "c.txt")
                assertEquals(
                    "another type, as asked",
                    "text/plain",
                    manager.items
                        .first()
                        .single()
                        .mimeType,
                )
                assertEquals("nothing private is written down", if (isPrivate) 0 else 1, repository.records.value.size)
                manager.delete(manager.items.first())
            }
        }

    @Test
    fun aNameThatIsTakenGetsANumberOrIsRefused() =
        runTest {
            val manager = manager()
            val (item) = saved(manager, "a.pdf")

            storage.publishedName = "b (1).pdf"
            assertEquals(RenameResult.Renamed("b (1).pdf"), manager.rename(item, "b"))
            assertEquals("b (1).pdf", record.fileName)

            storage.refuseToRename = NameTakenException()
            assertEquals(RenameResult.NameTaken, manager.rename(item, "c"))
            assertEquals("b (1).pdf", record.fileName)
            assertTrue("that is no error", errors.isEmpty())
        }

    @Test
    fun aRenameThatCannotBeDoneChangesNothing() =
        runTest {
            val manager = manager()
            val (item) = saved(manager, "a.pdf")

            assertEquals("nothing to call it", RenameResult.Failed, manager.rename(item, " .. "))
            storage.refuseToRename = SecurityException("not Fetch's")
            assertEquals(RenameResult.Failed, manager.rename(item, "b"))
            storage.refuseToRename = null
            storage.files.clear()
            assertEquals(RenameResult.Missing, manager.rename(item, "b"))

            assertEquals("a.pdf", record.fileName)
        }

    // Sharing

    @Test
    fun onlyFilesThatAreThereAreShared() =
        runTest {
            seed(DownloadStatus.Failed)
            val manager = manager()
            advanceUntilIdle()
            val (a, b) = saved(manager, "a.pdf", "b.pdf")
            storage.files.remove(Uri.parse(a.destinationUri))

            val files = manager.files(manager.items.first())

            assertEquals(listOf(SharedFile(Uri.parse(b.destinationUri), "application/pdf")), files)
            storage.replaced += Uri.parse(b.destinationUri)
            assertTrue("another file at its address is not shared", manager.files(listOf(b)).isEmpty())
            assertNull("nor opened", manager.openIntent(b))
        }

    // Private browsing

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
            assertEquals(DownloadStatus.Completed, item.status)
            assertNotNull("it opens while private browsing lasts", manager.openIntent(item))

            manager.forgetPrivate()
            assertTrue(manager.items.first().isEmpty())
            assertEquals("the file is the user's", CONTENT, file.bytes.toString())
        }

    @Test
    fun endingPrivateBrowsingStopsWhatIsStillArriving() =
        whileArriving { manager ->
            val bodies = List(2) { ArrivingBody() }
            manager.request(pdf.copy(isPrivate = true, body = bodies[0], skipConfirmation = true))
            manager.request(
                pdf.copy(url = "https://example.com/b", contentLength = 4, body = bodies[1], skipConfirmation = true),
            )
            bodies.forEach { it.send("half") }
            val arriving = manager.items.first { list -> list.size == 2 && list.all { it.bytesSoFar == 4L } }
            val privateUri = Uri.parse(arriving.single { it.isPrivate }.destinationUri)
            val regularUri = Uri.parse(arriving.single { !it.isPrivate }.destinationUri)
            assertEquals("each has a file of its own", 2, storage.files.size)

            manager.forgetPrivate()
            bodies[1].end()
            manager.await { it.status == DownloadStatus.Completed }
            // No longer in the list, so only its file can tell when it is gone.
            while (storage.files.containsKey(privateUri)) delay(10)

            assertEquals(listOf(false), manager.items.first().map { it.isPrivate })
            assertEquals(listOf(true, true), bodies.map { it.isClosed })
            assertEquals("only the regular one is left", setOf(regularUri), storage.files.keys.toSet())
            assertFalse(file.isPending)
            assertEquals(1, repository.records.value.size)
            bodies[0].end()
        }

    @Test
    fun endingPrivateBrowsingDropsItsRequestsAndDownloadsNotYetBegun() =
        runTest {
            val manager = manager()
            val waiting = TestBody("waiting")
            val regular = TestBody("regular")
            manager.request(pdf.copy(url = "https://example.com/1", isPrivate = true, body = waiting))
            manager.request(pdf.copy(url = "https://example.com/2", body = regular))
            manager.request(pdf.copy(isPrivate = true, skipConfirmation = true))

            manager.forgetPrivate()
            advanceUntilIdle()

            assertTrue(waiting.isClosed)
            assertTrue(body.isClosed)
            assertFalse(regular.isClosed)
            assertEquals("https://example.com/2", manager.pending.value?.url)
            assertTrue(manager.items.first().isEmpty())
            assertTrue(storage.files.isEmpty())
        }

    // Opening

    @Test
    fun aFinishedFileOpensFromItsOwnAddressWhileItIsThere() =
        runTest {
            val manager = manager()
            manager.request(pdf.copy(skipConfirmation = true))
            advanceUntilIdle()
            val item = manager.items.first().single()
            assertNull("only a finished file opens", manager.openIntent(item.copy(status = DownloadStatus.Running)))

            val intent = manager.openIntent(item)!!

            assertEquals(Intent.ACTION_VIEW, intent.action)
            assertEquals(storage.files.keys.single(), intent.data)
            assertEquals("application/pdf", intent.type)
            assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)

            storage.files.clear()
            assertNull("the user deleted it", manager.openIntent(item))
        }

    // What the last run left

    @Test
    fun aDownloadTheLastRunDidNotFinishFailedAndItsPiecesGo() =
        runTest {
            val half = storage.add("half.pdf", "ha", isPending = true)
            storage.add("private.pdf", "never listed", isPending = true)
            seed(DownloadStatus.Running, destinationUri = half)
            seed(DownloadStatus.Pending)
            seed(DownloadStatus.Paused)
            val manager = manager()

            advanceUntilIdle()

            assertEquals(List(3) { DownloadStatus.Failed }, repository.records.value.map { it.status })
            assertTrue(repository.records.value.all { it.destinationUri == null })
            assertTrue(storage.files.isEmpty())
            assertTrue(manager.items.first().all { it.status.isFinished })
        }

    @Test
    fun aFileFinishedJustBeforeTheLastRunEndedIsDone() =
        runTest {
            val whole = storage.add("whole.pdf", CONTENT, isPending = false)
            seed(DownloadStatus.Running, destinationUri = whole)
            val manager = manager()

            advanceUntilIdle()

            assertEquals(DownloadStatus.Completed, record.status)
            assertEquals(CONTENT.length.toLong(), record.totalBytes)
            assertNotNull(manager.openIntent(manager.items.first().single()))
        }

    @Test
    fun aDownloadStartedWhileTidyingUpIsNotSweptAway() =
        runTest {
            storage.add("half.pdf", "ha", isPending = true)
            val manager = manager()

            manager.request(pdf.copy(skipConfirmation = true))
            advanceUntilIdle()

            assertEquals(CONTENT, file.bytes.toString())
            assertEquals(DownloadStatus.Completed, record.status)
        }

    // Downloads earlier versions left to Android's DownloadManager

    private suspend fun seed(
        status: DownloadStatus,
        systemId: Long? = null,
        destinationUri: Uri? = null,
    ) = repository.add(
        url = "https://example.com/old",
        fileName = "old.pdf",
        mimeType = "application/pdf",
        systemDownloadId = systemId,
        destinationUri = destinationUri?.toString(),
        status = status,
    )

    @Test
    fun refreshingFollowsTheSystem() =
        runTest {
            seed(DownloadStatus.Pending, systemId = 100)
            val manager = manager()
            advanceUntilIdle()
            assertEquals("not Fetch's to settle", DownloadStatus.Pending, record.status)

            system.states[100] = SystemDownloadInfo(SystemDownloadState.Running, bytesSoFar = 1_024, totalBytes = 8_192)
            assertTrue(manager.refresh())
            val item = manager.items.first().single()
            assertEquals(DownloadStatus.Running, item.status)
            assertEquals(1_024L, item.bytesSoFar)
            assertEquals(8_192L, item.totalBytes)

            system.states[100] =
                SystemDownloadInfo(SystemDownloadState.Successful, 8_192, 8_192, "file:///storage/Download/Q4.pdf")
            assertFalse(manager.refresh())
            assertEquals(DownloadStatus.Completed, record.status)
            assertEquals("file:///storage/Download/Q4.pdf", record.destinationUri)

            val queries = system.queries
            manager.refresh()
            assertEquals("finished downloads are not asked about again", queries, system.queries)
        }

    @Test
    fun theListAsksTheSystemOnlyWhileItHasSomethingToFinish() =
        runTest {
            seed(DownloadStatus.Running, systemId = 100)
            system.states[100] = SystemDownloadInfo(SystemDownloadState.Running)
            val manager = manager()
            val tracking = launch { manager.track(intervalMs = 1_000) }
            testScheduler.advanceTimeBy(2_500)
            assertEquals(3, system.queries)

            system.states[100] = SystemDownloadInfo(SystemDownloadState.Successful, 1, 1)
            advanceUntilIdle()

            assertTrue(tracking.isCompleted)
            assertEquals(4, system.queries)
        }

    @Test
    fun aDownloadTheSystemForgotWasCancelled() =
        runTest {
            seed(DownloadStatus.Running, systemId = 100)

            manager().refresh()

            assertEquals(DownloadStatus.Cancelled, record.status)
        }

    @Test
    fun cancellingASystemDownloadStopsItUnlessItJustFinished() =
        runTest {
            seed(DownloadStatus.Running, systemId = 100)
            seed(DownloadStatus.Running, systemId = 101)
            system.states[100] = SystemDownloadInfo(SystemDownloadState.Running)
            system.states[101] = SystemDownloadInfo(SystemDownloadState.Successful, 1, 1)
            val manager = manager()

            manager.items.first().forEach(manager::cancel)
            advanceUntilIdle()

            assertEquals("removing a finished one would delete its file", listOf(100L), system.removed)
            assertEquals(
                listOf(DownloadStatus.Cancelled, DownloadStatus.Completed),
                repository.records.value.map { it.status },
            )
        }

    @Test
    fun deletingASystemDownloadHasTheSystemDeleteItsFile() =
        runTest {
            val old = Uri.parse("file:///storage/Download/a.pdf")
            (100L..102L).forEach { seed(DownloadStatus.Completed, systemId = it, destinationUri = old) }
            system.states[100] = SystemDownloadInfo(SystemDownloadState.Successful, 1, 1)
            system.states[101] = SystemDownloadInfo(SystemDownloadState.Successful, 1, 1)
            // Its file is gone, and of the last the system knows nothing.
            system.withoutFile += 101
            val manager = manager()

            val result = manager.delete(manager.items.first())

            assertEquals(setOf(100L, 101L), system.removed.toSet())
            assertEquals(setOf(101L, 102L), result.missing.map { it.systemDownloadId }.toSet())
            assertTrue(repository.records.value.isEmpty())
        }

    @Test
    fun aSystemDownloadThatStaysKeepsItsEntryAndNoneCanBeRenamed() =
        runTest {
            seed(DownloadStatus.Completed, systemId = 100)
            system.states[100] = SystemDownloadInfo(SystemDownloadState.Successful, 1, 1)
            system.refusesToRemove = true
            val manager = manager()
            val item = manager.items.first().single()

            assertEquals(1, manager.delete(listOf(item)).kept.size)
            assertFalse(item.canBeRenamed)
            assertEquals(RenameResult.Failed, manager.rename(item, "b"))

            assertEquals("old.pdf", record.fileName)
        }

    @Test
    fun aSystemDownloadOpensThroughTheSystemsAddressOrItsOwn() =
        runTest {
            val saved = storage.add("old.pdf", CONTENT, isPending = false)
            seed(DownloadStatus.Completed, systemId = 100, destinationUri = Uri.parse("file:///storage/Download/a.pdf"))
            system.states[100] = SystemDownloadInfo(SystemDownloadState.Successful, 1, 1)
            val manager = manager()
            val item = manager.items.first().single()

            assertEquals("content://downloads/all_downloads/100", manager.openIntent(item)?.dataString)

            system.states.clear()
            assertNull("a file:// address cannot be shared", manager.openIntent(item))
            assertEquals(saved, manager.openIntent(item.copy(destinationUri = saved.toString()))?.data)
        }

    private companion object {
        const val CONTENT = "%PDF-1.7 the quarter in figures"

        /** Only ever reached by a test that fails. */
        const val TIMEOUT_MS = 20_000L
    }
}
