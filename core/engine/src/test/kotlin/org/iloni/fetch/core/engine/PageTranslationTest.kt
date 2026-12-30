package org.iloni.fetch.core.engine

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

/** Telling languages apart as pages, phones and the translator each write them. */
@RunWith(AndroidJUnit4::class)
class PageTranslationTest {
    private val codes = listOf("de", "en", "es", "he", "zh-Hans", "zh-Hant")

    private fun languages(vararg preferred: String) = TranslationLanguages(codes, codes, preferred.toList())

    @Test
    fun aRegionIsStillTheSameLanguage() {
        assertEquals("es", closestLanguage("es-MX", codes))
        assertEquals("en", closestLanguage("en-US", codes))
        assertNull(closestLanguage("tlh", codes))
    }

    @Test
    fun chineseGoesByItsScript() {
        assertEquals("zh-Hans", closestLanguage("zh-CN", codes))
        assertEquals("zh-Hant", closestLanguage("zh-TW", codes))
        assertFalse(isSameLanguage("zh-CN", "zh-TW"))
        assertTrue(isSameLanguage("zh", "zh-Hans"))
    }

    @Test
    fun aPageIsTranslatedToTheUsersFirstLanguageThatIsNotItsOwn() {
        assertEquals("en", languages("en-US", "he-IL").targetFor("es"))
        assertEquals("he", languages("en-US", "he-IL").targetFor("en"))
        assertEquals("en", languages("en-US").targetFor(null))
        assertNull(languages("en-US").targetFor("en-GB"))
        assertEquals("one it cannot do is passed over", "de", languages("tlh", "de").targetFor("es"))
    }

    @Test
    fun namesAreInTheReadersLanguage() {
        assertEquals("Spanish", languageName("es", Locale.ENGLISH))
        assertEquals("Español", languageName("es", Locale.forLanguageTag("es")))
    }
}
