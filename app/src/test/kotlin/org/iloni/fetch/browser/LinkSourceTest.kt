package org.iloni.fetch.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkSourceTest {
    private val source = LinkSource("one", "https://news.example/story")

    @Test
    fun aLinkIsItsPagesWhileThatShows() {
        assertTrue(source.isStillAt("https://news.example/story", OTHER))
        assertTrue("further down the same page", source.isStillAt("https://news.example/story#more", OTHER))
    }

    @Test
    fun aLinkWithinItsSiteIsStillOneOnAnotherPageThere() {
        assertTrue(source.isStillAt("https://news.example/next", "https://news.example/account"))
    }

    @Test
    fun aLinkNeverPassesForAnotherPages() {
        assertFalse("the page it leads to a site from is gone", source.isStillAt("https://news.example/next", OTHER))
        assertFalse("the tab has gone to the link's own site", source.isStillAt("https://other.example/", OTHER))
        assertFalse(source.isStillAt("https://other.example/", "https://news.example/account"))
        assertFalse(source.isStillAt("http://news.example/story", "https://news.example/account"))
        assertFalse(source.isStillAt("about:blank", OTHER))
    }

    @Test
    fun aPageThatCannotBeNamedIsNowhere() {
        assertFalse(LinkSource("one", null).isStillAt("https://news.example/story", OTHER))
        assertFalse(LinkSource.Unknown.isStillAt("", OTHER))
    }

    private companion object {
        const val OTHER = "https://other.example/"
    }
}
