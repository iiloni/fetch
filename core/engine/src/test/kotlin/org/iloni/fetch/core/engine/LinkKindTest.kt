package org.iloni.fetch.core.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkKindTest {
    @Test
    fun theWebIsHttpAndHttps() {
        for (uri in listOf("https://example.com/", "http://example.com", "HTTPS://EXAMPLE.COM")) {
            assertEquals(uri, LinkKind.Web, LinkKind.of(uri))
        }
    }

    @Test
    fun localAndEngineAddressesNeverLeaveTheEngine() {
        val engine =
            listOf(
                "about:blank",
                "about:config",
                "data:text/html,<b>hi</b>",
                "blob:https://example.com/1234",
                "javascript:alert(1)",
                "JavaScript:alert(1)",
                "file:///sdcard/Download/x.html",
                "content://media/external/1",
                "moz-extension://abc/popup.html",
                "resource://gre/x",
                "view-source:https://example.com",
                "wss://example.com/socket",
                // No scheme at all is the engine's to reject.
                "example.com",
                "",
                "1password://not-a-scheme-start",
            )
        for (uri in engine) assertEquals(uri, LinkKind.Engine, LinkKind.of(uri))
    }

    @Test
    fun everyOtherSchemeIsForApps() {
        val external =
            listOf(
                "mailto:someone@example.com",
                "tel:+15551234567",
                "sms:+15551234567",
                "geo:0,0?q=coffee",
                "market://details?id=org.example",
                "intent://scan/#Intent;scheme=zxing;package=com.example;end",
                "zoommtg://zoom.us/join?confno=1",
                "spotify:track:1",
            )
        for (uri in external) assertEquals(uri, LinkKind.External, LinkKind.of(uri))
    }

    @Test
    fun wildcardHostsCoverSubdomainsOnly() {
        assertTrue(hostMatches("example.com", "example.com"))
        assertTrue(hostMatches("Example.COM", "example.com"))
        assertFalse(hostMatches("example.com", "www.example.com"))
        assertTrue(hostMatches("*.example.com", "www.example.com"))
        assertTrue(hostMatches("*.example.com", "a.b.example.com"))
        assertFalse("like Android's intent filters", hostMatches("*.example.com", "example.com"))
        assertFalse(hostMatches("*.example.com", "badexample.com"))
        assertFalse(hostMatches("*.example.com", "example.com.evil.test"))
    }

    @Test
    fun browsersAndFetchItselfAreNeverAppLinkCandidates() {
        val candidates =
            appLinkCandidates(
                handlers = listOf("com.android.chrome", "com.example.app", "org.iloni.fetch.dev", "com.example.app"),
                browsers = setOf("com.android.chrome", "org.mozilla.firefox"),
                ownPackage = "org.iloni.fetch.dev",
            )
        assertEquals(listOf("com.example.app"), candidates)
    }

    @Test
    fun schemesAreReadOnlyFromTheStart() {
        assertEquals("https", schemeOf("HTTPS://example.com"))
        assertEquals("view-source", schemeOf("view-source:https://example.com"))
        assertEquals("web+app", schemeOf("web+app:thing"))
        assertNull(schemeOf("example.com"))
        assertNull(schemeOf(":nothing"))
        assertNull(schemeOf("1abc:x"))
        assertNull(schemeOf("a b:c"))
    }

    @Test
    fun aSiteIsItsHostWithoutWwwCredentialsOrPort() {
        assertEquals("example.com", webSiteOf("https://www.example.com/path?q=1#x"))
        assertEquals("example.com", webSiteOf("https://user:pw@Example.com:8443/"))
        assertEquals("m.example.com", webSiteOf("http://m.example.com"))
        assertEquals("[::1]", webSiteOf("http://[::1]:8080/"))
        assertNull(webSiteOf("mailto:someone@example.com"))
        assertNull(webSiteOf("https://"))
    }
}
