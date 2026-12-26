package org.iloni.fetch.ui.bar

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

/** The room a mini-pill leaves a parked preview's pill on its row. */
class MiniPillRoomTest {
    private fun room(
        bias: Float,
        onRight: Boolean = true,
        row: Int = 379,
        parked: Int = 44,
    ) = miniPillRoom(row.dp, bias, onRight, parked.dp)

    @Test
    fun inTheMiddleItStaysThereAndIsNarrowerWhereItHasToBe() {
        assertEquals(MiniPillRoom(MINI_PILL_MAX, 0.dp), room(0f))
        assertEquals(MiniPillRoom(MINI_PILL_MAX, 0.dp), room(0f, row = 328))
        assertEquals(MiniPillRoom(200.dp, 0.dp), room(0f, row = 288))
        assertEquals("there is always some address", MiniPillRoom(MINI_PILL_MIN, 0.dp), room(0f, row = 150))
    }

    @Test
    fun atTheSideItMovesInOnlyForAPillOnThatSide() {
        assertEquals(MiniPillRoom(MINI_PILL_MAX, (-44).dp), room(1f))
        assertEquals(MiniPillRoom(MINI_PILL_MAX, 44.dp), room(-1f, onRight = false))
        assertEquals(MiniPillRoom(MINI_PILL_MAX, 0.dp), room(-1f))
        assertEquals(MiniPillRoom(204.dp, (-44).dp), room(1f, row = 248))
    }

    @Test
    fun withNothingParkedItHasTheRowToItself() {
        for (bias in listOf(-1f, 0f, 1f)) {
            assertEquals(MiniPillRoom(MINI_PILL_MAX, 0.dp), room(bias, row = 288, parked = 0))
        }
    }
}
