package org.iloni.fetch.core.engine

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PageLinkTest {
    @Test
    fun aWebLinkKeepsItsAddressTextAndPlace() {
        val link = pageLinkOf(" https://example.com/a ", "  Read\n   more ", 12f, 34f)!!
        assertEquals("https://example.com/a", link.url)
        assertEquals("Read more", link.text)
        assertEquals(12f, link.x)
        assertEquals(34f, link.y)
        assertTrue(link.isWeb)
    }

    @Test
    fun aLinkForAnotherAppIsNoPage() {
        assertFalse(pageLinkOf("mailto:someone@example.com", null)!!.isWeb)
    }

    @Test
    fun whatOnlyThePageItselfCanFollowIsNoLink() {
        for (uri in listOf(
            null,
            "",
            "  ",
            "javascript:alert(1)",
            "data:text/html,x",
            "blob:https://example.com/1",
            "file:///a",
        )) {
            assertNull("$uri", pageLinkOf(uri, "text"))
        }
    }

    @Test
    fun aWholeArticleInALinkIsCutShort() {
        assertEquals(200, pageLinkOf("https://example.com/", "word ".repeat(500))!!.text.length)
    }
}
