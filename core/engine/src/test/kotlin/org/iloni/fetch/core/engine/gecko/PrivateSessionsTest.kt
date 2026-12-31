package org.iloni.fetch.core.engine.gecko

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PrivateSessionsTest {
    private val told = mutableListOf<String>()

    private fun TestScope.sessions() = PrivateSessions(backgroundScope, limitMs = 1_000)

    private fun PrivateSessions.open(session: String) {
        onOpening(session)
        onStarted(session)
    }

    private fun PrivateSessions.close(
        session: String,
        mayWait: Boolean = true,
    ) = close(session, mayWait, retire = { told += "$session is quiet" }, end = { told += "$session closed" })

    @Test
    fun theLastOneWithAPageWaitsForTheNext() =
        runTest {
            val sessions = sessions()
            sessions.open(FIRST)
            sessions.onOpening(NEXT)
            sessions.close(FIRST)
            assertEquals(listOf("first is quiet"), told)

            sessions.onStarted(NEXT)
            assertEquals(listOf("first is quiet", "first closed"), told)
            advanceTimeBy(5_000)
            assertEquals("once", 2, told.size)
        }

    @Test
    fun privateBrowsingEndsAtOnceWithTheLastSession() =
        runTest {
            val sessions = sessions()
            sessions.open(FIRST)
            sessions.close(FIRST)
            assertEquals(listOf("first closed"), told)
        }

    @Test
    fun noneWaitsWhileAnotherHasItsPage() =
        runTest {
            val sessions = sessions()
            sessions.open(FIRST)
            sessions.open(OTHER)
            sessions.onOpening(NEXT)
            sessions.close(FIRST)
            assertEquals(listOf("first closed"), told)
        }

    @Test
    fun noneWaitsAnyLongerOnceTheNextOneClosesToo() =
        runTest {
            val sessions = sessions()
            sessions.open(FIRST)
            sessions.onOpening(NEXT)
            sessions.close(FIRST)
            sessions.close(NEXT)
            assertEquals(listOf("first is quiet", "next closed", "first closed"), told)

            sessions.onStarted(NEXT)
            sessions.open(OTHER)
            sessions.close(OTHER)
            assertEquals("next holds nothing any more", "other closed", told.last())
        }

    @Test
    fun allThatWaitCloseTogether() =
        runTest {
            val sessions = sessions()
            sessions.open(FIRST)
            sessions.open(OTHER)
            sessions.onOpening(NEXT)
            sessions.close(OTHER)
            sessions.close(FIRST)
            assertEquals(listOf("other closed", "first is quiet"), told)
            sessions.onStarted(NEXT)
            assertEquals("first closed", told.last())
        }

    @Test
    fun aSessionOpenedAgainAfterACrashHoldsNothingBeforeItsNewPage() =
        runTest {
            val sessions = sessions()
            sessions.open(FIRST)
            sessions.open(OTHER)
            sessions.onOpening(OTHER)
            sessions.close(FIRST)
            assertEquals(listOf("first is quiet"), told)
            sessions.onStarted(OTHER)
            assertEquals("first closed", told.last())
        }

    @Test
    fun aNextOneThatNeverComesUpKeepsNothingOpenForGood() =
        runTest {
            val sessions = sessions()
            sessions.open(FIRST)
            sessions.onOpening(NEXT)
            sessions.close(FIRST)
            advanceTimeBy(999)
            assertEquals(listOf("first is quiet"), told)
            advanceTimeBy(2)
            assertEquals(listOf("first is quiet", "first closed"), told)
        }

    @Test
    fun eachHasTheWholeTimeToWait() =
        runTest {
            val sessions = sessions()
            sessions.open(FIRST)
            sessions.onOpening(OTHER)
            sessions.onOpening(NEXT)
            sessions.close(FIRST)
            advanceTimeBy(900)
            sessions.close(OTHER)
            advanceTimeBy(200)
            assertEquals(listOf("first is quiet", "other is quiet", "first closed"), told)
            sessions.onStarted(NEXT)
            assertEquals("other closed", told.last())
        }

    @Test
    fun oneThatMustNotWaitClosesAtOnceAndLeavesTheOthersWaiting() =
        runTest {
            val sessions = sessions()
            sessions.open(FIRST)
            sessions.onOpening(OTHER)
            sessions.onOpening(NEXT)
            sessions.close(FIRST)
            sessions.close(OTHER, mayWait = false)
            assertEquals(listOf("first is quiet", "other closed"), told)
            sessions.onStarted(NEXT)
            assertEquals("first closed", told.last())
        }

    @Test
    fun noneWaitsForOneThatFailed() =
        runTest {
            val sessions = sessions()
            sessions.open(FIRST)
            sessions.onOpening(NEXT)
            sessions.close(FIRST)
            sessions.onFailed(NEXT)
            assertEquals(listOf("first is quiet", "first closed"), told)
        }

    private companion object {
        const val FIRST = "first"
        const val NEXT = "next"
        const val OTHER = "other"
    }
}
