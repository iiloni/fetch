package org.iloni.fetch.core.engine.gecko

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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

    private var stored: String? = null

    @OptIn(ExperimentalCoroutinesApi::class)
    private val recent =
        RecentTargets(CoroutineScope(UnconfinedTestDispatcher()), read = { stored }, write = { stored = it })

    @Test
    fun aPrivateTranslationPutsTheLastLanguagesBack() =
        runTest {
            stored = "de"
            recent.hold(TO_HEBREW)
            // The one before, which a page loaded again for this one still has.
            recent.putBack(LanguagePair("es", "en"))
            stored = "de,he"
            recent.putBack(TO_HEBREW)
            assertEquals("de", stored)

            stored = "de,he"
            recent.putBack()
            assertEquals("what regular browsing did since stays", "de,he", stored)
        }

    @Test
    fun aLanguageTranslatedToElsewhereIsTheLatestOfThree() =
        runTest {
            recent.note("de")
            assertEquals("de", stored)
            stored = "de,he,fr"
            recent.note("he")
            assertEquals("de,fr,he", stored)
            recent.note("es")
            assertEquals("fr,he,es", stored)
        }

    @Test
    fun whatRegularBrowsingAddsMeanwhileStays() =
        runTest {
            stored = "de"
            recent.hold(TO_HEBREW)
            stored = "de,he,fr"
            recent.putBack()
            assertEquals("de,fr", stored)
        }

    @Test
    fun oneLanguageAfterAnotherLeavesNeither() =
        runTest {
            recent.hold(TO_HEBREW)
            recent.hold(LanguagePair("es", "fr"))
            // The first was called off, and came all the same.
            stored = "he"
            recent.putBack(TO_HEBREW)
            assertNull(stored)
            stored = "fr"
            recent.putBack(LanguagePair("es", "fr"))
            assertNull(stored)
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun andForgetsThemIfTheyCannotBeRead() =
        runTest {
            stored = "de"
            val recent =
                RecentTargets(
                    CoroutineScope(UnconfinedTestDispatcher()),
                    read = { error("no answer") },
                    write = { stored = it },
                )
            recent.hold(TO_HEBREW)
            recent.putBack()
            assertNull(stored)
        }

    private companion object {
        val TO_HEBREW = LanguagePair("es", "he")
    }
}
