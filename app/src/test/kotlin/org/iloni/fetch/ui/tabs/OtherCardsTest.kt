package org.iloni.fetch.ui.tabs

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

/** The other cards' own way in around a page that a finger holds. */
class OtherCardsTest {
    private val page = Rect(0f, 100f, 400f, 900f)
    private val cards = OtherCards(scale = 1.1f, rise = 20.dp, doneAt = 0.8f)

    private fun at(
        fraction: Float,
        point: Offset,
    ): Offset = cards.zoom(page, fraction, Density(2f)).apply(point)

    @Test
    fun theyComeFromAroundTheMiddleOfThePageAndFromBelow() {
        assertAt(page.center + Offset(0f, 40f), at(0f, page.center))
        assertAt(Offset(-20f, 100f), at(0f, page.topLeft))
        assertAt(page.center + Offset(0f, 20f), at(0.4f, page.center))
    }

    @Test
    fun theyAreAtRestBeforeThePageIs() {
        for (fraction in listOf(0.8f, 0.9f, 1f)) assertAt(page.topLeft, at(fraction, page.topLeft))
    }

    private fun assertAt(
        expected: Offset,
        actual: Offset,
    ) {
        assertEquals("$actual", expected.x, actual.x, 0.01f)
        assertEquals("$actual", expected.y, actual.y, 0.01f)
    }
}
