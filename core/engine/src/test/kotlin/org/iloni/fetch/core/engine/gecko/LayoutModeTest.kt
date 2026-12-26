package org.iloni.fetch.core.engine.gecko

import org.iloni.fetch.core.engine.EngineSessionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The engine's layout settings, told as [GeckoEngineSession] does what the user, the app and GeckoView did. */
@RunWith(RobolectricTestRunner::class)
class LayoutModeTest {
    private val load = PageLoad(desktopMode = false)
    private val applied = mutableListOf<Boolean>()
    private val mode = LayoutMode(desktopMode = false, load, applied::add)
    private var state = EngineSessionState()

    private fun want(desktop: Boolean) = mode.want(desktop, state.hasPage)

    private fun start(url: String) {
        state = load.started(state, url, mode.started())
    }

    private fun move(url: String) {
        state = load.moved(state, url)
        mode.moved(url, state.hasPage)
    }

    private fun arrive(url: String) {
        move(url)
        state = load.secured(state, isSecure = true)
        stop()
    }

    private fun stop(success: Boolean = true) {
        state = load.stopped(state, success)
        mode.settle(state.hasPage)
    }

    /** Fetch loads [url], which the engine asks about first. */
    private fun open(
        url: String,
        desktop: Boolean = mode.wanted,
    ) {
        mode.setOff(desktop, url)
        start(url)
        arrive(url)
    }

    @Test
    fun aFoldWaitsForTheNextPage() {
        open(PAGE)
        assertFalse(want(true))
        assertTrue(mode.isHeldBack)
        assertEquals("the page keeps its layout", emptyList<Boolean>(), applied)

        open(OTHER)
        assertEquals(listOf(true), applied)
        assertTrue(state.desktopMode)
        assertFalse(mode.isHeldBack)
    }

    @Test
    fun withoutAPageTheModeIsTakenAtOnce() {
        assertTrue(want(true))
        assertEquals(listOf(true), applied)
    }

    @Test
    fun aFoldDuringTheFirstLoadLeavesThatPageTheLayoutItWasAskedForIn() {
        mode.setOff(false, PAGE)
        assertFalse(want(true))
        start(PAGE)
        assertFalse(want(true))
        arrive(PAGE)
        assertEquals(emptyList<Boolean>(), applied)
        assertFalse(state.desktopMode)
        assertTrue(mode.wanted)
    }

    @Test
    fun aPagesOwnLoadTakesTheModeAsItIsAskedAbout() {
        open(PAGE)
        want(true)
        start(PAGE)
        assertFalse("the page before is still up", state.desktopMode)
        mode.setOff(true)
        arrive(PAGE)
        assertTrue(state.desktopMode)
        assertEquals(listOf(true), applied)
    }

    @Test
    fun aLoadTheEngineDoesNotAskAboutKeepsTheLayoutItWasRequestedIn() {
        open(PAGE)
        want(true)
        start(OTHER)
        arrive(OTHER)
        assertEquals(emptyList<Boolean>(), applied)
        assertFalse(state.desktopMode)
        assertTrue("the next one has it", mode.isHeldBack)
    }

    @Test
    fun aLoadThatComesToNothingGivesThePageItsModeBack() {
        open(PAGE)
        want(true)
        start(OTHER)
        mode.setOff(true)
        stop(success = false)
        assertEquals(listOf(true, false), applied)
        assertTrue("still for the next page", mode.isHeldBack)
    }

    @Test
    fun aPartOfThePageGivesItsModeBack() {
        open(PAGE)
        want(true)
        mode.setOff(true, "$PAGE#part")
        move("$PAGE#part")
        assertEquals(listOf(true, false), applied)
        move("$PAGE#other")
        assertEquals(listOf(true, false), applied)
    }

    @Test
    fun theEndOfOneLoadLeavesTheModeOfTheOneAskedForSince() {
        open(PAGE)
        start(OTHER)
        mode.setOff(true, "https://third.example/")
        stop(success = false)
        move("${PAGE}pushed")
        assertEquals(listOf(true), applied)
        start("https://third.example/")
        arrive("https://third.example/")
        assertEquals(listOf(true), applied)
        assertTrue(state.desktopMode)
    }

    @Test
    fun stayingOnAPageGivesItsModeBack() {
        open(PAGE)
        mode.setOff(true, OTHER)
        mode.forgotten(state.hasPage)
        assertEquals(listOf(true, false), applied)
    }

    @Test
    fun onlyAPlaceOnThePageIsPartOfIt() {
        assertTrue(isPartOf(PAGE, "$PAGE#part"))
        assertTrue(isPartOf("$PAGE#one", "$PAGE#two"))
        assertFalse("that loads it again", isPartOf(PAGE, PAGE))
        assertFalse(isPartOf(PAGE, "$OTHER#part"))
        assertFalse("there is no page", isPartOf("", "$PAGE#part"))
    }

    private companion object {
        const val PAGE = "https://one.example/"
        const val OTHER = "https://two.example/"
    }
}
