package org.iloni.fetch.core.engine.gecko

import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.core.engine.EngineNavigation
import org.iloni.fetch.core.engine.ExternalApps
import org.iloni.fetch.core.engine.ExternalLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.GeckoSession.NavigationDelegate

@RunWith(AndroidJUnit4::class)
class LoadDecisionTest {
    /** Every web link has an app, and every other scheme opens; records what was asked. */
    private class AllApps : ExternalApps {
        val asked = mutableListOf<String>()

        override fun forWebLink(url: String): ExternalLink = link(url, fallback = url).also { asked += url }

        override fun forExternalLink(uri: String): ExternalLink = link(uri, fallback = null).also { asked += uri }

        fun link(
            uri: String,
            fallback: String?,
        ) = ExternalLink(uri, Intent(Intent.ACTION_VIEW, Uri.parse(uri)), fallback)
    }

    private val apps = AllApps()

    private fun decide(
        uri: String,
        gesture: Boolean = true,
        direct: Boolean = false,
        trigger: String? = "https://news.example/",
        target: Int = NavigationDelegate.TARGET_WINDOW_CURRENT,
    ) = loadDecision(LinkRequest(uri, trigger, target, gesture, direct), apps)

    @Test
    fun aLinkIsThePagesOnlyFromItsOwnOrigin() {
        val page = "https://news.example/story"

        fun pageOf(trigger: String?) = LinkRequest("https://video.example/", triggerUri = trigger).pageUrl(page)
        assertEquals(page, pageOf(page))
        assertEquals(
            "another address of the site's, as a script can give the page",
            page,
            pageOf("https://news.example/"),
        )
        assertNull("a frame of another site", pageOf("https://advert.example/"))
        assertNull("another scheme or port is another origin", pageOf("http://news.example/story"))
        assertNull(pageOf("https://news.example:8443/story"))
        assertNull("one that is kept apart from every site", pageOf(null))
        assertNull(LinkRequest("https://video.example/", triggerUri = "about:blank").pageUrl("about:blank"))
    }

    @Test
    fun aFollowedLinkToAnAppSchemeOpensTheApp() {
        val decision = decide("mailto:someone@example.com")
        assertTrue(decision is LoadDecision.OpenApp)
        assertEquals("mailto:someone@example.com", (decision as LoadDecision.OpenApp).link.uri)
    }

    @Test
    fun aPageCannotStartAnAppOnItsOwn() {
        assertEquals(LoadDecision.Deny, decide("intent://x/#Intent;scheme=custom;end", gesture = false))
        assertEquals(LoadDecision.Deny, decide("market://details?id=x", gesture = false, trigger = null))
    }

    @Test
    fun anAppSchemeNoAppAcceptsOpensNothing() {
        val decision = loadDecision(LinkRequest("zoommtg://join", hasUserGesture = true), ExternalApps.None)
        assertEquals(LoadDecision.Deny, decision)
    }

    @Test
    fun aFollowedLinkToAnotherSiteOpensTheAppThatOwnsIt() {
        val decision = decide("https://video.example/watch?v=1")
        assertTrue(decision is LoadDecision.OpenApp)
    }

    @Test
    fun followingLinksWithinASiteStaysInFetch() {
        assertEquals(
            LoadDecision.Allow,
            decide("https://video.example/watch?v=2", trigger = "https://www.video.example/watch?v=1"),
        )
        assertTrue("the same host counts, not another subdomain", apps.asked.isEmpty())
        assertTrue(decide("https://m.video.example/", trigger = "https://video.example/") is LoadDecision.OpenApp)
    }

    @Test
    fun whatFetchLoadsItselfIsNeverHandedOut() {
        // A typed address, a restored tab or a link another app sent: no ping-pong.
        assertEquals(LoadDecision.Allow, decide("https://video.example/", direct = true, trigger = null))
        assertEquals(LoadDecision.Deny, decide("mailto:someone@example.com", direct = true))
        assertTrue(apps.asked.isEmpty())
    }

    @Test
    fun aLoadWithoutAGestureStaysInTheTab() {
        assertEquals(LoadDecision.Allow, decide("https://video.example/", gesture = false))
        assertTrue(apps.asked.isEmpty())
    }

    @Test
    fun aNewWindowLinkAnAppOwnsOpensTheAppRatherThanATab() {
        val decision = decide("https://video.example/", target = NavigationDelegate.TARGET_WINDOW_NEW)
        assertTrue(decision is LoadDecision.OpenApp)

        val noApps =
            loadDecision(
                LinkRequest(
                    "https://video.example/",
                    target = NavigationDelegate.TARGET_WINDOW_NEW,
                    hasUserGesture = true,
                ),
                ExternalApps.None,
            )
        assertEquals(LoadDecision.OpenInNewTab("https://video.example/"), noApps)
    }

    @Test
    fun aSignInAtASiteAnAppOwnsStaysInFetch() {
        val uri = "https://video.example/authorize?client_id=1&response_type=code"
        val signingIn = null.following(LinkRequest(uri, triggerUri = "https://news.example/"))
        for (target in listOf(NavigationDelegate.TARGET_WINDOW_CURRENT, NavigationDelegate.TARGET_WINDOW_NEW)) {
            val request = LinkRequest(uri, "https://news.example/", target, hasUserGesture = true)
            assertFalse(loadDecision(request, apps, signingIn) is LoadDecision.OpenApp)
            assertEquals(LoadDecision.OpenInNewTab(uri), emptyWindowDecision(request, apps, signingIn))
        }
        assertTrue(apps.asked.isEmpty())
        val mail = LinkRequest("mailto:help@video.example", hasUserGesture = true)
        assertTrue("only apps open these", loadDecision(mail, apps, signingIn) is LoadDecision.OpenApp)
    }

    @Test
    fun engineAddressesAreNeverOfferedToApps() {
        for (uri in listOf("about:blank", "javascript:void(0)", "data:text/html,x", "file:///sdcard/x")) {
            assertEquals(uri, LoadDecision.Allow, decide(uri))
        }
        assertTrue(apps.asked.isEmpty())
    }

    @Test
    fun onlyWebPagesHaveALayoutToChoose() {
        for (uri in listOf("about:blank", "javascript:void(0)", "data:text/html,x", "mailto:a@example.com")) {
            assertNull(uri, LinkRequest(uri, isDirectNavigation = true).toNavigation())
        }
        assertEquals(
            EngineNavigation("https://video.example/", isRedirect = true, hasUserGesture = true),
            LinkRequest("https://video.example/", hasUserGesture = true, isRedirect = true).toNavigation(),
        )
    }

    @Test
    fun beingSentOnIsNotTheUsersOwnNavigation() {
        val url = "https://video.example/"
        assertTrue(EngineNavigation(url, isDirect = true).isUserStarted)
        assertTrue(EngineNavigation(url, hasUserGesture = true).isUserStarted)
        assertFalse(EngineNavigation(url, hasUserGesture = true, isRedirect = true).isUserStarted)
        assertFalse(EngineNavigation(url).isUserStarted)
    }

    @Test
    fun aRedirectFromDesktopToMobileNamesTheMobileUserAgentUntilTheNextNavigation() {
        val redirect = EngineNavigation("https://video.example/", isRedirect = true)
        val link = EngineNavigation("https://video.example/", hasUserGesture = true)
        assertEquals(UserAgentOverride.Mobile, userAgentOverride(redirect, desktop = false, wasDesktop = true))
        assertEquals(UserAgentOverride.Keep, userAgentOverride(redirect, desktop = false, wasDesktop = false))
        assertEquals(UserAgentOverride.None, userAgentOverride(redirect, desktop = true, wasDesktop = false))
        assertEquals(UserAgentOverride.None, userAgentOverride(link, desktop = false, wasDesktop = true))
    }
}
