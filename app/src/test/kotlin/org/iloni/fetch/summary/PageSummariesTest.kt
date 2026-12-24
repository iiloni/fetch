package org.iloni.fetch.summary

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.iloni.fetch.browser.BrowserTabsState
import org.iloni.fetch.browser.BrowsingMode
import org.iloni.fetch.browser.TabModel
import org.iloni.fetch.core.engine.PageText
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Duration
import java.time.Instant

@RunWith(AndroidJUnit4::class)
class PageSummariesTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val tabs =
        MutableStateFlow(
            BrowserTabsState(
                normalTabs = listOf(TabModel("a", isPrivate = false), TabModel("b", isPrivate = false)),
                activeNormalTabId = "a",
            ),
        )
    private val model = FakeSummarizer()
    private val prompt = FakeSummarizer(SummaryMethod.Prompt)
    private var offered = true
    private var clock = 0L
    private val summaries =
        PageSummaries(
            scope,
            tabs,
            OnDeviceSummarizers(listOf(model, prompt)) { offered },
            uptimeMs = { clock.also { clock += 500 } },
            now = { Instant.EPOCH },
        )
    private val session = page()

    @After
    fun stop() = scope.cancel()

    private fun page(isPrivate: Boolean = false) =
        FakeEngineSession(isPrivate = isPrivate).apply {
            readableText = PageText("A sentence of a page. ".repeat(40), language = "en")
            loadUrl("https://a.example/story")
            finishLoading("Story")
        }

    private val state: SummaryState? get() = summaries.card.value?.state

    private fun openAndAgree() {
        summaries.open(session)
        summaries.acceptNotice()
    }

    private fun problem() = (state as SummaryState.Stopped).problem

    // When it is offered

    @Test
    fun aLoadedWebPageIsOffered() {
        assertTrue(summaries.isOfferedFor(session, session.state.value))
    }

    @Test
    fun nothingIsOfferedWithoutTheModelOrAPage() {
        assertFalse(summaries.isOfferedFor(null, session.state.value))
        val blank = FakeEngineSession()
        assertFalse(summaries.isOfferedFor(blank, blank.state.value))
        session.reload()
        assertFalse("still loading", summaries.isOfferedFor(session, session.state.value))
        session.finishLoading()
        offered = false
        assertFalse(summaries.isOfferedFor(session, session.state.value))
    }

    @Test
    fun aPrivatePageIsNeverOfferedOrRead() {
        val private = page(isPrivate = true)
        assertFalse(summaries.isOfferedFor(private, private.state.value))

        summaries.open(private)

        assertNull(summaries.card.value)
        assertEquals(0, private.textExtractions)
        assertEquals(0, model.opened)
    }

    @Test
    fun askingWhetherItIsOfferedStartsNothing() {
        summaries.isOfferedFor(session, session.state.value)

        assertEquals(0, model.opened)
        assertEquals(0, session.textExtractions)
    }

    // The way to a summary

    /** The model's library reports to its maker once it runs, so nothing of it runs before a yes. */
    @Test
    fun theNoticeComesBeforeTheModel() {
        summaries.open(session)

        assertEquals(SummaryState.Notice, state)
        assertEquals(0, model.opened)

        summaries.acceptNotice()

        assertEquals(listOf("First", "Second"), (state as SummaryState.Done).lines)
        assertEquals("closed after use", model.opened, model.closed)
    }

    @Test
    fun theNoticeIsAcceptedOnce() {
        openAndAgree()
        summaries.close()
        session.loadUrl("https://a.example/other")
        session.finishLoading()

        summaries.open(session)

        assertTrue(state is SummaryState.Done)
    }

    @Test
    fun theBulletsShowAsTheyArrive() {
        model.gate = CompletableDeferred()
        openAndAgree()
        assertEquals(SummaryState.Writing(listOf("First")), state)

        model.gate?.complete(Unit)

        assertTrue(state is SummaryState.Done)
    }

    @Test
    fun theDetailsSayWhatWasReadAndHowLongItTook() {
        openAndAgree()

        val details = (state as SummaryState.Done).details
        assertEquals(200, details.wordsRead)
        assertFalse(details.isCut)
        assertEquals("fake-model", details.model)
        assertEquals(Duration.ofMillis(500), details.firstText)
        assertEquals(Duration.ofMillis(1000), details.total)
    }

    @Test
    fun aLongPageIsCutToFitAndSaysSo() {
        session.readableText = PageText("A sentence of a page. ".repeat(1_000), language = "en")
        openAndAgree()

        assertTrue((state as SummaryState.Done).details.isCut)
        assertTrue(estimateTokens(model.read.single()) <= model.maxTokens)
    }

    @Test
    fun aPageTheEngineAlreadyCutSaysSoToo() {
        session.readableText = session.readableText?.copy(isCut = true)
        openAndAgree()

        assertTrue((state as SummaryState.Done).details.isCut)
    }

    @Test
    fun lessIsReadWhenTheModelFindsItTooLong() {
        session.readableText = PageText("A sentence of a page. ".repeat(1_000), language = "en")
        model.reallyTakes = 700
        openAndAgree()

        assertTrue(state is SummaryState.Done)
        assertEquals(2, model.read.size)

        model.reallyTakes = 10
        summaries.close()
        session.loadUrl("https://a.example/other")
        session.finishLoading()
        summaries.open(session)
        assertEquals(SummaryProblem.TooLong, problem())
        assertEquals("tried twice, no more", 4, model.read.size)
    }

    // The download

    @Test
    fun aDownloadIsAskedForFirst() {
        model.readiness = ModelReadiness.NeedsDownload
        openAndAgree()
        assertEquals(SummaryState.NeedsDownload, state)
        assertEquals(0, model.downloads)

        model.gate = CompletableDeferred()
        summaries.acceptDownload()
        assertEquals(SummaryState.Downloading(DownloadProgress(1, 10)), state)

        model.gate?.complete(Unit)
        assertTrue(state is SummaryState.Done)
    }

    @Test
    fun closingTheCardCancelsTheDownloadAndTheYesToIt() {
        model.readiness = ModelReadiness.NeedsDownload
        model.gate = CompletableDeferred()
        openAndAgree()
        summaries.acceptDownload()

        summaries.close()
        assertEquals(1, model.cancelled)

        summaries.open(session)
        assertEquals(SummaryState.NeedsDownload, state)
    }

    @Test
    fun aYesToOneDownloadIsNotAYesToTheOthers() {
        model.readiness = ModelReadiness.NeedsDownload
        prompt.readiness = ModelReadiness.NeedsDownload
        openAndAgree()
        summaries.acceptDownload()

        summaries.choose(SummaryMethod.Prompt)

        assertEquals(SummaryState.NeedsDownload, state)
        assertEquals(0, prompt.downloads)
    }

    // What goes wrong

    @Test
    fun aPageWithoutEnoughTextNeverReachesTheModel() {
        session.readableText = null
        openAndAgree()
        assertEquals(SummaryProblem.NoText, problem())

        session.readableText = PageText("   ")
        summaries.retry()
        assertEquals(SummaryProblem.NoText, problem())

        session.readableText = PageText("Short.")
        summaries.retry()
        assertEquals(SummaryProblem.TooShort, problem())
        assertEquals(0, model.opened)
    }

    @Test
    fun anUnsupportedLanguageIsNamed() {
        model.languages = setOf("en")
        session.readableText = session.readableText?.copy(language = "nl")
        openAndAgree()

        assertEquals(SummaryState.Stopped(SummaryProblem.Language, detail = "nl"), state)
        assertEquals(0, model.opened)
    }

    @Test
    fun theLimitSaysWhenToTryAgain() {
        model.problem = SummaryException(SummaryProblem.LimitReached, Duration.ofMinutes(30))
        openAndAgree()

        assertEquals(
            SummaryState.Stopped(SummaryProblem.LimitReached, retryAt = Instant.EPOCH.plusSeconds(1_800)),
            state,
        )
    }

    @Test
    fun aBusyModelCanBeAskedAgain() {
        model.problem = SummaryException(SummaryProblem.Busy)
        openAndAgree()
        assertEquals(SummaryProblem.Busy, problem())
        assertEquals("closed after a failure too", model.opened, model.closed)

        model.problem = null
        summaries.retry()

        assertTrue(state is SummaryState.Done)
    }

    @Test
    fun aPhoneThatTurnsOutUnableSaysSo() {
        model.readiness = ModelReadiness.Unavailable
        openAndAgree()

        assertEquals(SummaryProblem.Unavailable, problem())
    }

    // Cancelling and keeping

    @Test
    fun closingTheCardCancelsTheRequest() {
        model.gate = CompletableDeferred()
        openAndAgree()

        summaries.close()

        assertNull(summaries.card.value)
        assertEquals(1, model.cancelled)
        assertEquals(model.opened, model.closed)
    }

    @Test
    fun leavingThePageCancelsTheRequest() {
        model.gate = CompletableDeferred()
        openAndAgree()

        session.followLink("https://a.example/next")

        assertNull(summaries.card.value)
        assertEquals(1, model.cancelled)
    }

    @Test
    fun anotherTabOrPrivateBrowsingCancelsTheRequest() {
        model.gate = CompletableDeferred()
        openAndAgree()
        tabs.value = tabs.value.copy(activeNormalTabId = "b")
        assertNull(summaries.card.value)
        assertEquals(1, model.cancelled)

        tabs.value = tabs.value.copy(activeNormalTabId = "a")
        summaries.open(session)
        tabs.value = tabs.value.copy(mode = BrowsingMode.Private)
        assertNull(summaries.card.value)
        assertEquals(2, model.cancelled)
    }

    @Test
    fun closingTheTabCancelsTheRequestAndForgetsThePage() {
        openAndAgree()
        model.gate = CompletableDeferred()
        prompt.gate = model.gate
        summaries.choose(SummaryMethod.Prompt)

        tabs.value = BrowserTabsState(normalTabs = listOf(TabModel("b", isPrivate = false)), activeNormalTabId = "b")

        assertNull(summaries.card.value)
        assertEquals(1, prompt.cancelled)
    }

    @Test
    fun aSummaryIsKeptWhileItsPageIsOpen() {
        openAndAgree()
        val first = state
        summaries.close()
        summaries.open(session)

        assertEquals(first, state)
        assertEquals(1, model.opened)

        // A place on the same page.
        session.update { it.copy(url = "https://a.example/story#end") }
        assertEquals(first, state)
    }

    @Test
    fun loadingThePageAgainForgetsItsSummary() {
        openAndAgree()
        session.reload()
        assertNull(summaries.card.value)
        session.finishLoading()

        summaries.open(session)

        assertEquals(2, model.opened)
    }

    @Test
    fun bothWaysCanBeComparedOnOnePage() {
        openAndAgree()
        summaries.choose(SummaryMethod.Prompt)
        assertEquals(SummaryMethod.Prompt, summaries.card.value?.method)
        assertEquals(1, prompt.opened)

        summaries.choose(SummaryMethod.Summarization)

        assertTrue(state is SummaryState.Done)
        assertEquals("each is made once", 1, model.opened)
    }
}
