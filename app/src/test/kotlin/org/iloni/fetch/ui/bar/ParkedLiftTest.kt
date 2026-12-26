package org.iloni.fetch.ui.bar

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

/** How high a parked preview's pill stands over each state of the bar. */
class ParkedLiftTest {
    private fun lift(
        bias: Float,
        mini: Boolean = true,
        hidden: Boolean = false,
        onRight: Boolean = true,
        row: Int = 379,
    ) = parkedLift(PillPlacement(bias, mini, hidden), onRight, row.dp, overBar = 76.dp, overMini = 60.dp)

    @Test
    fun itIsOverTheBarAndComesDownWithIt() {
        assertEquals(76.dp, lift(0f, mini = false))
        assertEquals("the bar has gone", 0.dp, lift(0f, mini = false, hidden = true))
        assertEquals("beside the mini-pill", 0.dp, lift(0f))
    }

    @Test
    fun itNeverMeetsTheMiniPill() {
        assertEquals("a narrow phone", 60.dp, lift(0f, row = 328))
        assertEquals("on the same side", 60.dp, lift(1f))
        assertEquals(60.dp, lift(-1f, onRight = false))
        assertEquals("on the other", 0.dp, lift(-1f))
        assertEquals("with no room for both", 60.dp, lift(-1f, row = 288))
    }
}
