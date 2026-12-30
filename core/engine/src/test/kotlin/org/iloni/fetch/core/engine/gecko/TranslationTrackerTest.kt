package org.iloni.fetch.core.engine.gecko

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.iloni.fetch.core.engine.LanguagePair
import org.iloni.fetch.core.engine.PageTranslation
import org.iloni.fetch.core.engine.PageTranslation.Stage
import org.iloni.fetch.core.engine.TranslationProblem
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mozilla.geckoview.TranslationsController.TranslationsException

@OptIn(ExperimentalCoroutinesApi::class)
class TranslationTrackerTest {
    private val clock = TestCoroutineScheduler()
    private val asked = mutableListOf<LanguagePair>()
    private var answer = CompletableDeferred<Unit>()
    private var restores = 0
    private var missing: suspend () -> Boolean = { false }
    private val tracker =
        TranslationTracker(
            scope = CoroutineScope(UnconfinedTestDispatcher(clock)),
            translate = {
                asked += it
                answer.await()
            },
            restore = { restores++ },
            isMissing = { missing() },
        )

    private val state get() = tracker.state.value

    private fun tell(
        pair: LanguagePair? = null,
        isReady: Boolean = false,
        isVisible: Boolean = false,
        hasFailed: Boolean = false,
    ) = tracker.onEngine(EngineTranslation(pair, isReady, isVisible, hasFailed, "es", isPageLanguageKnown = true))

    /** The engine has the page translated. */
    private fun translated(pair: LanguagePair = TO_ENGLISH) {
        tracker.translate(pair)
        tell(pair)
        answer.complete(Unit)
        tell(pair, isReady = true)
        tell(pair, isReady = true, isVisible = true)
    }

    /** Another page, or this one again, of which the engine tells before it arrives. */
    private fun load(meanwhile: () -> Unit = { tell() }) {
        tracker.onPageStart()
        meanwhile()
        tracker.onPageArrived()
    }

    @Test
    fun eachStepShowsAsTheEngineTellsOfIt() {
        tell()
        assertEquals(PageTranslation("es", isPageLanguageKnown = true), state)

        tracker.translate(TO_ENGLISH)
        assertEquals(listOf(TO_ENGLISH), asked)
        assertEquals("at once", Stage.Preparing, state.stage)
        assertEquals(TO_ENGLISH, state.pair)
        tell(TO_ENGLISH)
        answer.complete(Unit)
        assertEquals("while it downloads", Stage.Preparing, state.stage)
        tell(TO_ENGLISH, isReady = true)
        assertEquals(Stage.Translating, state.stage)
        tell(TO_ENGLISH, isReady = true, isVisible = true)
        assertEquals(PageTranslation("es", true, Stage.Translated, TO_ENGLISH), state)
    }

    @Test
    fun aPageTranslatedBeforeIsDoneWithoutAWord() {
        tracker.translate(TO_ENGLISH)
        tell(TO_ENGLISH, isReady = true)
        clock.advanceTimeBy(TranslationTracker.SETTLED_MS)
        assertEquals(Stage.Translating, state.stage)
        clock.runCurrent()
        assertEquals(Stage.Translated, state.stage)

        // And never the next page.
        load()
        tracker.translate(TO_ENGLISH)
        tell(TO_ENGLISH, isReady = true)
        load()
        clock.advanceUntilIdle()
        assertEquals(Stage.Original, state.stage)
    }

    @Test
    fun anAnswerWithNothingDoneIsAPageItCannotTranslate() {
        tracker.translate(TO_ENGLISH)
        answer.complete(Unit)
        assertEquals(Stage.Original, state.stage)
        assertEquals(TranslationProblem.Page, state.problem)
    }

    @Test
    fun whatIsStillMissingTellsAFailedDownloadFromAnyOther() {
        for ((isMissing, problem) in listOf(true to TranslationProblem.Download, false to TranslationProblem.Failed)) {
            missing = { isMissing }
            tracker.translate(TO_ENGLISH)
            tell(TO_ENGLISH)
            tell(hasFailed = true)
            assertEquals(problem, state.problem)
            assertEquals(Stage.Original, state.stage)
        }
        missing = { error("offline") }
        tracker.translate(TO_ENGLISH)
        tell(hasFailed = true)
        assertEquals(TranslationProblem.Download, state.problem)
    }

    @Test
    fun aRefusalSaysWhyWhereItCan() {
        tracker.translate(TO_ENGLISH)
        answer.completeExceptionally(TranslationsException(TranslationsException.ERROR_ENGINE_DEACTIVATED))
        assertEquals(TranslationProblem.Page, state.problem)

        missing = { true }
        answer = CompletableDeferred()
        tracker.translate(TO_ENGLISH)
        assertEquals("asked anew", null, state.problem)
        answer.completeExceptionally(TranslationsException(TranslationsException.ERROR_COULD_NOT_TRANSLATE))
        assertEquals(TranslationProblem.Download, state.problem)
    }

    @Test
    fun theOriginalShowsAtOnceAndNothingLateBringsTheTranslationBack() {
        tracker.translate(TO_ENGLISH)
        tracker.showOriginal()
        assertEquals(1, restores)
        assertEquals(Stage.Original, state.stage)
        answer.completeExceptionally(TranslationsException(TranslationsException.ERROR_COULD_NOT_TRANSLATE))
        assertEquals("called off, not failed", null, state.problem)
    }

    @Test
    fun anotherPageIsInItsOwnLanguage() {
        translated()
        load()
        assertEquals(PageTranslation("es", isPageLanguageKnown = true), state)
    }

    @Test
    fun aPageThatTheEngineTellsNothingOfHasNothingOfTheLastOne() {
        translated()
        load(meanwhile = {})
        assertEquals(PageTranslation(), state)
    }

    @Test
    fun aDownloadLeavesThePageTranslated() {
        translated()
        tracker.onPageStart()
        assertEquals(Stage.Translated, state.stage)
    }

    @Test
    fun goingBackToATranslatedPageFindsItTranslated() {
        translated()
        load()
        load(meanwhile = { tell(TO_ENGLISH, isReady = true, isVisible = true) })
        assertEquals(Stage.Translated, state.stage)
        assertEquals(TO_ENGLISH, state.pair)
    }

    @Test
    fun leavingWhileItGetsReadyLeavesNothingBehind() {
        tracker.translate(TO_ENGLISH)
        load()
        assertEquals(Stage.Original, state.stage)
        answer.completeExceptionally(IllegalStateException())
        assertEquals(null, state.problem)
    }

    @Test
    fun anotherLanguageLoadsThePageAgainAndGoesOn() {
        translated()
        tracker.translate(TO_GERMAN)
        // The engine lets go of the first, answers, and loads the page.
        tell()
        assertEquals(Stage.Preparing, state.stage)
        load(meanwhile = {})
        assertEquals(Stage.Preparing, state.stage)
        assertEquals(TO_GERMAN, state.pair)
        tell(TO_GERMAN, isReady = true, isVisible = true)
        assertEquals(Stage.Translated, state.stage)

        load()
        assertEquals("the next page is its own again", Stage.Original, state.stage)
    }

    @Test
    fun aPageThatIsLostTakesItsTranslationAlong() {
        translated()
        tracker.translate(TO_GERMAN)
        tracker.onPageLost()
        assertEquals(PageTranslation(), state)
    }

    private companion object {
        val TO_ENGLISH = LanguagePair("es", "en")
        val TO_GERMAN = LanguagePair("es", "de")
    }
}
