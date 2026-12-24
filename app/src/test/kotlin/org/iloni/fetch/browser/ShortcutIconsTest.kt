package org.iloni.fetch.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortcutIconsTest {
    private fun finds(
        shortcut: String,
        page: String,
    ) = page in shortcutIconOrigins(shortcut)

    @Test
    fun aShortcutsOwnAddressComesFirst() {
        assertEquals(
            listOf(
                "http://example.com",
                "https://example.com",
                "https://www.example.com",
                "https://m.example.com",
            ),
            shortcutIconOrigins("http://Example.com/start?q=1"),
        )
        assertEquals("https://www.example.com", shortcutIconOrigins("https://www.example.com/").first())
    }

    @Test
    fun aSiteIsFoundWhereItSendsItsVisitors() {
        assertTrue("to https", finds("http://example.com/", "https://example.com"))
        assertTrue("to www.", finds("https://example.com/", "https://www.example.com"))
        assertTrue("both at once", finds("http://example.com/", "https://www.example.com"))
        assertTrue("away from www.", finds("https://www.example.com/", "https://example.com"))
        assertTrue("to its pages for phones", finds("https://www.example.com/", "https://m.example.com"))
        assertTrue("of a subdomain", finds("https://docs.example.com/", "https://www.docs.example.com"))
    }

    @Test
    fun anotherSitesIconIsNeverTaken() {
        assertFalse("the domain above", finds("https://docs.example.com/", "https://example.com"))
        assertFalse("a sibling", finds("https://docs.example.com/", "https://www.example.com"))
        assertFalse("one named m", finds("https://m.example.com/", "https://example.com"))
        assertFalse("an insecure page", finds("https://example.com/", "http://example.com"))
        assertEquals(
            "a port is a site of its own",
            listOf("http://example.com:8080"),
            shortcutIconOrigins("http://example.com:8080/"),
        )
        assertFalse("nothing is left of www.com", finds("https://www.com/", "https://com"))
    }

    @Test
    fun whatIsNoSiteHasNoIcon() {
        for (url in listOf("", "about:blank", "example.com", "ftp://example.com/")) {
            assertEquals(url, emptyList<String>(), shortcutIconOrigins(url))
        }
    }
}
