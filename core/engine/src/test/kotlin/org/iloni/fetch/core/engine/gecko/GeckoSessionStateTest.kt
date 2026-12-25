package org.iloni.fetch.core.engine.gecko

import org.iloni.fetch.core.engine.EngineSessionState
import org.iloni.fetch.core.engine.ExternalApps
import org.iloni.fetch.core.engine.RenderBackend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.HistoryDelegate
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
    fun aPageLoadingAgainKeepsItsTitleUntilItGivesOne() {
        val again = loaded.pageStarted(loaded.url, desktopMode = false)
        assertEquals("Example", again.title)
        assertEquals("not come to its title yet", "Example", again.titled("").title)
        assertEquals("New", again.titled("New").title)
        assertEquals("a page may clear its title", "", loaded.titled("").title)
        assertEquals("it loaded without one after all", "", again.pageStopped(keepTitle = false).title)
        assertEquals("Example", again.pageStopped(keepTitle = true).title)
    }

    @Test
    fun aPagePaintsOnceForItsSession() {
        val painted = loaded.copy(hasPainted = true)
        assertTrue(
            "the old page shows until the next paints",
            painted.pageStarted("https://b.example/", false).hasPainted,
        )
        assertFalse("a new process starts from nothing", painted.contentProcessGone().hasPainted)
    }

    @Test
    fun aCaptureOfALostSurfaceIsNoPicture() {
        assertTrue("clear", isEmptyCapture(IntArray(8)))
        assertTrue("black", isEmptyCapture(IntArray(8) { 0xFF000000.toInt() }))
        assertFalse(isEmptyCapture(IntArray(8) { if (it == 3) 0xFFEEEEEE.toInt() else 0xFF000000.toInt() }))
        assertFalse("a dark page", isEmptyCapture(IntArray(8) { 0xFF1A1512.toInt() }))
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
        val gone =
            loaded
                .copy(
                    isLoading = true,
                    canGoForward = true,
                    isFullScreen = true,
                    isCapturing = true,
                ).contentProcessGone()

        assertEquals("the address stays, to reload", loaded.url, gone.url)
        assertFalse(gone.isLoading)
        assertFalse("back must not be offered by an empty session", gone.canGoBack)
        assertFalse(gone.canGoForward)
        assertFalse(gone.isSecure)
        assertFalse(gone.isFullScreen)
        assertFalse(gone.isCapturing)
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
    fun linksForANewWindowOpenInANewTabOnlyWithAUserGesture() {
        val web = "https://example.com/"

        fun decide(
            target: Int,
            gesture: Boolean,
            uri: String = web,
        ) = loadDecision(LinkRequest(uri, target = target, hasUserGesture = gesture), ExternalApps.None)

        assertEquals(LoadDecision.Allow, decide(NavigationDelegate.TARGET_WINDOW_CURRENT, false))
        assertEquals(LoadDecision.Allow, decide(NavigationDelegate.TARGET_WINDOW_NONE, true))
        assertEquals(LoadDecision.OpenInNewTab(web), decide(NavigationDelegate.TARGET_WINDOW_NEW, true))
        assertEquals(
            LoadDecision.OpenInNewTab("HTTP://example.com"),
            decide(NavigationDelegate.TARGET_WINDOW_NEW, true, "HTTP://example.com"),
        )
        assertEquals("a pop-up", LoadDecision.Deny, decide(NavigationDelegate.TARGET_WINDOW_NEW, false))
    }

    @Test
    fun aNewWindowNeverCarriesAPageIntoALocalDocument() {
        for (uri in listOf("file:///sdcard/x.html", "data:text/html,<h1>hi", "javascript:alert(1)", "about:config")) {
            val request = LinkRequest(uri, target = NavigationDelegate.TARGET_WINDOW_NEW, hasUserGesture = true)
            assertEquals(uri, LoadDecision.Deny, loadDecision(request, ExternalApps.None))
        }
    }

    @Test
    fun anEmptyWindowNeedsTheUsersTouch() {
        for (uri in listOf("", "about:blank")) {
            fun decide(gesture: Boolean) =
                loadDecision(
                    LinkRequest(uri, target = NavigationDelegate.TARGET_WINDOW_NEW, hasUserGesture = gesture),
                    ExternalApps.None,
                )
            assertEquals(uri, LoadDecision.OpenEmptyWindow, decide(gesture = true))
            assertEquals("a pop-up", LoadDecision.Deny, decide(gesture = false))
        }
    }

    @Test
    fun anEmptyWindowGoesToTheWebAlone() {
        for (gesture in listOf(true, false)) {
            fun decide(uri: String) = emptyWindowDecision(LinkRequest(uri, hasUserGesture = gesture), ExternalApps.None)
            // The answer may take longer than the user's touch counts.
            assertEquals(LoadDecision.OpenInNewTab("https://example.com/"), decide("https://example.com/"))
            assertEquals("still empty", LoadDecision.Allow, decide("about:blank"))
            val documents =
                listOf(
                    "file:///sdcard/x.html",
                    "data:text/html,<h1>hi",
                    "javascript:alert(1)",
                    "about:config",
                    "blob:https://example.com/1",
                )
            for (uri in documents) assertEquals(uri, LoadDecision.Deny, decide(uri))
            assertEquals("no app takes it", LoadDecision.Deny, decide("mailto:me@example.com"))
        }
    }

    @Test
    fun onlyTopLevelPagesOfRegularSessionsAreVisits() {
        val top = HistoryDelegate.VISIT_TOP_LEVEL
        val url = "https://example.com/"
        assertEquals(url, visitToRecord(url, null, top, isPrivate = false))
        assertEquals(url, visitToRecord(url, null, top or HistoryDelegate.VISIT_REDIRECT_TEMPORARY, isPrivate = false))
        assertNull("private", visitToRecord(url, null, top, isPrivate = true))
        assertNull("a frame", visitToRecord(url, null, 0, isPrivate = false))
        assertNull("an error page", visitToRecord(url, null, top or HistoryDelegate.VISIT_UNRECOVERABLE_ERROR, false))
        assertNull("a redirect", visitToRecord(url, null, top or HistoryDelegate.VISIT_REDIRECT_SOURCE, false))
        assertNull(visitToRecord(url, null, top or HistoryDelegate.VISIT_REDIRECT_SOURCE_PERMANENT, false))
        assertNull("blank", visitToRecord("about:blank", null, top, isPrivate = false))
        assertNull(visitToRecord("data:text/html,hi", null, top, isPrivate = false))
        assertNull("a reload", visitToRecord(url, url, top, isPrivate = false))
        assertEquals(url, visitToRecord(url, "https://example.com/before", top, isPrivate = false))
    }

    @Test
    fun aRestoredSessionShowsWhereItIsGoingAtOnce() {
        val restored = EngineSessionState(isPrivate = false).restored("https://saved.example/", "Saved", true, false)
        assertEquals("https://saved.example/", restored.url)
        assertEquals("Saved", restored.title)
        assertFalse("not the new tab page", restored.isBlank)
        assertTrue(restored.isLoading)
        assertTrue(restored.canGoBack)
        assertFalse(restored.canGoForward)
        assertFalse("security is the page's to report", restored.isSecure)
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
    fun clippingIsWhatTheBarDoesNotShowOfItself() {
        assertEquals("the whole bar", 0, verticalClipping(visible = 431, max = 431))
        assertEquals("collapsed", -179, verticalClipping(visible = 252, max = 431))
        assertEquals("gone", -431, verticalClipping(visible = 0, max = 431))
    }

    @Test
    fun onlyAHardRefreshGoesPastEveryCache() {
        assertEquals(GeckoSession.LOAD_FLAGS_NONE, reloadFlags(bypassCache = false))
        assertEquals(
            GeckoSession.LOAD_FLAGS_BYPASS_CACHE or GeckoSession.LOAD_FLAGS_BYPASS_PROXY,
            reloadFlags(bypassCache = true),
        )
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
