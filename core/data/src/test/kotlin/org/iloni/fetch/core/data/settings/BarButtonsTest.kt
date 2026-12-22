package org.iloni.fetch.core.data.settings

import org.iloni.fetch.core.data.settings.BarAction.Back
import org.iloni.fetch.core.data.settings.BarAction.Forward
import org.iloni.fetch.core.data.settings.BarAction.Reload
import org.iloni.fetch.core.data.settings.BarAction.Share
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BarButtonsTest {
    private val bar = BarButtons(before = listOf(Back, Forward), after = listOf(Reload))

    @Test
    fun theAddressTakesAPlaceOfItsOwn() {
        assertEquals(listOf(0, 1, 3, -1), listOf(Back, Forward, Reload, Share).map(bar::placeOf))
        for (action in bar.all) assertEquals(bar, bar.with(action, bar.placeOf(action)))
    }

    @Test
    fun anActionIsPutWhereItIsAskedFor() {
        assertEquals(BarButtons(listOf(Share, Back, Forward), listOf(Reload)), bar.with(Share, 0))
        assertEquals(BarButtons(listOf(Back, Forward, Share), listOf(Reload)), bar.with(Share, 2))
        assertEquals(BarButtons(listOf(Back, Forward), listOf(Share, Reload)), bar.with(Share, 3))
        assertEquals(BarButtons(listOf(Back, Forward), listOf(Reload, Share)), bar.with(Share, 99))
    }

    @Test
    fun oneOnTheBarMovesAcrossTheAddress() {
        val after = bar.with(Forward, bar.placeOf(Forward) + 1)
        assertEquals(BarButtons(listOf(Back), listOf(Forward, Reload)), after)
        assertEquals(bar, after.with(Forward, after.placeOf(Forward) - 1))
    }

    @Test
    fun whatIsStoredComesBack() {
        for (buttons in listOf(bar, BarButtons(), BarButtons(after = BarAction.entries))) {
            assertEquals(buttons, BarButtons.decode(buttons.encode()))
        }
    }

    @Test
    fun theDefaultsFitTheirBarsAndIdsAreUnique() {
        for (form in BarForm.entries) assertTrue(form.defaultButtons.size <= form.capacity)
        assertEquals(
            BarAction.entries.size,
            BarAction.entries
                .map { it.id }
                .toSet()
                .size,
        )
    }
}
