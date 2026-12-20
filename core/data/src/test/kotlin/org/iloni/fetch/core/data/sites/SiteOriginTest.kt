package org.iloni.fetch.core.data.sites

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SiteOriginTest {
    @Test
    fun originsAreLowercaseWithoutPathOrDefaultPort() {
        assertEquals("https://example.com", siteOrigin("HTTPS://Example.COM:443/a/b?c=d#e"))
        assertEquals("http://example.com", siteOrigin("http://example.com:80/"))
        assertEquals("http://localhost:8080", siteOrigin("http://localhost:8080/app"))
        assertEquals("https://example.com:8443", siteOrigin(" https://example.com:8443 "))
        assertEquals("https://example.com", siteOrigin("https://user:pass@example.com/"))
        assertEquals("http://[::1]:8080", siteOrigin("http://[::1]:8080/"))
        assertEquals("https://[::1]", siteOrigin("https://[::1]:443"))
    }

    @Test
    fun browserUrlsThatUriRejectsStillHaveAnOrigin() {
        assertEquals("https://my_host.example.com", siteOrigin("https://my_host.example.com/"))
        assertEquals("https://example.com", siteOrigin("https://example.com/search?q=a|b {c}"))
        assertEquals("https://xn--bcher-kva.example", siteOrigin("https://Bücher.example/"))
    }

    @Test
    fun urlsWithoutAHostHaveNoOrigin() {
        assertNull(siteOrigin("about:blank"))
        assertNull(siteOrigin("data:text/plain,hi"))
        assertNull(siteOrigin("example.com"))
        assertNull(siteOrigin("not a url"))
        assertNull(siteOrigin("https:///path"))
        assertNull(siteOrigin("https://example.com:99999/"))
    }
}
