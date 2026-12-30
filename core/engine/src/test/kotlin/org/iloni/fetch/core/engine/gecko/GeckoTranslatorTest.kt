package org.iloni.fetch.core.engine.gecko

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.engine.DownloadedLanguage
import org.iloni.fetch.core.engine.LanguagePair
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GeckoTranslatorTest {
    @Test
    fun aLanguageCountsWithTheDirectionItHas() =
        runTest {
            val models = listOf(ModelState("es", 60, false), ModelState("de", 70, true), ModelState("fr", 80, false))
            val missing =
                mapOf(
                    LanguagePair("en", "es") to 25L,
                    LanguagePair("fr", "en") to 50L,
                    LanguagePair("en", "fr") to 30L,
                )
            assertEquals(
                listOf(DownloadedLanguage("es", 35), DownloadedLanguage("de", 70)),
                downloadedLanguages(models, own = null) { missing[it] ?: 0 },
            )
        }

    @Test
    fun whereFetchIsNotInEnglishItsOwnLanguageStandsForEnglishs() =
        runTest {
            // Spanish is listed with the 40 between English and Hebrew, which are not all there.
            val models = listOf(ModelState("en", 40, false), ModelState("es", 100, false))
            val own = ownLanguage(listOf("en", "es", "he"), models)
            assertEquals("he", own)
            val missing = mapOf(LanguagePair("he", "en") to 15L, LanguagePair("en", "es") to 60L)
            assertEquals(
                listOf(DownloadedLanguage("he", 25)),
                downloadedLanguages(models, own) { missing[it] ?: 0 },
            )
            assertEquals(
                "once they are, they count no more",
                listOf(DownloadedLanguage("he", 40), DownloadedLanguage("es", 60)),
                downloadedLanguages(listOf(ModelState("en", 40, true), ModelState("es", 60, true)), own) { 0 },
            )
        }

    @Test
    fun inEnglishThereIsNoOther() = assertNull(ownLanguage(listOf("en", "es"), listOf(ModelState("es", 60, false))))

    @Test
    fun aPrivateTranslationPutsTheLastLanguagesBack() =
        runTest {
            var stored: String? = "de"
            val recent = RecentTargets(read = { stored }, write = { stored = it })
            recent.hold()
            stored = "de,he"
            recent.putBack(isLast = false)
            assertEquals("de", stored)
            // The engine notes it again once it has loaded the page anew.
            stored = "de,he"
            recent.putBack(isLast = true)
            assertEquals("de", stored)

            stored = "de,fr"
            recent.putBack(isLast = true)
            assertEquals("what regular browsing did since stays", "de,fr", stored)
        }

    @Test
    fun andForgetsThemIfTheyCannotBeRead() =
        runTest {
            var stored: String? = "de"
            val recent = RecentTargets(read = { error("no answer") }, write = { stored = it })
            recent.hold()
            recent.putBack(isLast = true)
            assertNull(stored)
        }
}
