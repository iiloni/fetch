package org.iloni.fetch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which address is taken from text that another app shares. */
class SharedLinkTest {
    private fun assertLink(
        expected: String?,
        text: String,
    ) = assertEquals(text, expected, firstWebLink(text))

    @Test
    fun aLinkAloneIsTakenAsItIs() {
        for (link in listOf(
            "https://example.com",
            "http://example.com/a?b=c&d=%20e#f",
            "HTTPS://Example.com/",
            "https://youtu.be/ab-c_",
            "http://[::1]:8080/",
            "https://münchen.example/straße",
            "https://en.wikipedia.org/wiki/Fetch_(folklore)",
            "https://en.wikipedia.org/wiki/Apple_Inc.",
            "https://example.com/wiki/Jeopardy!",
            "https://fa.wikipedia.org/wiki/\u0645\u06CC\u200C\u062E\u0648\u0627\u0647\u0645",
        )) {
            assertLink(link, link)
            assertLink(link, " $link\n")
        }
    }

    @Test
    fun theFirstLinkIsTakenOutOfTheTextAroundIt() {
        assertLink("https://one.example/", "Look at this: https://one.example/ and http://two.example/")
        assertLink("https://one.example/", "A title\nhttps://one.example/\n\nSent from an app")
        for (before in listOf("Look:", "Read more...", "Great article.", "-")) {
            assertLink("https://one.example/", before + "https://one.example/")
        }
        for (mark in listOf("*", "**", "_", "~~")) {
            assertLink("https://one.example", "$mark" + "https://one.example" + "$mark")
            assertLink("https://one.example", "See $mark" + "https://one.example" + "$mark.")
        }
        assertLink("https://one.example/a_", "See https://one.example/a_")
        assertLink("https://one.example/", "看https://one.example/，很好")
        assertLink("https://one.example/", "http:// is not one, https://one.example/ is")
    }

    @Test
    fun whatEndsTheSentenceIsLeftOut() {
        for (after in listOf(
            ".",
            ",",
            "!",
            "?",
            ":",
            ";",
            "...",
            "…",
            ")",
            ").",
            ".)",
            "]",
            "\"",
            "”",
            "’",
            ">",
            "。",
            "）",
        )) {
            assertLink("https://example.com/a", "See https://example.com/a$after")
        }
        assertLink("https://example.com/a", "[A page](https://example.com/a), read it")
        assertLink("https://example.com/a_(b)", "(see https://example.com/a_(b)).")
    }

    @Test
    fun onlyWebLinksAreTaken() {
        for (text in listOf(
            "",
            "Just some words",
            "example.com",
            "javascript:alert(1)",
            "file:///data/data/org.iloni.fetch/databases/fetch.db",
            "content://downloads/1",
            "intent://scan/#Intent;scheme=zxing;end",
            "about:config",
            "xhttps://example.com",
            "git+https://example.com",
            "https://",
            "https://...",
            "https:///etc/hosts",
            "https:example.com",
        )) {
            assertNull(text, firstWebLink(text))
        }
    }

    @Test
    fun invisibleCharactersEndALink() {
        assertLink("https://example.com/", "https://example.com/\u202Egpj.exe")
        assertLink("https://example.com/", "https://example.com/\u0000javascript:alert(1)")
        assertLink("https://example.com/", "https://example.com/\u200B")
        assertLink("https://example.com/", "https://example.com/\u200D")
    }

    @Test(timeout = 10_000)
    fun aVeryLongTextIsReadOnce() {
        val many = 500_000
        assertLink(null, "http:///".repeat(many / 8))
        assertLink("https://example.com/", "https://example.com/" + ")".repeat(many))
        assertLink("https://example.com/", "See https://example.com/" + ".".repeat(many))
        val nested = "https://example.com/" + "(".repeat(many) + ")".repeat(many)
        assertLink(nested, nested)
    }
}
