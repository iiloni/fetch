package org.iloni.fetch.core.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.URLEncoder

class AddressResolverTest {
    private val template = "https://search.example/?q=%s"

    private fun resolve(input: String) = AddressResolver.resolve(input, template)

    private fun assertLoads(vararg inputs: String) = inputs.forEach { assertEquals("https://$it", resolve(it)) }

    private fun assertSearches(vararg inputs: String) =
        inputs.forEach {
            assertEquals("https://search.example/?q=${URLEncoder.encode(it, "UTF-8")}", resolve(it))
        }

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

    @Test
    fun namesWithoutAPublicSuffixAreSearches() {
        assertSearches("node.js", "main.kt", "index.html", "package.json", "notes.txt", "app.ts", "config.yaml")
        assertSearches("v1.2", "1.2.3", "Next.JS", "build.gradle.kts", "node.js?", "node.js#install", "node.js/docs")
        // `kt` is no suffix, though `org.iloni` might look like a host.
        assertSearches("org.iloni.fetch.kt", "node.js.")
    }

    @Test
    fun fileExtensionsThatAreTopLevelDomainsLoad() {
        assertLoads("README.md", "main.py", "lib.rs", "install.sh", "foo.bar")
    }

    @Test
    fun everyKindOfPublicSuffixLoads() {
        assertLoads("example.org", "EXAMPLE.COM", "example.com.", "example.dev/docs?q=a.js#b")
        // Suffixes of more than one label, on their own too.
        assertLoads("bbc.co.uk", "gov.uk", "iloni.github.io", "github.io")
        // A wildcard rule without one for the top-level domain itself, and its exception.
        assertLoads("shop.co.ck", "www.ck")
    }

    @Test
    fun internationalizedSuffixesLoad() {
        assertLoads("пример.рф", "xn--e1afmkfd.xn--p1ai", "EXAMPLE.XN--P1AI", "उदाहरण.भारत", "例子.公司.cn")
        assertSearches("пример.жс", "example.xn--zzzzzz")
    }

    @Test
    fun reservedAndLocalNamesLoad() {
        assertLoads("printer.local", "wiki.internal", "router.lan", "nas.home.arpa", "app.test", "one.example")
        assertLoads("pi.hole/admin", "server.localdomain/status")
    }

    @Test
    fun aPortOrTrailingSlashLoadsAnySuffix() {
        assertLoads("myserver.local:3000", "build.box42:8080/status", "node.js:3000")
        assertLoads("build.box42/", "build.box42/jobs/", "build.box42/?page=2", "build.box42/#/jobs")
        assertEquals("http://nas:8080", resolve("nas:8080"))
        // The slash has to end the path, not the query.
        assertSearches("node.js?path=/")
    }

    @Test
    fun explicitSchemesLoadAnySuffix() {
        listOf("https://node.js", "http://main.kt/x", "http://[::1]:8080/", "view-source:https://node.js").forEach {
            assertEquals(it, resolve(it))
        }
    }

    @Test
    fun ipv4AddressesNeedNoSuffix() {
        assertEquals("http://10.0.0.1", resolve("10.0.0.1"))
        assertEquals("http://127.0.0.1:5173/a.js", resolve("127.0.0.1:5173/a.js"))
        assertEquals("http://localhost/index.html", resolve("localhost/index.html"))
    }

    @Test
    fun selectedTextIsAlwaysSearched() {
        val template = "https://search.example/?q=%s"

        assertEquals("https://search.example/?q=example.com", AddressResolver.searchFor(" example.com\n", template))
        assertEquals("https://search.example/?q=two+lines", AddressResolver.searchFor("two\n\n  lines", template))
        assertNull(AddressResolver.searchFor(" \n ", template))
        val long = AddressResolver.searchFor("a".repeat(999) + "\uD83D\uDE00" + "b", template)
        assertEquals("https://search.example/?q=" + "a".repeat(999), long)
    }
}
