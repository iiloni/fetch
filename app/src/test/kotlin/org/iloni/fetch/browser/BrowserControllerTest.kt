package org.iloni.fetch.browser

import org.iloni.fetch.core.engine.RenderBackend
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.tier.LayoutTier
import org.iloni.fetch.tier.TierOverride
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserControllerTest {
    private val engine = FakeBrowserEngine()
    private val controller = BrowserController(engine)

    @Test
    fun theEngineStartsOnlyWhenTheBrowserIsUsed() {
        assertNull(controller.session.value)
        assertTrue(engine.sessions.isEmpty())

        val session = controller.openSession()
        assertSame(session, controller.openSession())
        assertEquals(1, engine.sessions.size)
    }

    @Test
    fun typedInputLoadsAnAddressOrASearch() {
        assertTrue(controller.submit("example.com"))
        assertTrue(controller.submit("kotlin flows"))
        assertFalse(controller.submit("   "))

        assertEquals(
            listOf("https://example.com", "https://duckduckgo.com/?q=kotlin+flows"),
            engine.session.loadedUrls,
        )
    }

    @Test
    fun backIsHandledOnlyWithHistory() {
        assertFalse("no session yet", controller.goBack())
        controller.submit("one.example")
        assertFalse(controller.goBack())
        controller.submit("two.example")

        assertTrue(controller.goBack())
        assertEquals("https://one.example", engine.session.state.value.url)
    }

    @Test
    fun theTierChoosesDesktopOrMobileSitesWithoutReloading() {
        controller.onTierChanged(LayoutTier.Expanded)
        val session = controller.openSession()
        assertTrue("a session opened in the Expanded tier starts in desktop mode", session.state.value.desktopMode)

        controller.onTierChanged(LayoutTier.Compact)
        assertFalse(session.state.value.desktopMode)
        assertEquals(0, engine.session.desktopReloads)
    }

    @Test
    fun aFoldKeepsThePagesLayoutUntilTheNextNavigation() {
        controller.submit("example.com")
        val session = engine.session

        controller.onTierChanged(LayoutTier.Expanded)
        assertFalse("the page on screen is still the mobile one", session.state.value.desktopMode)
        assertTrue(session.requestedDesktopMode)
        assertEquals(0, session.desktopReloads)

        controller.submit("example.org")
        assertTrue(session.state.value.desktopMode)
    }

    @Test
    fun afterAFoldTheMenuSwitchesThePageItShows() {
        controller.submit("example.com")
        controller.onTierChanged(LayoutTier.Expanded)

        // The page is mobile, so "Desktop site" is unchecked and asks for desktop in one tap.
        controller.toggleDesktopMode()
        assertTrue(engine.session.state.value.desktopMode)
        assertEquals(1, engine.session.desktopReloads)
    }

    @Test
    fun theMenusChoiceWinsOverTheTier() {
        controller.submit("example.com")
        controller.toggleDesktopMode()
        assertTrue(engine.session.state.value.desktopMode)
        assertEquals("the menu reloads the page in the new mode", 1, engine.session.desktopReloads)

        controller.onTierChanged(LayoutTier.Compact)
        assertTrue(engine.session.state.value.desktopMode)
    }

    @Test
    fun debugOptionsChangeLive() {
        assertEquals(DebugOptions(RenderBackend.TextureView, TierOverride.Auto), controller.debug.value)
        controller.setRenderBackend(RenderBackend.SurfaceView)
        controller.setTierOverride(TierOverride.ForceExpanded)
        assertEquals(DebugOptions(RenderBackend.SurfaceView, TierOverride.ForceExpanded), controller.debug.value)
    }

    @Test
    fun reloadAndStopReachTheSession() {
        controller.reload()
        controller.stop()
        controller.submit("example.com")
        controller.stop()
        controller.reload()
        assertEquals(1, engine.session.stops)
        assertEquals(1, engine.session.reloads)
    }
}
