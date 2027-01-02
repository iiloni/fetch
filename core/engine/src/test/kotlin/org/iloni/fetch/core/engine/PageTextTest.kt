package org.iloni.fetch.core.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PageTextTest {
    @Test
    fun textWithinTheLimitIsKeptWhole() {
        val page = pageTextOf("  Hello there \n", language = "en", isArticle = true, maxChars = 11)

        assertEquals("Hello there", page.text)
        assertFalse(page.isCut)
    }

    @Test
    fun longerTextIsCutAndSaysSo() {
        val page = pageTextOf("Hello there", language = "en", isArticle = true, maxChars = 5)

        assertEquals("Hello", page.text)
        assertTrue(page.isCut)
    }

    @Test
    fun aCharacterIsNeverCutInHalf() {
        assertEquals("ab", pageTextOf("ab\uD83D\uDE00c", null, true, maxChars = 3).text)
        assertEquals("ab\uD83D\uDE00", pageTextOf("ab\uD83D\uDE00c", null, true, maxChars = 4).text)
    }

    @Test
    fun aBlankLanguageIsUnknown() {
        assertNull(pageTextOf("Hello", language = " ", isArticle = true, maxChars = 5).language)
    }

    @Test
    fun itsTextStaysOutOfLogs() {
        assertFalse("secret" in pageTextOf("secret", "en", true, 100).toString())
    }
}
