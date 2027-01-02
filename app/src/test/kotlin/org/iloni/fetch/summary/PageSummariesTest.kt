package org.iloni.fetch.summary

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import org.iloni.fetch.ai.AiAnswer
import org.iloni.fetch.ai.AiEnd
import org.iloni.fetch.ai.AiProblem
import org.iloni.fetch.ai.FakeAiClient
import org.iloni.fetch.ai.FakeAiRepository
import org.iloni.fetch.browser.BrowserTabsState
import org.iloni.fetch.browser.BrowsingMode
import org.iloni.fetch.browser.TabModel
import org.iloni.fetch.core.data.ai.AiProvider
import org.iloni.fetch.core.engine.PageText
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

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
    private val repository = FakeAiRepository.ready()
    private val client = FakeAiClient()
    private val summaries = PageSummaries(scope, tabs, repository, client)
    private val session = page()

    @After
    fun stop() = scope.cancel()

    private fun page(isPrivate: Boolean = false) =
        FakeEngineSession(isPrivate = isPrivate).apply {
            readableText = PageText(TEXT, language = "en")
            loadUrl("https://a.example/story")
            finishLoading("Story")
        }

    private val state: SummaryState? get() = summaries.card.value?.state

    private fun openAndAccept() {
        summaries.open(session)
        summaries.acceptNotice()
    }

    private fun assertNothingSent() {
        assertTrue(client.asked.isEmpty())
    }

    // Before anything is sent

    @Test
    fun withoutAProviderThereIsNoSummary() {
        repository.settings.update { it.copy(provider = null) }
        summaries.open(session)
        assertNull(summaries.connection.value)
        assertNull(summaries.card.value)

        repository.settings.update { it.copy(provider = AiProvider.Gemini) }
        summaries.open(session)
        assertNull("without a key or a model", summaries.card.value)
        assertEquals(0, session.textExtractions)
    }

    @Test
    fun aPrivatePageIsNeverReadOrSent() {
        val private = page(isPrivate = true)
        assertFalse(private.state.value.canBeSummarized(isPrivateSession = true))

        summaries.open(private)

        assertNull(summaries.card.value)
        assertEquals(0, private.textExtractions)
        assertNothingSent()
    }

    @Test
    fun onlyALoadedWebPageCanBeSummarized() {
        fun canBe(session: FakeEngineSession) = session.state.value.canBeSummarized(isPrivateSession = false)

        assertTrue(canBe(session))
        assertFalse(canBe(FakeEngineSession()))
        session.reload()
        assertFalse("still loading", canBe(session))
    }

    @Test
    fun theFirstTimeTheUserIsToldBeforeThePageIsEvenRead() {
        summaries.open(session)

        assertEquals(SummaryState.Notice, state)
        assertEquals(0, session.textExtractions)
        assertNothingSent()

        summaries.acceptNotice()

        assertEquals(listOf("First", "Second"), (state as SummaryState.Done).lines)
    }

    @Test
    fun theNoticeIsForEachProviderOnce() {
        openAndAccept()
        summaries.close()
        session.loadUrl("https://a.example/other")
        session.finishLoading()
        summaries.open(session)
        assertTrue("$state", state is SummaryState.Done)
        summaries.close()

        runBlocking {
            repository.setProvider(AiProvider.Compatible)
            repository.setAddress("https://b.example/v1")
            repository.setModel(AiProvider.Compatible, "m")
        }
        summaries.open(session)

        assertEquals(SummaryState.Notice, state)
        assertEquals(2, client.asked.size)
    }

    // What is sent

    @Test
    fun thePagesTextIsSentToTheProviderAndNothingElseAboutIt() {
        openAndAccept()

        val (access, request) = client.asked.single()
        assertEquals(AiProvider.Anthropic, access.provider)
        assertEquals("test-key", access.key)
        assertTrue(TEXT in request.messages.single().text)
        assertFalse("a.example" in request.messages.single().text + request.system)
    }

    /** The card says who gets the page, so nobody else may. */
    @Test
    fun aProviderThatChangedMeanwhileGetsNothing() {
        summaries.open(session)
        runBlocking { repository.setModel(AiProvider.Anthropic, "m-2") }

        summaries.acceptNotice()

        assertTrue("$state", state is SummaryState.Failed)
        assertNothingSent()

        summaries.retry()

        assertEquals(
            "m-2",
            summaries.card.value
                ?.connection
                ?.model,
        )
        assertTrue("$state", state is SummaryState.Done)
    }

    @Test
    fun aPageWithoutEnoughTextIsNotSent() {
        session.readableText = null
        openAndAccept()
        assertEquals(SummaryState.NotThisPage(isTooShort = false), state)

        session.readableText = PageText("Back soon.")
        summaries.retry()
        assertEquals(SummaryState.NotThisPage(isTooShort = true), state)
        assertNothingSent()
    }

    // The summary

    @Test
    fun theLinesShowAsTheyArrive() {
        client.gate = CompletableDeferred()
        openAndAccept()
        assertEquals(SummaryState.Writing(listOf("First")), state)

        client.gate?.complete(Unit)

        assertEquals(
            SummaryState.Done(listOf("First", "Second"), isPageCut = false, isArticle = true, isAnswerCut = false),
            state,
        )
    }

    @Test
    fun whatIsCutSaysSo() {
        session.readableText = PageText(TEXT, isArticle = false, isCut = true)
        client.answers = listOf(AiAnswer("* First", AiEnd.Cut))
        openAndAccept()

        assertEquals(
            SummaryState.Done(listOf("First"), isPageCut = true, isArticle = false, isAnswerCut = true),
            state,
        )
    }

    @Test
    fun anEmptyAnswerIsNone() {
        client.answers = listOf(AiAnswer(" \n", AiEnd.Complete))
        openAndAccept()
        assertEquals(SummaryState.Failed(AiProblem.BadAnswer), state)

        client.answers = listOf(AiAnswer("", AiEnd.Cut))
        summaries.retry()
        assertEquals(SummaryState.Failed(AiProblem.TooLong), state)
    }

    @Test
    fun anAnswerWithTooManyLinesSaysThatItsEndIsMissing() {
        client.answers = listOf(AiAnswer("* A point\n".repeat(20), AiEnd.Complete))
        openAndAccept()

        assertTrue((state as SummaryState.Done).isAnswerCut)
    }

    /** As after the user went to Settings from the card. */
    @Test
    fun aSetupThatIsIncompleteByNowSaysSo() {
        client.problem = AiProblem.WrongKey
        openAndAccept()
        runBlocking { repository.removeKey(AiProvider.Anthropic) }

        summaries.retry()
        assertEquals(SummaryState.Failed(AiProblem.NotSetUp), state)

        client.problem = null
        runBlocking { repository.setKey(AiProvider.Anthropic, "", "another-key") }
        summaries.retry()
        assertTrue("$state", state is SummaryState.Done)
    }

    @Test
    fun anAnswerThatBreaksOffLeavesNothing() {
        client.problem = AiProblem.BadAnswer
        openAndAccept()
        assertEquals(SummaryState.Failed(AiProblem.BadAnswer), state)

        client.problem = null
        summaries.retry()
        assertTrue("$state", state is SummaryState.Done)
    }

    @Test
    fun aKeyThatCannotBeReadSaysSo() {
        repository.canDecrypt = false
        openAndAccept()

        assertEquals(SummaryState.Failed(AiProblem.KeyMissing), state)
        assertNothingSent()
    }

    // How long it is kept

    @Test
    fun aSummaryIsKeptWhileItsPageIsOpen() {
        openAndAccept()
        summaries.close()
        assertNull(state)

        summaries.open(session)

        assertTrue(state is SummaryState.Done)
        assertEquals("asked once", 1, client.asked.size)
    }

    @Test
    fun anotherModelSummarizesAnew() {
        openAndAccept()
        summaries.close()
        runBlocking { repository.setModel(AiProvider.Anthropic, "m-2") }

        summaries.open(session)

        assertEquals(listOf("m-1", "m-2"), client.asked.map { it.first.model })
    }

    @Test
    fun aSummaryGoesWithItsPage() {
        openAndAccept()
        session.loadUrl("https://a.example/other")
        assertNull("the card closes", summaries.card.value)
        session.finishLoading()

        summaries.open(session)

        assertEquals(2, client.asked.size)
    }

    @Test
    fun aPlaceOnThePageIsTheSamePage() {
        openAndAccept()
        session.update { it.copy(url = "https://a.example/story#two") }

        assertTrue("$state", state is SummaryState.Done)
    }

    @Test
    fun aSiteWithItsPagesInTheFragmentHasManyPages() {
        session.update { it.copy(url = "https://a.example/#/story/1") }
        openAndAccept()
        session.update { it.copy(url = "https://a.example/#/story/2") }
        assertNull("the card closes", summaries.card.value)

        summaries.open(session)
        summaries.acceptNotice()

        assertEquals(2, client.asked.size)
    }

    @Test
    fun aSummaryGoesWithItsTab() {
        openAndAccept()
        summaries.close()
        tabs.update { it.copy(normalTabs = it.normalTabs.drop(1), activeNormalTabId = "b") }
        tabs.update { it.copy(normalTabs = it.normalTabs + TabModel("a", isPrivate = false), activeNormalTabId = "a") }

        summaries.open(session)

        assertEquals(2, client.asked.size)
    }

    @Test
    fun whatIsUnderWayEndsWithTheCard() {
        val leaving =
            listOf(
                { summaries.close() },
                { tabs.update { it.copy(activeNormalTabId = "b") } },
                { tabs.update { it.copy(mode = BrowsingMode.Private) } },
                { session.reload() },
            )
        for (leave in leaving) {
            tabs.update { it.copy(activeNormalTabId = "a", mode = BrowsingMode.Normal) }
            session.finishLoading()
            val gate = CompletableDeferred<Unit>()
            client.gate = gate
            summaries.open(session)
            summaries.acceptNotice()
            assertTrue("$state", state is SummaryState.Writing)

            leave()
            assertNull(summaries.card.value)
            gate.complete(Unit)

            assertNull(summaries.card.value)
        }
    }

    private companion object {
        val TEXT = "A sentence of a page. ".repeat(20).trim()
    }
}
