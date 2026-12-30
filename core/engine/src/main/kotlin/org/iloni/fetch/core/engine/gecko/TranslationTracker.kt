package org.iloni.fetch.core.engine.gecko

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.iloni.fetch.core.engine.LanguagePair
import org.iloni.fetch.core.engine.PageTranslation
import org.iloni.fetch.core.engine.PageTranslation.Stage
import org.iloni.fetch.core.engine.TranslationProblem

/** What the engine says of a page's translation, without GeckoView's types. */
internal data class EngineTranslation(
    val pair: LanguagePair? = null,
    val isReady: Boolean = false,
    val isVisible: Boolean = false,
    val hasFailed: Boolean = false,
    val pageLanguage: String? = null,
    val isPageLanguageKnown: Boolean = false,
)

/**
 * One session's translation, as a state the app can show. The engine tells of each step ([onEngine]), but not of all:
 * it answers a request it did nothing about as if it had done it, and does not say why one failed. It starts over with
 * each page, except that a page translated anew is loaded again first ([isReloading]).
 *
 * [translate] and [restore] ask the engine; [isMissing] says whether a pair still has something to download.
 * Main thread only.
 */
internal class TranslationTracker(
    private val scope: CoroutineScope,
    private val translate: suspend (LanguagePair) -> Unit,
    private val restore: suspend () -> Unit,
    private val isMissing: suspend (LanguagePair) -> Boolean,
) {
    private val mutableState = MutableStateFlow(PageTranslation())
    val state: StateFlow<PageTranslation> = mutableState.asStateFlow()

    /** Asked for, and not yet confirmed by the engine. */
    private var asked: LanguagePair? = null

    /** The page is translated already, so that the engine loads it again before it translates it to [asked]. */
    private var isReloading = false

    /** Counts what was asked and the pages, so that a late answer is told from the latest one. */
    private var turn = 0

    private var engine = EngineTranslation()

    /** [engine] is about the page on its way, or the one here if none is. */
    private var isEngineCurrent = true

    fun translate(pair: LanguagePair) {
        val mine = ++turn
        isReloading = engine.pair != null
        asked = pair
        mutableState.update { it.copy(stage = Stage.Preparing, pair = pair, problem = null) }
        scope.launch {
            try {
                translate.invoke(pair)
                // Told before this if anything came of it, but for a page that is loaded again.
                if (mine == turn && asked != null && !isReloading) fail(TranslationProblem.Page)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (mine == turn) fail(problemOf(error) ?: whyFailed(pair))
            }
        }
    }

    /** Has the page as it was, which loads it again. */
    fun showOriginal() {
        turn++
        asked = null
        isReloading = false
        mutableState.update { it.copy(stage = Stage.Original, pair = null, problem = null) }
        scope.launch { restore() }
    }

    fun onEngine(told: EngineTranslation) {
        engine = told
        isEngineCurrent = true
        mutableState.update {
            it.copy(pageLanguage = told.pageLanguage, isPageLanguageKnown = told.isPageLanguageKnown)
        }
        when {
            told.hasFailed -> onFailed()
            told.pair != null -> show(told)
            asked == null -> mutableState.update { it.copy(stage = Stage.Original, pair = null) }
        }
    }

    /** A page is on its way, though it may yet come to nothing, as a download does. */
    fun onPageStart() {
        isEngineCurrent = false
    }

    /** Another page is there, or the same one again. The engine may have told of it already. */
    fun onPageArrived() {
        if (isReloading) {
            isReloading = false
            return
        }
        turn++
        asked = null
        if (!isEngineCurrent) engine = EngineTranslation()
        isEngineCurrent = true
        mutableState.value =
            PageTranslation(pageLanguage = engine.pageLanguage, isPageLanguageKnown = engine.isPageLanguageKnown)
        if (engine.pair != null) show(engine)
    }

    /** There is no page any more. */
    fun onPageLost() {
        isReloading = false
        isEngineCurrent = false
        onPageArrived()
    }

    private fun show(told: EngineTranslation) {
        asked = null
        mutableState.update {
            it.copy(
                stage =
                    when {
                        told.isVisible -> Stage.Translated
                        told.isReady -> Stage.Translating
                        else -> Stage.Preparing
                    },
                pair = told.pair,
                problem = null,
            )
        }
        if (told.isReady && !told.isVisible) settle()
    }

    /**
     * Gecko says nothing of text it still has the translation of, as of a page translated before. Its engine is ready, so by
     * now something of the page has changed.
     */
    private fun settle() {
        val mine = turn
        scope.launch {
            delay(SETTLED_MS)
            if (mine == turn && state.value.stage == Stage.Translating) {
                mutableState.update { it.copy(stage = Stage.Translated) }
            }
        }
    }

    private fun onFailed() {
        val pair = state.value.pair ?: return
        val mine = ++turn
        // Still at it, as far as it shows, until it is known what went wrong.
        asked = pair
        scope.launch {
            val problem = whyFailed(pair)
            if (mine == turn) fail(problem)
        }
    }

    private suspend fun whyFailed(pair: LanguagePair): TranslationProblem {
        val missing =
            try {
                isMissing(pair)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Not even the list of what there is to download.
                true
            }
        return if (missing) TranslationProblem.Download else TranslationProblem.Failed
    }

    private fun fail(problem: TranslationProblem) {
        asked = null
        isReloading = false
        mutableState.update { it.copy(stage = Stage.Original, pair = null, problem = problem) }
    }

    companion object {
        const val SETTLED_MS = 3_000L
    }
}
