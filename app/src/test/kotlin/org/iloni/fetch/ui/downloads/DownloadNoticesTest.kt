package org.iloni.fetch.ui.downloads

import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.data.downloads.DownloadStatus
import org.iloni.fetch.downloads.DownloadItem
import org.iloni.fetch.downloads.DownloadNotice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DownloadNoticesTest {
    private val notices = DownloadNotices()

    private fun started(name: String) = DownloadNotice.Started(name)

    private fun completed(
        name: String,
        privateSession: Int? = null,
    ) = DownloadNotice.Completed(
        DownloadItem(
            id = 1,
            fileName = name,
            mimeType = "text/plain",
            status = DownloadStatus.Completed,
            totalBytes = 1,
        ),
        privateSession,
    )

    private fun TestScope.settle() {
        Snapshot.sendApplyNotifications()
        runCurrent()
    }

    private fun TestScope.pass(millis: Long) {
        advanceTimeBy(millis)
        settle()
    }

    private fun TestScope.start() {
        notices.setAble(true)
        backgroundScope.launch { notices.run(timeouts = null) }
        settle()
    }

    private fun TestScope.offer(notice: DownloadNotice) {
        assertTrue(notices.offer(notice))
        settle()
    }

    private val shown get() = notices.shown?.value

    @Test
    fun aBarThatCannotShowItLeavesItToAToast() {
        assertFalse(notices.offer(started("a")))
        assertNull(shown)
    }

    @Test
    fun aNoticeGoesByItself() =
        runTest {
            start()
            offer(completed("a"))
            assertEquals(completed("a"), shown)
            pass(ENDED_MS - 100)
            assertEquals(completed("a"), shown)
            pass(200)
            assertNull(shown)
        }

    @Test
    fun oneWaitsUntilTheLastCouldBeRead() =
        runTest {
            start()
            offer(started("a"))
            offer(completed("b"))
            assertEquals(started("a"), shown)
            pass(STARTED_LEAST_MS + 50)
            assertEquals(completed("b"), shown)
        }

    @Test
    fun aDownloadThatEndedIsNotToldToHaveStartedFirst() =
        runTest {
            start()
            offer(completed("a"))
            offer(started("b"))
            offer(completed("b"))
            pass(ENDED_LEAST_MS + 50)
            assertEquals(completed("b"), shown)
            pass(ENDED_MS + 50)
            assertNull(shown)
        }

    @Test
    fun dismissedItMakesWayAtOnce() =
        runTest {
            start()
            offer(started("a"))
            offer(completed("b"))
            notices.dismiss()
            settle()
            assertEquals(completed("b"), shown)
        }

    @Test
    fun whatTheBarDidNotGetToShowIsHandedBack() =
        runTest {
            start()
            offer(started("a"))
            offer(completed("b"))
            assertEquals(listOf(started("a"), completed("b")), notices.setAble(false))
            assertNull(shown)
            assertFalse(notices.offer(started("c")))
        }

    @Test
    fun oneThatWasReadIsNotSaidAgain() =
        runTest {
            start()
            offer(completed("a"))
            pass(ENDED_LEAST_MS + 50)
            assertEquals(emptyList<DownloadNotice>(), notices.setAble(false))
        }

    @Test
    fun privateDownloadsGoWithPrivateBrowsing() =
        runTest {
            start()
            offer(completed("a", privateSession = 0))
            offer(completed("b", privateSession = 0))
            offer(completed("c"))
            notices.forgetPrivate()
            settle()
            assertEquals(completed("c"), shown)
        }
}
