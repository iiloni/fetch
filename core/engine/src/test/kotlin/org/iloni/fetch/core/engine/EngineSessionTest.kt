package org.iloni.fetch.core.engine

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
