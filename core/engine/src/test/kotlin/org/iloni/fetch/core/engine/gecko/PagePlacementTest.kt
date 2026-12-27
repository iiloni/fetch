package org.iloni.fetch.core.engine.gecko

import org.iloni.fetch.core.engine.EngineScroll
import org.junit.Assert.assertEquals
import org.junit.Test

class PagePlacementTest {
    private val placement = PagePlacement()
    private var scroll = EngineScroll()

    private fun moveTo(scrollY: Int) {
        scroll = placement.moved(scroll, scrollY)
    }

    @Test
    fun aPageTheUserHasNotTouchedMovesByItself() {
        moveTo(900)
        moveTo(1_000)
        assertEquals(EngineScroll(scrollY = 1_000, deltaY = 0, placements = 2), scroll)
        moveTo(1_000)
        assertEquals("it was there already", 2, scroll.placements)
    }

    @Test
    fun fromTheUsersFirstInputOnItIsScrolled() {
        moveTo(900)
        placement.onUserInput()
        moveTo(960)
        assertEquals(EngineScroll(scrollY = 960, deltaY = 60, placements = 1), scroll)
        moveTo(940)
        assertEquals(EngineScroll(scrollY = 940, deltaY = -20, placements = 1), scroll)
    }

    @Test
    fun aNewPageIsUntouchedAgain() {
        placement.onUserInput()
        moveTo(60)
        placement.onNewPage()
        moveTo(900)
        assertEquals(EngineScroll(scrollY = 900, deltaY = 0, placements = 1), scroll)
    }
}
