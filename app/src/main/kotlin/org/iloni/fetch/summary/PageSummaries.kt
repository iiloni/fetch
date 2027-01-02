package org.iloni.fetch.summary

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.iloni.fetch.ai.AiClient
import org.iloni.fetch.ai.AiEnd
import org.iloni.fetch.ai.AiException
import org.iloni.fetch.ai.AiProblem
import org.iloni.fetch.browser.BrowserTabsState
import org.iloni.fetch.core.data.ai.AiConnection
import org.iloni.fetch.core.data.ai.AiKeyUnreadableException
import org.iloni.fetch.core.data.ai.AiRepository
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.EngineSessionState
import org.iloni.fetch.core.engine.LinkKind
import java.io.IOException

/** The summary of the page in tab [tabId], by [connection]. */
data class SummaryCard(
    val tabId: String,
    val connection: AiConnection,
    val state: SummaryState,
)

sealed interface SummaryState {
    /** What is sent and to whom, before the first time. */
    data object Notice : SummaryState

    /** Reading the page, or waiting for the first words. */
    data object Preparing : SummaryState

    /** The summary as it arrives. */
    data class Writing(
        val lines: List<String>,
    ) : SummaryState

    data class Done(
        val lines: List<String>,
        /** Whether the page had more text than was sent. */
        val isPageCut: Boolean,
        val isArticle: Boolean,
        /** Whether its end is missing: the model was stopped at a limit, or wrote more than a summary. */
        val isAnswerCut: Boolean,
    ) : SummaryState

    /** The page itself has nothing to summarize. */
    data class NotThisPage(
        val isTooShort: Boolean,
    ) : SummaryState

    data class Failed(
        val problem: AiProblem,
    ) : SummaryState
}

/**
 * Summaries of web pages by the user's own AI provider (spec: AI), of the active regular tab's page and only
 * when the user asks: nothing else here sends anything. One card shows at a time. Closing it, showing
 * another tab, or its page or tab going away ends what is under way.
 *
 * A finished summary is kept in memory while its page stays open, so that opening it again costs nothing.
 * Nothing here is written to disk, and nothing of a page or an answer is logged.
 *
 * Call it on the main thread.
 */
class PageSummaries(
    private val scope: CoroutineScope,
    private val tabs: StateFlow<BrowserTabsState>,
    private val repository: AiRepository,
    private val client: AiClient,
) {
    private val mutableCard = MutableStateFlow<SummaryCard?>(null)

    /** The open card, or null. */
    val card: StateFlow<SummaryCard?> = mutableCard.asStateFlow()

    /** What makes the summaries, once the user has set it up. */
    val connection: StateFlow<AiConnection?> =
        repository.settings
            .map { settings -> settings.current?.takeIf { it.isReady } }
            .stateIn(scope, SharingStarted.Eagerly, null)

    /** A page that was summarized: gone once its session shows another, or loads it again. */
    private class Page(
        val session: EngineSession,
    ) {
        var watcher: Job? = null
        var summary: Pair<AiConnection, SummaryState.Done>? = null
    }

    private val pages = mutableMapOf<String, Page>()
    private var work: Job? = null

    init {
        scope.launch {
            tabs.collect { state ->
                if (mutableCard.value?.let { it.tabId != state.activeTabId } == true) close()
                pages.keys.filter { state.find(it) == null }.forEach(::forget)
            }
        }
    }

    /** Opens the card for the page of the active tab, [session], and has it summarized once the user knows what that sends. */
    fun open(session: EngineSession) {
        val tabId = tabs.value.activeTabId ?: return
        if (!session.state.value.canBeSummarized(session.isPrivate)) return
        val connection = connection.value ?: return
        if (pages[tabId]?.session !== session) {
            forget(tabId)
            pages[tabId] = Page(session).also { it.watcher = watch(tabId, session) }
        }
        start(tabId, connection)
    }

    /** The user goes on from [SummaryState.Notice], for the address that it names. */
    fun acceptNotice() {
        val open = mutableCard.value?.takeIf { it.state == SummaryState.Notice } ?: return
        val accepted = open.connection.copy(isNoticeAccepted = true)
        scope.launch {
            try {
                repository.acceptNotice(accepted)
            } catch (e: IOException) {
                // It is asked again another time.
                Log.w(LOG_TAG, "Not stored: ${e.javaClass.simpleName}")
            }
        }
        start(open.tabId, accepted)
    }

    /** Once more, with what is set up by now. */
    fun retry() {
        val open = mutableCard.value ?: return
        if (open.state !is SummaryState.Failed && open.state !is SummaryState.NotThisPage) return
        val connection = connection.value
        if (connection == null) {
            // Something of it was removed in Settings meanwhile.
            show(SummaryState.Failed(AiProblem.NotSetUp))
            return
        }
        // Going on from the notice may not be stored yet.
        val wasAccepted = open.connection.isNoticeAccepted && connection.address == open.connection.address
        val isAccepted = connection.isNoticeAccepted || (wasAccepted && connection.provider == open.connection.provider)
        start(open.tabId, connection.copy(isNoticeAccepted = isAccepted))
    }

    /** Closes the card and ends what it was waiting for. */
    fun close() {
        val tabId = mutableCard.value?.tabId ?: return
        work?.cancel()
        work = null
        mutableCard.value = null
        // Only a summary is worth following the page for.
        if (pages[tabId]?.summary == null) forget(tabId)
    }

    private fun forget(tabId: String) {
        pages.remove(tabId)?.watcher?.cancel()
        if (mutableCard.value?.tabId == tabId) close()
    }

    /** Forgets the page as soon as its session leaves it. */
    private fun watch(
        tabId: String,
        session: EngineSession,
    ): Job {
        val url = session.state.value.documentUrl
        return scope.launch {
            session.state.first { it.isLoading || it.documentUrl != url }
            forget(tabId)
        }
    }

    private fun start(
        tabId: String,
        connection: AiConnection,
    ) {
        work?.cancel()
        work = null
        val page = pages[tabId] ?: return
        val known = page.summary?.takeIf { (by, _) -> by.isSameAs(connection) }?.second
        val isWaiting = known == null && connection.isNoticeAccepted
        mutableCard.value =
            SummaryCard(
                tabId,
                connection,
                known ?: if (isWaiting) SummaryState.Preparing else SummaryState.Notice,
            )
        if (!isWaiting) return
        work =
            scope.launch {
                val end =
                    try {
                        summarize(page.session, connection)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: AiException) {
                        Log.w(LOG_TAG, "No summary: ${e.message}")
                        SummaryState.Failed(e.problem)
                    } catch (_: AiKeyUnreadableException) {
                        SummaryState.Failed(AiProblem.KeyMissing)
                    } catch (e: Exception) {
                        // Its message could quote the page.
                        Log.w(LOG_TAG, "No summary: ${e.javaClass.simpleName}")
                        SummaryState.Failed(AiProblem.BadAnswer)
                    }
                ensureActive()
                if (end is SummaryState.Done) page.summary = connection to end
                show(end)
            }
    }

    private fun show(state: SummaryState) = mutableCard.update { it?.copy(state = state) }

    private suspend fun summarize(
        session: EngineSession,
        connection: AiConnection,
    ): SummaryState {
        val page = session.extractText()
        if (page == null || page.text.isBlank()) return SummaryState.NotThisPage(isTooShort = false)
        if (page.text.length < MIN_CHARS) return SummaryState.NotThisPage(isTooShort = true)
        val access = repository.access(connection.provider)
        // It was changed in Settings just now: what the card says is not where this would go.
        if (access.address != connection.address || access.model != connection.model) {
            throw AiException(AiProblem.BadRequest)
        }
        var summary = SummaryText(emptyList())
        var end = AiEnd.Complete
        client.ask(access, summaryRequest(page)).collect { answer ->
            summary = summaryIn(answer.text)
            answer.end?.let { end = it }
            if (summary.lines.isNotEmpty() && answer.end == null) show(SummaryState.Writing(summary.lines))
        }
        if (summary.lines.isEmpty()) {
            throw AiException(if (end == AiEnd.Cut) AiProblem.TooLong else AiProblem.BadAnswer)
        }
        return SummaryState.Done(
            lines = summary.lines,
            isPageCut = page.isCut,
            isArticle = page.isArticle,
            isAnswerCut = end == AiEnd.Cut || summary.isCut,
        )
    }

    companion object {
        /** Less than that is quicker read than summarized. */
        const val MIN_CHARS = 200
        private const val LOG_TAG = "FetchSummary"
    }
}

/** Whether there is a web page here to summarize, never one of a private tab. */
internal fun EngineSessionState.canBeSummarized(isPrivateSession: Boolean): Boolean =
    !isPrivateSession && !isPrivate && !isBlank && hasPage && !isLoading && LinkKind.of(url) == LinkKind.Web

/** Where the page is. A fragment is a place on it, but for the sites that have their pages in there, as in `#/story/2`. */
private val EngineSessionState.documentUrl: String
    get() = if (url.substringAfter('#', "").firstOrNull() in ROUTE_STARTS) url else url.substringBefore('#')

private val ROUTE_STARTS = setOf('/', '!')
