package org.iloni.fetch.core.engine

import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** The fake session's find in page, which the app's tests rely on. */
class FakeFindInPageTest {
    private val session = FakeEngineSession().apply { pageText = "Fetch fetches. FETCH is a browser." }

    @Test
    fun findCountsMatchesAndSelectsTheFirst() {
        session.findInPage("fetch")
        assertEquals(
            EngineFindState(query = "fetch", currentMatch = 1, totalMatches = 3, isActive = true),
            session.findState.value,
        )
    }

    @Test
    fun nextAndPreviousWrapAround() {
        session.findInPage("fetch")
        session.findNext()
        session.findNext()
        assertEquals(3, session.findState.value.currentMatch)
        session.findNext()
        assertEquals(1, session.findState.value.currentMatch)
        session.findPrevious()
        assertEquals(3, session.findState.value.currentMatch)
    }

    @Test
    fun noMatchesStaysAtZero() {
        session.findInPage("gecko")
        assertEquals(0, session.findState.value.currentMatch)
        assertFalse(session.findState.value.hasMatches)
        session.findNext()
        assertEquals(0, session.findState.value.currentMatch)
    }

    @Test
    fun clearingResetsAndCountsOnlyRealClears() {
        session.findInPage("fetch")
        session.clearFind()
        assertEquals(EngineFindState(), session.findState.value)
        assertEquals(1, session.findClears)
        session.clearFind()
        assertEquals(1, session.findClears)

        session.findInPage("fetch")
        session.findInPage("")
        assertEquals(2, session.findClears)
    }

    @Test
    fun theFakeEngineCountsDataClears() =
        runTest {
            val engine = FakeBrowserEngine()
            engine.clearBrowsingData()
            assertEquals(1, engine.browsingDataClears)
        }
}
