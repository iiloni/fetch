package org.iloni.fetch.core.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AddressResolverTest {
    private val template = "https://search.example/?q=%s"

    private fun resolve(input: String) = AddressResolver.resolve(input, template)

    @Test
    fun blankInputLoadsNothing() {
        assertNull(resolve(""))
        assertNull(resolve("   "))
    }

    @Test
    fun urlsWithAWebSchemeLoadAsTyped() {
        assertEquals("https://example.com/a?b=c", resolve("https://example.com/a?b=c"))
        assertEquals("http://example.com", resolve("  http://example.com "))
        assertEquals("about:config", resolve("about:config"))
    }

    @Test
    fun bareHostsGetHttps() {
        assertEquals("https://example.com", resolve("example.com"))
        assertEquals("https://sub.example.co.uk/path#x", resolve("sub.example.co.uk/path#x"))
        assertEquals("https://example.com:8443/", resolve("example.com:8443/"))
        assertEquals("https://münchen.de/karte", resolve("münchen.de/karte"))
    }

    @Test
    fun spacesInAPastedWebUrlAreEncoded() {
        assertEquals("https://example.com/a%20b/c", resolve("https://example.com/a b/c"))
    }

    @Test
    fun localAddressesGetHttp() {
        assertEquals("http://localhost:8080", resolve("localhost:8080"))
        assertEquals("http://192.168.1.10/admin", resolve("192.168.1.10/admin"))
        assertEquals("http://devbox:3000/", resolve("devbox:3000/"))
    }

    @Test
    fun everythingElseIsASearch() {
        assertEquals("https://search.example/?q=kotlin+flows", resolve("kotlin flows"))
        assertEquals("https://search.example/?q=fetch", resolve("fetch"))
        assertEquals("https://search.example/?q=c%2B%2B+%26+rust", resolve("c++ & rust"))
        assertEquals("https://search.example/?q=what+is+example.com", resolve("what is example.com"))
    }

    @Test
    fun scriptUrlsAreNeverLoaded() {
        assertEquals("https://search.example/?q=javascript%3Aalert%281%29", resolve("javascript:alert(1)"))
        assertEquals("https://search.example/?q=JavaScript%3Avoid%280%29", resolve("JavaScript:void(0)"))
    }

    @Test
    fun localAndInlineDocumentsAreNeverLoaded() {
        assertEquals("https://search.example/?q=data%3Atext%2Fhtml%2C%3Ch1%3Ehi", resolve("data:text/html,<h1>hi"))
        assertEquals("https://search.example/?q=file%3A%2F%2F%2Fsdcard%2Fx.html", resolve("file:///sdcard/x.html"))
    }
}
