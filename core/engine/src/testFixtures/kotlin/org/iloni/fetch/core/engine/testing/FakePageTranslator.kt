package org.iloni.fetch.core.engine.testing

import kotlinx.coroutines.CompletableDeferred
import org.iloni.fetch.core.engine.DownloadedLanguage
import org.iloni.fetch.core.engine.LanguagePair
import org.iloni.fetch.core.engine.PageTranslator
import org.iloni.fetch.core.engine.TranslationException
import org.iloni.fetch.core.engine.TranslationLanguages
import org.iloni.fetch.core.engine.TranslationProblem

/** A [PageTranslator] that knows a few languages, each of which takes [SIZE] for either direction. */
class FakePageTranslator : PageTranslator {
    var known = TranslationLanguages(from = CODES, to = CODES, preferred = listOf("en-US"))

    /** What each call fails with, as offline; null while they work. */
    var problem: TranslationProblem? = null

    /** What [languages] waits for, when a test sets one. */
    var gate: CompletableDeferred<Unit>? = null

    /** The bytes of each language. */
    val files = mutableMapOf<String, Long>()

    override suspend fun languages(): TranslationLanguages {
        gate?.await()
        failIfAsked()
        return known
    }

    /** The languages noted with [noteTarget], in order. */
    val noted = mutableListOf<String>()

    override suspend fun preferredTargets(): List<String> {
        failIfAsked()
        return known.preferred
    }

    override suspend fun noteTarget(language: String) {
        noted += language
    }

    override suspend fun downloadSize(pair: LanguagePair): Long {
        failIfAsked()
        return listOf(pair.from, pair.to).count { it != "en" && it !in files } * SIZE
    }

    override suspend fun downloaded(): List<DownloadedLanguage> {
        languages()
        return files.map { (language, bytes) -> DownloadedLanguage(language, bytes) }
    }

    override suspend fun delete(language: String) {
        failIfAsked()
        files -= language
    }

    private fun failIfAsked() {
        problem?.let { throw TranslationException(it) }
    }

    companion object {
        const val SIZE = 31_000_000L
        private val CODES = listOf("de", "en", "es", "fr", "zh-Hans", "zh-Hant")
    }
}
