package org.iloni.fetch.ui.bar

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

/** The room a mini-pill leaves a parked preview's pill on its row. */
class MiniPillRoomTest {
    private fun width(
        bias: Float,
        row: Int = 379,
        parked: Int = 44,
    ) = miniPillMaxWidth(row.dp, bias, parked.dp)

    @Test
    fun inTheMiddleItLeavesRoomOnBothSidesToStayThere() {
        assertEquals(MINI_PILL_MAX, width(0f))
        assertEquals(MINI_PILL_MAX, width(0f, row = 328))
        assertEquals(200.dp, width(0f, row = 288))
        assertEquals("there is always some address", MINI_PILL_MIN, width(0f, row = 150))
    }

    @Test
    fun atASideItLeavesRoomForThePillOnce() {
        for (bias in listOf(-1f, 1f)) {
            assertEquals(MINI_PILL_MAX, width(bias, row = 288))
            assertEquals(204.dp, width(bias, row = 248))
        }
    }

    @Test
    fun withNothingParkedItHasTheRowToItself() {
        for (bias in listOf(-1f, 0f, 1f)) assertEquals(MINI_PILL_MAX, width(bias, row = 288, parked = 0))
    }
}
