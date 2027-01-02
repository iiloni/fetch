package org.iloni.fetch.core.engine.gecko

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.core.engine.HistoryDirection
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** The page Back and Forward lead to, found as Gecko finds it. */
@RunWith(AndroidJUnit4::class)
class HistoryDestinationTest {
    private fun destination(
        current: Int,
        offset: Int,
        vararg used: Boolean,
    ) = historyDestination(current, offset, used.size) { used[it] }

    @Test
    fun pagesTheUserNeverTouchedArePassedOver() {
        assertEquals(1, destination(2, -1, true, true, true))
        assertEquals(0, destination(3, -1, true, false, false, true))
        assertEquals(3, destination(0, 1, true, false, false, true))
    }

    @Test
    fun theFirstAndLastPagesAreNeverPassedOver() {
        assertEquals(0, destination(2, -1, false, false, false))
        assertEquals(2, destination(0, 1, false, false, false))
        assertEquals("there is nowhere to go", -1, destination(0, -1, true, true))
    }

    @Test
    fun theStepsOfADirectionAreTheNearestFirst() {
        fun steps(
            current: Int,
            direction: HistoryDirection,
            vararg used: Boolean,
            skipsNearest: Boolean = true,
        ) = historySteps(current, direction, used.size, skipsNearest) { used[it] }

        val used = booleanArrayOf(false, true, false, true, true, false, true, false)
        assertEquals(listOf(3, 1, 0), steps(4, HistoryDirection.Back, *used))
        assertEquals(listOf(6, 7), steps(4, HistoryDirection.Forward, *used))
        assertEquals("only the nearest", listOf(2, 1, 0), steps(3, HistoryDirection.Back, *used, skipsNearest = false))
        assertEquals(emptyList<Int>(), steps(0, HistoryDirection.Back, *used))
        assertEquals(emptyList<Int>(), steps(7, HistoryDirection.Forward, *used))
    }

    @Test
    fun theSerializedHistorySaysWhichPagesWereUsedAndWhichAreOne() {
        val state =
            """{"history":{"index":2,"entries":[{"url":"a","hasUserInteraction":true,"docIdentifier":2},""" +
                """{"url":"b","hasUserInteraction":false,"docIdentifier":3},{"url":"b#c","docIdentifier":3},{"url":"d"}]}}"""
        assertEquals(
            listOf(
                HistoryEntry(wasUsed = true, document = 2),
                HistoryEntry(wasUsed = false, document = 3),
                HistoryEntry(wasUsed = true, document = 3),
                HistoryEntry(wasUsed = true, document = null),
            ),
            historyEntries(state),
        )
        assertEquals(emptyList<HistoryEntry>(), historyEntries("{}"))
    }
}
