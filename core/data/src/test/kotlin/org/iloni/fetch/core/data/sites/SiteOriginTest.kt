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
    }

    @Test
    fun urlsWithoutAHostHaveNoOrigin() {
        assertNull(siteOrigin("about:blank"))
        assertNull(siteOrigin("data:text/plain,hi"))
        assertNull(siteOrigin("example.com"))
        assertNull(siteOrigin("not a url"))
    }
}
