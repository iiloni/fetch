package org.iloni.fetch.core.engine

import android.icu.util.ULocale
import java.util.Locale

/** Translating [from] one language [to] another, each a BCP 47 tag such as `pt` or `zh-Hans`. */
data class LanguagePair(
    val from: String,
    val to: String,
)

/** What is known of the page's language, and how far its translation is. */
data class PageTranslation(
    /** The page's language as the engine makes it out, a moment after the page is there; null while or if it cannot tell. */
    val pageLanguage: String? = null,
    /** Whether [pageLanguage] can be translated at all. */
    val isPageLanguageKnown: Boolean = false,
    val stage: Stage = Stage.Original,
    /** The languages of the translation that is under way or showing. */
    val pair: LanguagePair? = null,
    /** Why the last translation of this page did not come about, until another is asked for. */
    val problem: TranslationProblem? = null,
    /** [pageLanguage] if it can be translated and there is little doubt of it, so that a translation can be offered unasked. */
    val certainLanguage: String? = null,
) {
    /** A translation is asked for, or showing. */
    val isOn: Boolean get() = stage != Stage.Original

    val isWorking: Boolean get() = stage == Stage.Preparing || stage == Stage.Translating

    enum class Stage {
        Original,

        /** The translator is getting ready, which includes whatever it has to download. */
        Preparing,

        /** It is at work, and nothing of it shows yet. */
        Translating,

        /** The page is in the other language, as far as the user has seen it: the rest follows as they scroll. */
        Translated,
    }
}

enum class TranslationProblem {
    /** This device cannot run the translator. */
    Unsupported,

    /** The list of languages is not there and could not be fetched. */
    NoLanguages,

    /** What the languages need could not be downloaded. */
    Download,

    /** This page cannot be translated, as a PDF. */
    Page,

    /** Anything else. */
    Failed,
}

/** What [PageTranslator]'s calls fail with. */
class TranslationException(
    val problem: TranslationProblem,
    cause: Throwable? = null,
) : Exception("Translation failed: $problem", cause)

/**
 * The languages that can be translated [from] and [to], and which the user is likely to want among the latter, the likeliest
 * first: the last ones translated to, then the device's.
 */
data class TranslationLanguages(
    val from: List<String>,
    val to: List<String>,
    val preferred: List<String> = emptyList(),
) {
    /** What to translate a page in [language] to, unless the user says otherwise: the likeliest but the page's own. */
    fun targetFor(language: String?): String? =
        preferred.firstNotNullOfOrNull { wanted ->
            closestLanguage(wanted, to)?.takeUnless { language != null && isSameLanguage(it, language) }
        }

    /** The one of [from] that [language] is, however a page writes it (`es-MX`). */
    fun sourceFor(language: String?): String? = language?.let { closestLanguage(it, from) }
}

/** What has been downloaded for a language, to translate it to or from the others. */
data class DownloadedLanguage(
    val language: String,
    val bytes: Long,
)

/**
 * Translates pages, and keeps what it needs for that. Pages themselves are translated by their [EngineSession.translate].
 * The calls fail with a [TranslationException] and start the engine if it was not running. Main thread only.
 */
interface PageTranslator {
    /** What there is to choose from. The first time this has to be fetched. */
    suspend fun languages(): TranslationLanguages

    /**
     * The languages the user is likely to want a page in, the likeliest first, as [TranslationLanguages.preferred]. Unlike
     * [languages] it fetches nothing, and does not need a device that can translate.
     */
    suspend fun preferredTargets(): List<String>

    /**
     * Notes that a page was translated to [language] elsewhere, for [preferredTargets]. That is written to disk: never for a
     * private tab. It does not fail.
     */
    suspend fun noteTarget(language: String)

    /** How much [pair] still has to download, in bytes. */
    suspend fun downloadSize(pair: LanguagePair): Long

    /** The languages that take up room, in no order. */
    suspend fun downloaded(): List<DownloadedLanguage>

    /** Removes what was downloaded for [language]. A page translated already stays as it is. */
    suspend fun delete(language: String)
}

/** The one of [languages] that [tag] stands for: itself, or the same language in the same script. */
fun closestLanguage(
    tag: String,
    languages: List<String>,
): String? =
    languages.firstOrNull { it.equals(tag, ignoreCase = true) } ?: languages.firstOrNull { isSameLanguage(it, tag) }

/** Whether both are one language in one script, wherever it is spoken: `en` and `en-GB`, but not `zh-TW` and `zh-CN`. */
fun isSameLanguage(
    one: String,
    other: String,
): Boolean = one.equals(other, ignoreCase = true) || likely(one) == likely(other)

private fun likely(tag: String): Pair<String, String> {
    val locale = ULocale.addLikelySubtags(ULocale.forLanguageTag(tag))
    return locale.language to locale.script
}

/** The name of [language] in the language of [locale], as in a list: capitalized. */
fun languageName(
    language: String,
    locale: Locale,
): String =
    Locale
        .forLanguageTag(
            language,
        ).getDisplayName(locale)
        .ifEmpty { language }
        .replaceFirstChar { it.titlecase(locale) }
