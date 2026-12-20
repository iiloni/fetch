package org.iloni.fetch.core.engine.gecko

import org.iloni.fetch.core.engine.EngineFindState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageFinderTest {
    /** The requests sent to the page, each answered when the test says so. */
    private class Search(
        val query: String?,
        val backwards: Boolean,
        val answer: (FindResult?) -> Unit,
    )

    private val searches = mutableListOf<Search>()
    private var pageClears = 0
    private val finder =
        PageFinder(
            search = { query, backwards, onResult -> searches += Search(query, backwards, onResult) },
            clearPage = { pageClears++ },
        )

    @Test
    fun aQueryShowsTheMatchesThePageReports() {
        finder.find("fetch")
        assertEquals(EngineFindState(query = "fetch", isActive = true, isSearching = true), finder.state.value)
        assertEquals("fetch", searches.single().query)

        searches.single().answer(FindResult(found = true, current = 3, total = 12))
        assertEquals(
            EngineFindState(query = "fetch", currentMatch = 3, totalMatches = 12, isActive = true),
            finder.state.value,
        )
    }

    @Test
    fun nextAndPreviousSearchThePreviousQueryAgain() {
        finder.find("fetch")
        searches.last().answer(FindResult(found = true, current = 1, total = 4))

        finder.next()
        assertEquals(null, searches.last().query)
        assertFalse(searches.last().backwards)
        searches.last().answer(FindResult(found = true, current = 2, total = 4))
        assertEquals(2, finder.state.value.currentMatch)

        finder.previous()
        assertTrue(searches.last().backwards)
        searches.last().answer(FindResult(found = true, current = 1, total = 4))
        assertEquals(1, finder.state.value.currentMatch)
    }

    @Test
    fun anAnswerToAnOlderQueryIsDropped() {
        finder.find("f")
        val first = searches.last()
        finder.find("fe")
        searches.last().answer(FindResult(found = true, current = 1, total = 2))

        first.answer(FindResult(found = true, current = 1, total = 40))
        assertEquals(
            EngineFindState(query = "fe", currentMatch = 1, totalMatches = 2, isActive = true),
            finder.state.value,
        )
    }

    @Test
    fun aNewQueryKeepsThePreviousCountsMarkedAsSearching() {
        finder.find("fe")
        searches.last().answer(FindResult(found = true, current = 1, total = 12))
        finder.find("fez")
        assertEquals(
            EngineFindState(query = "fez", currentMatch = 1, totalMatches = 12, isActive = true, isSearching = true),
            finder.state.value,
        )
        searches.last().answer(FindResult(found = false, current = 0, total = 0))
        assertEquals(EngineFindState(query = "fez", isActive = true), finder.state.value)
    }

    @Test
    fun noMatchShowsZeroOfZero() {
        finder.find("zzz")
        searches.last().answer(FindResult(found = false, current = 0, total = 0))
        assertEquals(0, finder.state.value.totalMatches)
        assertFalse(finder.state.value.hasMatches)

        // Nothing to step through.
        finder.next()
        assertEquals(1, searches.size)
    }

    @Test
    fun aFailedSearchShowsNoMatches() {
        finder.find("fetch")
        searches.last().answer(FindResult(found = true, current = 1, total = 2))
        finder.find("fetchx")
        searches.last().answer(null)
        assertEquals(EngineFindState(query = "fetchx", isActive = true), finder.state.value)
    }

    @Test
    fun clearingRemovesTheHighlightsAndIgnoresLateAnswers() {
        finder.find("fetch")
        val pending = searches.last()
        finder.clear()
        assertEquals(1, pageClears)
        assertEquals(EngineFindState(), finder.state.value)

        pending.answer(FindResult(found = true, current = 1, total = 3))
        assertEquals(EngineFindState(), finder.state.value)

        // Nothing is showing, so there is nothing to clear.
        finder.clear()
        assertEquals(1, pageClears)
    }

    @Test
    fun anEmptyQueryClears() {
        finder.find("fetch")
        finder.find("")
        assertEquals(EngineFindState(), finder.state.value)
        assertEquals(1, pageClears)
    }

    @Test
    fun countsOutOfRangeAreKeptInside() {
        finder.find("fetch")
        searches.last().answer(FindResult(found = true, current = 5, total = -1))
        assertEquals(0, finder.state.value.currentMatch)
        assertEquals(0, finder.state.value.totalMatches)
    }
}
