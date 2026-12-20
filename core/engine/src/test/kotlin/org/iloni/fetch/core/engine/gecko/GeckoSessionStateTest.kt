package org.iloni.fetch.core.engine.gecko

import org.iloni.fetch.core.engine.EngineSessionState
import org.iloni.fetch.core.engine.RenderBackend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mozilla.geckoview.GeckoSession.NavigationDelegate
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView

class GeckoSessionStateTest {
    private val loaded =
        EngineSessionState(
            url = "https://example.com/",
            title = "Example",
            isLoading = false,
            progress = 100,
            isSecure = true,
            canGoBack = true,
        )

    @Test
    fun aNewDocumentForgetsTheOldTitleAndSecurity() {
        val started = loaded.pageStarted("http://other.example/", desktopMode = false)

        assertEquals("http://other.example/", started.url)
        assertEquals("", started.title)
        assertTrue(started.isLoading)
        assertEquals(0, started.progress)
        assertFalse(started.isSecure)
        assertTrue("history is the navigation delegate's to change", started.canGoBack)
    }

    @Test
    fun aDocumentTakesTheModeItWasLoadedIn() {
        assertTrue(loaded.pageStarted("https://example.com/", desktopMode = true).desktopMode)
        assertFalse(
            loaded.copy(desktopMode = true).pageStarted("https://example.com/", desktopMode = false).desktopMode,
        )
    }

    @Test
    fun aCrashedPageKeepsOnlyItsAddress() {
        val gone = loaded.copy(isLoading = true, canGoForward = true, isFullScreen = true).contentProcessGone()

        assertEquals("the address stays, to reload", loaded.url, gone.url)
        assertFalse(gone.isLoading)
        assertFalse("back must not be offered by an empty session", gone.canGoBack)
        assertFalse(gone.canGoForward)
        assertFalse(gone.isSecure)
        assertFalse(gone.isFullScreen)
    }

    @Test
    fun aSameDocumentNavigationKeepsTheTitle() {
        val moved = loaded.locationChanged("https://example.com/#section")

        assertEquals("https://example.com/#section", moved.url)
        assertEquals("Example", moved.title)
        assertTrue(moved.isSecure)
    }

    @Test
    fun progressStaysInRangeAndStopCompletesIt() {
        val loading = loaded.pageStarted("https://example.com/next", desktopMode = false)

        assertEquals(40, loading.progressed(40).progress)
        assertEquals(100, loading.progressed(140).progress)
        assertEquals(0, loading.progressed(-5).progress)
        val stopped = loading.progressed(60).pageStopped()
        assertFalse(stopped.isLoading)
        assertEquals(100, stopped.progress)
    }

    @Test
    fun linksForANewWindowOpenHereOnlyWithAUserGesture() {
        val web = "https://example.com/"
        assertEquals(LoadDecision.Allow, loadDecision(NavigationDelegate.TARGET_WINDOW_CURRENT, false, web))
        assertEquals(LoadDecision.Allow, loadDecision(NavigationDelegate.TARGET_WINDOW_NONE, true, web))
        assertEquals(LoadDecision.OpenHere, loadDecision(NavigationDelegate.TARGET_WINDOW_NEW, true, web))
        assertEquals(
            LoadDecision.OpenHere,
            loadDecision(NavigationDelegate.TARGET_WINDOW_NEW, true, "HTTP://example.com"),
        )
        assertEquals(LoadDecision.Deny, loadDecision(NavigationDelegate.TARGET_WINDOW_NEW, false, web))
    }

    @Test
    fun aNewWindowNeverCarriesAPageIntoALocalDocument() {
        val target = NavigationDelegate.TARGET_WINDOW_NEW
        for (uri in listOf("file:///sdcard/x.html", "data:text/html,<h1>hi", "javascript:alert(1)", "about:config")) {
            assertEquals(uri, LoadDecision.Deny, loadDecision(target, hasUserGesture = true, uri = uri))
        }
    }

    @Test
    fun sessionsAskForTheLayoutTheirModeNeeds() {
        val mobile = GeckoEngineSession.sessionSettings(isPrivate = false, desktopMode = false)
        assertEquals(GeckoSessionSettings.USER_AGENT_MODE_MOBILE, mobile.userAgentMode)
        assertEquals(GeckoSessionSettings.VIEWPORT_MODE_MOBILE, mobile.viewportMode)
        assertFalse(mobile.usePrivateMode)
        assertTrue(mobile.useTrackingProtection)

        val desktop = GeckoEngineSession.sessionSettings(isPrivate = true, desktopMode = true)
        assertEquals(GeckoSessionSettings.USER_AGENT_MODE_DESKTOP, desktop.userAgentMode)
        assertEquals(GeckoSessionSettings.VIEWPORT_MODE_DESKTOP, desktop.viewportMode)
        assertTrue(desktop.usePrivateMode)
    }

    @Test
    fun onlyTheTextureViewBackendCanBeBlurred() {
        assertEquals(GeckoView.BACKEND_TEXTURE_VIEW, RenderBackend.TextureView.toGecko())
        assertEquals(GeckoView.BACKEND_SURFACE_VIEW, RenderBackend.SurfaceView.toGecko())
        assertTrue(RenderBackend.TextureView.supportsBackdropBlur)
        assertFalse(RenderBackend.SurfaceView.supportsBackdropBlur)
        assertEquals(RenderBackend.TextureView, RenderBackend.Default)
    }
}
