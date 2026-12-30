package org.iloni.fetch.core.engine.gecko

import android.util.Log
import androidx.annotation.OptIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.iloni.fetch.core.engine.DownloadedLanguage
import org.iloni.fetch.core.engine.LanguagePair
import org.iloni.fetch.core.engine.PageTranslator
import org.iloni.fetch.core.engine.TranslationException
import org.iloni.fetch.core.engine.TranslationLanguages
import org.iloni.fetch.core.engine.TranslationProblem
import org.mozilla.geckoview.ExperimentalGeckoViewApi
import org.mozilla.geckoview.GeckoPreferenceController
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.TranslationsController.RuntimeTranslation
import org.mozilla.geckoview.TranslationsController.TranslationsException
import kotlin.coroutines.cancellation.CancellationException

/** What GeckoView says of one language: [size] counts more than the language's own files ([downloadedLanguages]). */
internal data class ModelState(
    val language: String,
    val size: Long,
    val isDownloaded: Boolean,
)

/**
 * [PageTranslator] over the translator that is built into Gecko, as in Firefox for Android (ADR 0001). [start] starts the
 * runtime, without which GeckoView leaves these calls waiting.
 */
internal class GeckoTranslator(
    private val start: () -> Unit,
    private val recent: RecentTargets = RecentTargets.ofGecko(),
) : PageTranslator {
    /** The language of the user that GeckoView's list of models speaks of as English's ([downloadedLanguages]). */
    private var ownLanguage: String? = null

    override suspend fun languages(): TranslationLanguages {
        start()
        val supported = ask(TranslationProblem.Unsupported) { RuntimeTranslation.isTranslationsEngineSupported() }
        if (supported != true) throw TranslationException(TranslationProblem.Unsupported)
        val languages = ask(TranslationProblem.NoLanguages) { RuntimeTranslation.listSupportedLanguages() }
        val from =
            languages
                ?.fromLanguages
                .orEmpty()
                .map { it.code }
                .distinct()
        val to =
            languages
                ?.toLanguages
                .orEmpty()
                .map { it.code }
                .distinct()
        if (from.isEmpty() || to.isEmpty()) throw TranslationException(TranslationProblem.NoLanguages)
        return TranslationLanguages(from, to, preferredTargets())
    }

    override suspend fun preferredTargets(): List<String> {
        start()
        return ask(TranslationProblem.Failed) { RuntimeTranslation.preferredLanguages() }.orEmpty()
    }

    override suspend fun noteTarget(language: String) {
        start()
        recent.note(language)
    }

    override suspend fun downloadSize(pair: LanguagePair): Long {
        start()
        return ask(TranslationProblem.NoLanguages) { RuntimeTranslation.checkPairDownloadSize(pair.from, pair.to) } ?: 0
    }

    override suspend fun downloaded(): List<DownloadedLanguage> {
        val languages = languages()
        val models =
            ask(TranslationProblem.NoLanguages) { RuntimeTranslation.listModelDownloadStates() }
                .orEmpty()
                .mapNotNull { model ->
                    model.language?.let { ModelState(it.code, model.size, model.isDownloaded == true) }
                }
        ownLanguage = ownLanguage((languages.from + languages.to).distinct(), models)
        return downloadedLanguages(models, ownLanguage) { downloadSize(it) }
    }

    override suspend fun delete(language: String) {
        start()
        val options =
            RuntimeTranslation.ModelManagementOptions
                .Builder()
                .languageToManage(if (language == ownLanguage) PIVOT else language)
                .operation(RuntimeTranslation.DELETE)
                .operationLevel(RuntimeTranslation.LANGUAGE)
                .build()
        ask(TranslationProblem.Failed) { RuntimeTranslation.manageLanguageModel(options) }
    }

    /** What [request] answers, or a [TranslationException] of [problem] if GeckoView has none better. */
    private suspend fun <T> ask(
        problem: TranslationProblem,
        request: () -> GeckoResult<T>,
    ): T? =
        try {
            request().await()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            throw TranslationException(problemOf(error) ?: problem, error)
        }

    companion object {
        /** Every language is translated to and from English, and between two others by way of it. */
        const val PIVOT = "en"
    }
}

/** What GeckoView's own code for [error] means to the user; null where that says no more than that it failed. */
internal fun problemOf(error: Throwable): TranslationProblem? =
    when ((error as? TranslationsException)?.code) {
        TranslationsException.ERROR_ENGINE_NOT_SUPPORTED -> {
            TranslationProblem.Unsupported
        }

        // Where the page is not one that Gecko translates, it has none of the actors for it.
        TranslationsException.ERROR_ENGINE_DEACTIVATED -> {
            TranslationProblem.Page
        }

        TranslationsException.ERROR_MODEL_COULD_NOT_DOWNLOAD, TranslationsException.ERROR_MODEL_DOWNLOAD_REQUIRED -> {
            TranslationProblem.Download
        }

        else -> {
            null
        }
    }

/**
 * The language Gecko itself speaks, unless it is English. GeckoView's list of [models] leaves it out, and has what
 * translates between it and English under English.
 */
internal fun ownLanguage(
    supported: List<String>,
    models: List<ModelState>,
): String? {
    if (models.none { it.language == GeckoTranslator.PIVOT }) return null
    val listed = models.map { it.language }.toSet()
    return supported.singleOrNull { it !in listed }
}

/**
 * The languages with something downloaded, and how much. GeckoView only says whether all of a language is there, while
 * translating a page downloads just the direction it needs. So this takes what is [missing] of each direction from the
 * whole. The size GeckoView gives also has what is between English and the user's [own] language, until that is there.
 */
internal suspend fun downloadedLanguages(
    models: List<ModelState>,
    own: String?,
    missing: suspend (LanguagePair) -> Long,
): List<DownloadedLanguage> {
    val pivot = models.firstOrNull { it.language == GeckoTranslator.PIVOT }
    val extra = pivot?.takeUnless { it.isDownloaded }?.size ?: 0
    return models.mapNotNull { model ->
        val isPivot = model.language == GeckoTranslator.PIVOT
        val language = if (isPivot) own ?: return@mapNotNull null else model.language
        val whole = if (isPivot) model.size else model.size - extra
        val still =
            missing(LanguagePair(language, GeckoTranslator.PIVOT)) +
                missing(LanguagePair(GeckoTranslator.PIVOT, language))
        DownloadedLanguage(language, whole - still).takeIf { it.bytes > 0 }
    }
}

/**
 * Gecko notes the last languages translated to in its preferences, which are a file. For a private tab this takes out what
 * its translations added: [hold] before one, [putBack] once Gecko has noted it. The [scope] outlives the tab, which may be
 * closed right then.
 */
internal class RecentTargets(
    private val scope: CoroutineScope,
    private val read: suspend () -> String?,
    private val write: suspend (String?) -> Unit,
) {
    private val turns = Mutex()
    private var held: LanguagePair? = null
    private var before: String? = null
    private val targets = mutableSetOf<String>()

    suspend fun hold(pair: LanguagePair) =
        turns.withLock {
            if (held == null) before = tryTo { read() }
            held = pair
            targets += pair.to
        }

    /** Adds [language] as Gecko does after a translation of its own: the latest at the end, and three at most. */
    suspend fun note(language: String) {
        turns.withLock {
            tryTo { write((read().languages() - language + language).takeLast(KEPT).joinToString(",")) }
        }
    }

    /**
     * Gecko tells of a translation right before it notes its language, so by the time it is asked here, it has. [told] is
     * the one it told of, or null if no more comes of any.
     */
    fun putBack(told: LanguagePair? = null) {
        scope.launch {
            turns.withLock {
                if (held == null) return@withLock
                tryTo { takeOut() }
                if (told == null || told == held) {
                    held = null
                    targets.clear()
                }
            }
        }
    }

    private suspend fun takeOut() {
        val now =
            try {
                read()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Unread, it is emptied: that forgets a choice of regular browsing's, and keeps none of this one's.
                return write(null)
            }
        val old = before.languages()
        val rest = now.languages() - (targets - old.toSet())
        // Regular browsing may have added one of its own since.
        val wanted = if (old.containsAll(rest)) before else rest.joinToString(",")
        if (wanted != now) write(wanted)
    }

    private fun String?.languages() = orEmpty().split(",").filter { it.isNotEmpty() }

    private suspend fun <T> tryTo(run: suspend () -> T?): T? =
        try {
            run()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "The last languages translated to could not be reached", error)
            null
        }

    companion object {
        private const val TAG = "FetchTranslator"
        private const val KEPT = 3
        private const val PREF = "browser.translations.mostRecentTargetLanguages"

        @OptIn(markerClass = [ExperimentalGeckoViewApi::class])
        fun ofGecko() =
            RecentTargets(
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
                read = { GeckoPreferenceController.getGeckoPref(PREF).await()?.userValue as? String },
                write = { value ->
                    if (value == null) {
                        GeckoPreferenceController.clearGeckoUserPref(PREF).await()
                    } else {
                        GeckoPreferenceController
                            .setGeckoPref(PREF, value, GeckoPreferenceController.PREF_BRANCH_USER)
                            .await()
                    }
                },
            )
    }
}
