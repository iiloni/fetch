package org.iloni.fetch.core.engine

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineSessionTest {
    @Test
    fun scrollKeepsTheExactDistanceBetweenPositions() {
        val start = EngineScroll()
        val down = start.scrolledTo(120)
        assertEquals(EngineScroll(scrollY = 120, deltaY = 120), down)
        assertEquals(ScrollDirection.Down, down.direction)

        val up = down.scrolledTo(80)
        assertEquals(-40, up.deltaY)
        assertEquals(ScrollDirection.Up, up.direction)
        assertEquals(ScrollDirection.None, up.scrolledTo(80).direction)
    }

    @Test
    fun aPagePutSomewhereDidNotScrollThere() {
        val placed = EngineScroll().scrolledTo(120).placedAt(900)
        assertEquals(900, placed.scrollY)
        assertEquals(ScrollDirection.None, placed.direction)
        assertEquals(1, placed.placements)
        assertEquals("put at the same place again", 2, placed.placedAt(900).placements)

        val scrolled = placed.scrolledTo(930)
        assertEquals(30, scrolled.deltaY)
        assertEquals("scrolling is not a placement", 1, scrolled.placements)
    }

    @Test
    fun aSessionIsBlankUntilItLoadsARealPage() {
        assertTrue(EngineSessionState().isBlank)
        assertTrue(EngineSessionState(url = "about:blank").isBlank)
        assertFalse(EngineSessionState(url = "https://example.com").isBlank)
    }

    @Test
    fun theFakeEngineFollowsHistoryLikeTheEngine() {
        val engine = FakeBrowserEngine()
        val session = engine.createSession(desktopMode = true)
        assertSame(session, engine.session)
        assertTrue(session.state.value.desktopMode)

        session.loadUrl("https://one.example/")
        session.loadUrl("http://two.example/")
        with(session.state.value) {
            assertEquals("http://two.example/", url)
            assertTrue(isLoading)
            assertFalse(isSecure)
            assertTrue(canGoBack)
            assertFalse(canGoForward)
        }

        session.goBack()
        assertEquals("https://one.example/", session.state.value.url)
        assertTrue(session.state.value.isSecure)
        assertTrue(session.state.value.canGoForward)

        session.loadUrl("https://three.example/")
        assertFalse("loading drops the forward history", session.state.value.canGoForward)

        session.finishLoading(title = "Three")
        assertEquals("Three", session.state.value.title)
        assertFalse(session.state.value.isLoading)
    }

    @Test
    fun theFakeEngineClampsTheVisibleToolbar() {
        val session = FakeBrowserEngine().createSession()
        session.setDynamicToolbarMaxHeight(200)
        session.setVisibleToolbarHeight(500)
        assertEquals(200, session.visibleToolbarHeight)
        session.setDynamicToolbarMaxHeight(100)
        assertEquals(100, session.visibleToolbarHeight)
    }

    @Test
    fun theFakeEngineDeliversToolbarRequests() =
        runTest(UnconfinedTestDispatcher()) {
            val session = FakeBrowserEngine().createSession()
            val event = backgroundScope.launch { session.events.first() }
            session.requestToolbar()
            assertTrue(event.isCompleted)
        }

    @Test
    fun aFakeSessionsSavedStateRestoresItsHistory() {
        val engine = FakeBrowserEngine()
        val original = engine.createSession()
        assertNull("nothing to save before the first page", original.saveState())
        original.loadUrl("https://one.example/")
        original.loadUrl("https://two.example/")
        original.goBack()
        val saved = original.saveState()!!

        val restored = engine.createSession()
        assertTrue(restored.restoreState(saved))
        with(restored.state.value) {
            assertEquals("https://one.example/", url)
            assertFalse(canGoBack)
            assertTrue(canGoForward)
        }
        restored.goForward()
        assertEquals("https://two.example/", restored.state.value.url)
        assertEquals(listOf(saved), restored.restoredStates)
    }

    @Test
    fun aFakeSessionRejectsStateItCannotRead() {
        val session = FakeBrowserEngine().createSession()
        assertFalse(session.restoreState("{not state}"))
        assertTrue(session.state.value.isBlank)
    }

    @Test
    fun aPrivateFakeSessionSavesNothingAndRecordsNoVisits() =
        runTest(UnconfinedTestDispatcher()) {
            val session = FakeBrowserEngine().createSession(isPrivate = true)
            val events = mutableListOf<EngineEvent>()
            backgroundScope.launch { session.events.toList(events) }

            session.loadUrl("https://secret.example/")
            assertNull(session.saveState())
            assertEquals(0L, session.savedStateVersion.value)
            assertTrue(events.none { it is EngineEvent.PageVisited })
        }

    @Test
    fun aRegularFakeSessionReportsEachWebPageItCommits() =
        runTest(UnconfinedTestDispatcher()) {
            val session = FakeBrowserEngine().createSession()
            val events = mutableListOf<EngineEvent>()
            backgroundScope.launch { session.events.toList(events) }

            session.loadUrl("https://one.example/")
            session.loadUrl("about:blank")
            assertEquals(listOf(EngineEvent.PageVisited("https://one.example/")), events)
            assertEquals(2L, session.savedStateVersion.value)
        }

    @Test
    fun aFakeSessionHasNoThumbnailOffScreenOrBlank() =
        runTest {
            val session = FakeBrowserEngine().createSession()
            assertNull(session.captureThumbnail())
            session.loadUrl("https://one.example/")
            assertNull("no picture configured", session.captureThumbnail())
            assertEquals(2, session.thumbnailCaptures)
        }
}
