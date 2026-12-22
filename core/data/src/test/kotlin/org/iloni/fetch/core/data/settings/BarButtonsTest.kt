package org.iloni.fetch.core.data.settings

import org.iloni.fetch.core.data.settings.BarAction.Back
import org.iloni.fetch.core.data.settings.BarAction.Forward
import org.iloni.fetch.core.data.settings.BarAction.Menu
import org.iloni.fetch.core.data.settings.BarAction.Reload
import org.iloni.fetch.core.data.settings.BarAction.Share
import org.iloni.fetch.core.data.settings.BarAction.Tabs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        val menuAlone = BarButtons(before = listOf(Menu))
        for (buttons in listOf(bar.with(Menu, 0), menuAlone, BarButtons(after = BarAction.entries))) {
            for (form in BarForm.entries) assertEquals(buttons, BarButtons.decode(buttons.encode(), form))
        }
    }

    @Test
    fun oneStoredWithoutTheMenuGetsItsFormsControls() {
        assertEquals(bar.copy(after = listOf(Reload, Tabs, Menu)), BarButtons.decode(bar.encode(), BarForm.Pill))
        assertEquals(bar.copy(after = listOf(Reload, Menu)), BarButtons.decode(bar.encode(), BarForm.OneRow))
        assertEquals(BarForm.Pill.defaultButtons, BarButtons.decode("", BarForm.Pill))
        // Taken off by the user, the tab count stays off.
        assertFalse(Tabs in BarButtons.decode("back,address,menu", BarForm.Pill))
    }

    @Test
    fun aNarrowBarKeepsItsControlsWhereverTheyAre() {
        val buttons = BarButtons(before = listOf(Menu, Back, Forward), after = listOf(Reload, Tabs))
        assertEquals(buttons, buttons.fitting(5))
        assertEquals(BarButtons(listOf(Menu, Back), listOf(Tabs)), buttons.fitting(3))
        assertEquals(BarButtons(listOf(Menu), listOf(Tabs)), buttons.fitting(0))
    }

    @Test
    fun oneAddedGoesBeforeTheControlsThatEndTheBar() {
        val pill = BarForm.Pill.defaultButtons
        assertEquals(listOf(Share, Tabs, Menu), pill.adding(Share).after)
        assertEquals(
            listOf(Share, Tabs, Menu),
            pill
                .without(Tabs)
                .adding(Share)
                .adding(Tabs)
                .after,
        )
        val moved = BarButtons(before = listOf(Menu), after = listOf(Tabs, Reload))
        assertEquals(BarButtons(listOf(Menu), listOf(Tabs, Reload, Share)), moved.adding(Share))
    }

    @Test
    fun theDefaultsFitTheirBarsAndIdsAreUnique() {
        for (form in BarForm.entries) {
            assertTrue(form.defaultButtons.size <= form.capacity)
            assertTrue(Menu in form.defaultButtons)
        }
        assertEquals(
            BarAction.entries.size,
            BarAction.entries
                .map { it.id }
                .toSet()
                .size,
        )
    }
}
