package org.iloni.fetch.core.engine.gecko

import org.iloni.fetch.core.engine.EngineSessionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PageLoadTest {
    private var arrivals = 0
    private val load = PageLoad(desktopMode = false, onArrived = { arrivals++ })
    private var state = EngineSessionState()

    private fun start(
        url: String,
        desktopMode: Boolean = false,
    ) {
        state = load.started(state, url, desktopMode)
    }

    private fun ask(url: String) {
        state = load.asked(state, url)
    }

    private fun move(url: String) {
        state = load.moved(state, url)
    }

    private fun secure(isSecure: Boolean = true) {
        state = load.secured(state, isSecure)
    }

    private fun title(title: String) {
        state = load.titled(state, title)
    }

    private fun fail(url: String) {
        state = load.failed(state, url)
    }

    private fun stop(success: Boolean = true) {
        state = load.stopped(state, success)
    }

    /** A page loads as the engine tells of it, from start to end. */
    private fun show(
        url: String,
        title: String = "",
        desktopMode: Boolean = false,
    ) {
        start(url, desktopMode)
        move(url)
        secure(url.startsWith("https:"))
        title("")
        if (title.isNotEmpty()) title(title)
        stop()
        state = state.copy(hasPainted = true)
    }

    private fun assertShowsPage() {
        assertEquals(PAGE, state.address)
        assertEquals(PAGE, state.url)
        assertEquals("Page", state.title)
        assertTrue(state.isSecure)
        assertTrue(state.hasPage)
    }

    @Test
    fun aLoadHasNoAnswerUntilItsPageIsThere() {
        start(PAGE)
        assertTrue(load.isUnanswered(PAGE))
        move(PAGE)
        assertFalse("its pictures may still load", load.isUnanswered(PAGE))
        secure()
        stop()
        assertFalse(load.isUnanswered(PAGE))
    }

    @Test
    fun aReloadHasNoAnswerEither() {
        show(PAGE, "Page")
        start(PAGE)
        assertTrue(load.isUnanswered(PAGE))
        load.givenUp()
        stop(success = false)
        assertTrue("stopped by the user", load.isUnanswered(PAGE))
        start(PAGE)
        move(PAGE)
        secure()
        stop()
        assertFalse(load.isUnanswered(PAGE))
    }

    @Test
    fun anotherAddressWithoutAnAnswerSaysNothingOfThePage() {
        show(PAGE, "Page")
        start("https://other.example/")
        assertFalse(load.isUnanswered(PAGE))
        load.givenUp()
        stop(success = false)
        assertFalse(load.isUnanswered(PAGE))
    }

    @Test
    fun aWindowSentToItsAddressHasNoAnswerYet() {
        state = load.sent(state, PAGE)
        assertTrue(load.isUnanswered(PAGE))
    }

    @Test
    fun whatEndsByItselfWasAnswered() {
        show(PAGE, "Page")
        start(PAGE)
        stop(success = false)
        assertFalse("a download", load.isUnanswered(PAGE))
        load.givenUp()
        assertFalse("nothing was under way", load.isUnanswered(PAGE))
    }

    @Test
    fun aFirstPageShowsWhereItIsGoing() {
        start(PAGE)
        assertEquals(PAGE, state.address)
        assertTrue(state.isLoading)
        assertFalse("nothing has come of it", state.hasPage)

        move(PAGE)
        secure()
        title("Page")
        stop()
        assertShowsPage()
        assertFalse(state.isLoading)
        assertEquals(100, state.progress)
    }

    @Test
    fun whatIsInAWindowBeforeItsPageIsNotThePage() {
        start(PAGE)
        title("Written by another")
        secure()
        assertEquals("", state.title)
        assertFalse(state.isSecure)

        stop(success = false)
        title("Written by another")
        assertEquals(PAGE, state.address)
        assertEquals("", state.title)
        assertTrue("it stays covered", state.isAwaited)
    }

    @Test
    fun aWindowThatTakesItsOpenersAddressShowsThatOne() {
        start(OTHER)
        move(PAGE)
        assertEquals(PAGE, state.address)
        title("Page")

        move(OTHER)
        assertEquals(OTHER, state.address)
        assertEquals("the title was the other page's", "", state.title)
    }

    @Test
    fun aWindowOpenedEmptyWaitsForWhereItIsSent() {
        show("about:blank")
        state = load.sent(state.copy(isPrivate = true, desktopMode = true, canGoBack = true), PAGE)
        assertEquals(
            EngineSessionState(PAGE, isAwaited = true, isLoading = true, isPrivate = true, desktopMode = true),
            state,
        )
        title("Written by another")
        assertEquals("", state.title)
        move(PAGE)
        assertTrue(state.hasPage)
        assertTrue(state.desktopMode)
    }

    @Test
    fun aPagesOwnLoadChangesNothingUntilItsPageIsThere() {
        show(PAGE, "Page")
        arrivals = 0
        start(OTHER)
        assertShowsPage()
        assertTrue(state.isLoading)
        assertEquals(0, state.progress)
        assertEquals("the page may still be used", 0, arrivals)

        move(OTHER)
        assertEquals(OTHER, state.address)
        assertEquals("", state.title)
        assertFalse(state.isSecure)
        assertEquals(1, arrivals)
        assertTrue("the old page shows until the next paints", state.hasPainted)
    }

    @Test
    fun aLoadThatComesToNothingLeavesThePage() {
        show(PAGE, "Page")
        for (success in listOf(true, false)) {
            start(OTHER)
            stop(success)
            assertShowsPage()
            assertFalse(state.isLoading)
        }
        stop()
        assertShowsPage()
    }

    @Test
    fun whatTheUserAskedForShowsAtOnceAndUntilItStops() {
        show(PAGE, "Page")
        ask(OTHER)
        assertEquals(OTHER, state.address)
        assertEquals(PAGE, state.url)
        start(OTHER)
        assertEquals(OTHER, state.address)
        assertEquals("the title is the page's", "Page", state.title)
        stop(success = false)
        assertShowsPage()
    }

    @Test
    fun aLoadCutShortByTheUsersNextKeepsTheirAddress() {
        show(PAGE, "Page")
        start("https://slow.example/")
        ask(OTHER)
        stop(success = false)
        assertEquals(OTHER, state.address)
        start(OTHER)
        assertEquals(OTHER, state.address)
    }

    @Test
    fun aPageCannotTakeTheUsersAddressForItsOwnLoad() {
        show(PAGE, "Page")
        ask(OTHER)
        start("https://third.example/")
        assertEquals("still theirs to come", OTHER, state.address)
        start(OTHER)
        start("https://third.example/")
        assertEquals("theirs was given up", PAGE, state.address)
    }

    @Test
    fun theEngineMaySpellTheAddressOtherwise() {
        show(PAGE, "Page")
        ask("http://BÜCHER.example")
        start("https://xn--bcher-kva.example/")
        assertEquals("http://BÜCHER.example", state.address)
        state = load.heldUp(state)
        assertEquals("it is loading by now", "http://BÜCHER.example", state.address)
    }

    @Test
    fun aPageThatHoldsTheUserUpShowsItsOwnAddress() {
        show(PAGE, "Page")
        ask(OTHER)
        state = load.heldUp(state)
        assertShowsPage()
        start(OTHER)
        assertEquals("they left after all", OTHER, state.address)

        stop(success = false)
        ask(OTHER)
        state = load.forgotten(state)
        assertShowsPage()
        start(OTHER)
        assertEquals("the page's own by now", PAGE, state.address)
    }

    @Test
    fun backShowsWhereItLeadsOnceItLoads() {
        show(PAGE, "Page")
        state = load.expected(state, OTHER)
        assertEquals(PAGE, state.address)
        start(OTHER)
        assertEquals(OTHER, state.address)
    }

    @Test
    fun aPageMayChangeItsOwnAddress() {
        show(PAGE, "Page")
        move("$PAGE#part")
        assertEquals("$PAGE#part", state.address)
        assertEquals("Page", state.title)
        assertTrue(state.isSecure)
    }

    @Test
    fun aPageChangingItsAddressDuringALoadIsStillThePage() {
        show(PAGE, "Page")
        arrivals = 0
        start(OTHER, desktopMode = true)
        move("${PAGE}next")
        move("${PAGE}after")
        assertEquals(0, arrivals)
        assertTrue(state.isSecure)
        assertFalse(state.desktopMode)
        stop(success = false)
        assertEquals("${PAGE}after", state.address)
        assertEquals("Page", state.title)
    }

    @Test
    fun aPageChangingItsAddressDoesNotHideWhereTheUserIsGoing() {
        show(PAGE, "Page")
        ask(OTHER)
        move("${PAGE}before")
        assertEquals(OTHER, state.address)
        start(OTHER)
        move("${PAGE}during")
        assertEquals(OTHER, state.address)
        assertEquals("${PAGE}during", state.url)
        move(OTHER)
        assertNull(state.loadingUrl)
        assertEquals(OTHER, state.url)
    }

    @Test
    fun anEarlierPageArrivingDoesNotHideWhereTheUserIsGoing() {
        show(PAGE, "Page")
        for (earlier in listOf("https://slow.example/", "https://slow.example/next")) {
            start(earlier)
            ask(OTHER)
            move(earlier)
            secure()
            assertEquals(OTHER, state.address)
            assertEquals(earlier, state.url)
        }
    }

    @Test
    fun aPartOfThePageTheUserAskedForIsThereAtOnce() {
        show(PAGE, "Page")
        ask("$PAGE#ü")
        move("$PAGE#%C3%BC")
        assertEquals("$PAGE#%C3%BC", state.address)
        assertEquals("Page", state.title)
    }

    @Test
    fun anotherPageOfTheSiteIsAPageOfItsOwn() {
        show(PAGE, "Page")
        arrivals = 0
        start("${PAGE}next", desktopMode = true)
        move("${PAGE}next")
        secure()
        assertEquals(1, arrivals)
        assertTrue(state.desktopMode)
        stop()
        assertEquals("it has no title", "", state.title)
    }

    @Test
    fun aPageLoadingAgainKeepsItsTitleUntilItGivesOne() {
        show(PAGE, "Page")
        start(PAGE)
        move(PAGE)
        secure()
        title("")
        assertEquals("not come to its title yet", "Page", state.title)
        stop()
        assertEquals("it loaded without one after all", "", state.title)

        title("New")
        title("")
        assertEquals("a page may clear its title", "", state.title)
    }

    @Test
    fun aFailedLoadKeepsItsAddressAsThePageIsGone() {
        show(PAGE, "Page")
        start(OTHER)
        fail(OTHER)
        stop(success = false)
        assertEquals(OTHER, state.address)
        assertEquals("", state.title)
        assertFalse(state.isSecure)
        assertFalse(state.isLoading)
        assertTrue("whatever is there is covered", state.isAwaited && !state.hasPainted)
    }

    @Test
    fun anAddressTheEngineRefusesLeavesThePage() {
        show(PAGE, "Page")
        ask("http://other.example:1/")
        fail("http://other.example:1/")
        assertShowsPage()

        start("https://slow.example/")
        ask("http://other.example:1/")
        fail("http://other.example:1/")
        assertShowsPage()
    }

    @Test
    fun aPageTakesTheLayoutItWasLoadedIn() {
        show(PAGE, "Page")
        start(OTHER)
        load.modeChosen(desktopMode = true)
        assertFalse("the page is as it was", state.desktopMode)
        move(OTHER)
        assertTrue(state.desktopMode)
    }

    @Test
    fun aSwitchOfLayoutShowsAtOnceAndGoesWithItsLoad() {
        show(PAGE, "Page")
        start(PAGE, desktopMode = true)
        assertTrue(state.desktopMode)
        stop(success = false)
        assertFalse(state.desktopMode)
    }

    @Test
    fun aLostPageHasNothingUnderWay() {
        show(PAGE, "Page")
        ask(OTHER)
        load.lost()
        state = state.contentProcessGone()
        assertNull(state.loadingUrl)
        start(PAGE)
        assertEquals(PAGE, state.address)
        assertEquals("Page", state.title)
    }

    private companion object {
        const val PAGE = "https://example.com/"
        const val OTHER = "https://other.example/"
    }

    @Test
    fun aPageGivenUpForABlankOneLeavesNothingOfItself() {
        ask("https://slow.example/")
        start("https://slow.example/")
        assertTrue(state.isAwaited)
        state = load.abandoned(state)
        assertTrue(state.isBlank)
        assertFalse(state.isAwaited)
        assertFalse(state.isLoading)
        // The engine tells of its end only now, and then of the blank page.
        stop(success = false)
        ask(EngineSessionState.ABOUT_BLANK)
        start(EngineSessionState.ABOUT_BLANK)
        move(EngineSessionState.ABOUT_BLANK)
        stop()
        assertTrue(state.isBlank)
        assertFalse(state.isAwaited)
        assertNull(state.loadingUrl)
    }

    @Test
    fun aPageLeftForABlankOneStaysUntilThatIsThere() {
        ask("https://one.example/")
        start("https://one.example/")
        move("https://one.example/")
        title("One")
        stop()
        ask(EngineSessionState.ABOUT_BLANK)
        start(EngineSessionState.ABOUT_BLANK)
        assertEquals("https://one.example/", state.url)
        move(EngineSessionState.ABOUT_BLANK)
        stop()
        assertTrue(state.isBlank)
        assertEquals("", state.title)
        assertFalse(state.isSecure)
    }
}
