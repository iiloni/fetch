package org.iloni.fetch.core.engine.gecko

import androidx.test.ext.junit.runners.AndroidJUnit4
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
    fun useIsReadFromTheSerializedHistory() {
        val state =
            """{"history":{"index":2,"entries":[{"url":"a","hasUserInteraction":true},""" +
                """{"url":"b","hasUserInteraction":false},{"url":"c"}]}}"""
        assertEquals(listOf(true, false, true), historyUse(state))
        assertEquals(emptyList<Boolean>(), historyUse("{}"))
    }
}
