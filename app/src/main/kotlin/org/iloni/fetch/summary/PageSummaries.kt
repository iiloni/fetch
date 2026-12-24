package org.iloni.fetch.summary

import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.iloni.fetch.browser.BrowserTabsState
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.EngineSessionState
import org.iloni.fetch.core.engine.LinkKind
import org.iloni.fetch.core.engine.PageText
import java.time.Duration
import java.time.Instant

/** The summary card over the page in tab [tabId]. */
data class SummaryCard(
    val tabId: String,
    val method: SummaryMethod,
    val state: SummaryState,
)

sealed interface SummaryState {
    /** Reading the page, or waiting for the model's first words. */
    data object Preparing : SummaryState

    /** What using the model sends to its maker, before any of it runs. */
    data object Notice : SummaryState

    /** The model is not on the phone yet. */
    data object NeedsDownload : SummaryState

    data class Downloading(
        val progress: DownloadProgress?,
    ) : SummaryState

    /** The summary as it arrives. */
    data class Writing(
        val lines: List<String>,
    ) : SummaryState

    data class Done(
        val lines: List<String>,
        val details: SummaryDetails,
    ) : SummaryState

    data class Stopped(
        val problem: SummaryProblem,
        /** When to try again, if the phone says. */
        val retryAt: Instant? = null,
        /** The language that is not supported, or the library's name for the failure. */
        val detail: String? = null,
    ) : SummaryState
}

/** For judging the prototype. */
data class SummaryDetails(
    val wordsRead: Int,
    val isCut: Boolean,
    val isArticle: Boolean,
    /** From asking the model for it, without the time the user took to answer or a download did. */
    val firstText: Duration,
    val total: Duration,
    val model: String?,
)

/**
 * Summaries of web pages by a model on the phone (FET-98, a prototype), of the active regular tab's
 * page and only when the user asks. One card shows at a time. Closing it, showing another tab, or its
 * page or tab going away cancels what is under way.
 *
 * A finished summary is kept in memory while its page stays open, so asking again costs nothing.
 * Nothing here is written to disk or logged.
 *
 * Call it on the main thread.
 */
class PageSummaries(
    private val scope: CoroutineScope,
    private val tabs: StateFlow<BrowserTabsState>,
    private val summarizers: OnDeviceSummarizers,
    private val uptimeMs: () -> Long = SystemClock::elapsedRealtime,
    private val now: () -> Instant = Instant::now,
) {
    private val mutableCard = MutableStateFlow<SummaryCard?>(null)

    /** The open card, or null. */
    val card: StateFlow<SummaryCard?> = mutableCard.asStateFlow()

    val methods: List<SummaryMethod> get() = summarizers.all.map { it.method }

    /** A page that was summarized: gone once its session shows another, or loads it again. */
    private class Page(
        val session: EngineSession,
        val summaries: MutableMap<SummaryMethod, SummaryState.Done> = mutableMapOf(),
    ) {
        var watcher: Job? = null
    }

    private val pages = mutableMapOf<String, Page>()
    private var work: Job? = null
    private var method = summarizers.all.first().method
    private var noticeAccepted = false
    private var downloadAccepted = false

    init {
        scope.launch {
            tabs.collect { state ->
                if (mutableCard.value?.let { it.tabId != state.activeTabId } == true) close()
                pages.keys.filter { state.find(it) == null }.forEach(::forget)
            }
        }
    }

    /** Whether the page in [session] can be summarized, as far as can be told without starting a model. */
    fun isOfferedFor(
        session: EngineSession?,
        page: EngineSessionState,
    ): Boolean =
        session != null && !session.isPrivate && !page.isPrivate && !page.isBlank && !page.isLoading &&
            LinkKind.of(page.url) == LinkKind.Web && summarizers.isOffered()

    /** Opens the card for the page of the active tab, [session]. */
    fun open(session: EngineSession) {
        val tabId = tabs.value.activeTabId ?: return
        if (!isOfferedFor(session, session.state.value)) return
        if (pages[tabId]?.session !== session) {
            forget(tabId)
            pages[tabId] = Page(session).also { it.watcher = watch(tabId, session) }
        }
        start(tabId)
    }

    /** Summarizes the page the other way, to compare. */
    fun choose(method: SummaryMethod) {
        val tabId = mutableCard.value?.tabId ?: return
        if (method == this.method) return
        this.method = method
        // Each may have a download of its own.
        downloadAccepted = false
        start(tabId)
    }

    /** The user goes on from [SummaryState.Notice], for as long as the app runs. */
    fun acceptNotice() {
        if (mutableCard.value?.state != SummaryState.Notice) return
        noticeAccepted = true
        retry()
    }

    /** The user wants the model downloaded. */
    fun acceptDownload() {
        if (mutableCard.value?.state != SummaryState.NeedsDownload) return
        downloadAccepted = true
        retry()
    }

    fun retry() {
        mutableCard.value?.let { start(it.tabId) }
    }

    /** Closes the card and stops what it was waiting for. */
    fun close() {
        val tabId = mutableCard.value?.tabId ?: return
        work?.cancel()
        work = null
        downloadAccepted = false
        mutableCard.value = null
        // Only a summary is worth following the page for.
        if (pages[tabId]?.summaries?.isEmpty() == true) forget(tabId)
    }

    private fun forget(tabId: String) {
        pages.remove(tabId)?.watcher?.cancel()
        if (mutableCard.value?.tabId == tabId) close()
    }

    /** Forgets the page as soon as its session leaves it. A fragment is a place on the same page. */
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

    private fun start(tabId: String) {
        work?.cancel()
        val page = pages[tabId] ?: return
        val summarizer = summarizers.all.first { it.method == method }
        val known = page.summaries[method]
        mutableCard.value = SummaryCard(tabId, method, known ?: SummaryState.Preparing)
        if (known != null) return
        work =
            scope.launch {
                val end =
                    try {
                        summarize(page.session, summarizer)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: SummaryException) {
                        SummaryState.Stopped(e.problem, e.retryAfter?.let(now()::plus), e.code)
                    } catch (e: Exception) {
                        // Its message could quote the page.
                        Log.w(LOG_TAG, "Summary failed with ${e.javaClass.simpleName}")
                        SummaryState.Stopped(SummaryProblem.Failed, detail = e.javaClass.simpleName)
                    }
                if (end is SummaryState.Done) page.summaries[summarizer.method] = end
                show(end)
            }
    }

    private fun show(state: SummaryState) = mutableCard.update { it?.copy(state = state) }

    /** Each step that needs the user ends here; their answer starts over, with that step behind them. */
    private suspend fun summarize(
        session: EngineSession,
        summarizer: PageSummarizer,
    ): SummaryState {
        val page = session.extractText()
        if (page == null || page.text.isBlank()) return SummaryState.Stopped(SummaryProblem.NoText)
        if (page.text.length < MIN_CHARS) return SummaryState.Stopped(SummaryProblem.TooShort)
        if (!summarizer.supports(page.language)) {
            return SummaryState.Stopped(SummaryProblem.Language, detail = page.language)
        }
        if (!noticeAccepted) return SummaryState.Notice
        return summarizer.open(page.language).use { model ->
            val readiness = model.readiness()
            when (readiness) {
                ModelReadiness.Ready -> {
                    Unit
                }

                ModelReadiness.Unavailable -> {
                    return SummaryState.Stopped(SummaryProblem.Unavailable)
                }

                ModelReadiness.NeedsDownload, ModelReadiness.Downloading -> {
                    if (readiness == ModelReadiness.NeedsDownload && !downloadAccepted) {
                        return SummaryState.NeedsDownload
                    }
                    show(SummaryState.Downloading(null))
                    model.download().collect { show(SummaryState.Downloading(it)) }
                    show(SummaryState.Preparing)
                }
            }
            write(page, summarizer, model)
        }
    }

    private suspend fun write(
        page: PageText,
        summarizer: PageSummarizer,
        model: SummaryModel,
    ): SummaryState {
        val name = model.name()
        val started = uptimeMs()
        var read = fitToModel(page.text, summarizer.maxTokens)
        var firstText: Long? = null
        var lines = emptyList<String>()

        suspend fun run() =
            model.summarize(read.text).collect { summary ->
                lines = summaryLines(summary)
                if (lines.isNotEmpty()) {
                    if (firstText == null) firstText = uptimeMs()
                    show(SummaryState.Writing(lines))
                }
            }
        try {
            run()
        } catch (e: SummaryException) {
            // The estimate was off for this text: once more, with clearly less of it.
            if (e.problem != SummaryProblem.TooLong || firstText != null) throw e
            read = fitToModel(page.text, summarizer.maxTokens * 3 / 5)
            run()
        }
        if (lines.isEmpty()) return SummaryState.Stopped(SummaryProblem.Failed)
        val ended = uptimeMs()
        return SummaryState.Done(
            lines,
            SummaryDetails(
                wordsRead = countWords(read.text, page.language),
                isCut = read.isCut || page.isCut,
                isArticle = page.isArticle,
                firstText = Duration.ofMillis((firstText ?: ended) - started),
                total = Duration.ofMillis(ended - started),
                model = name,
            ),
        )
    }

    companion object {
        /** What the Summarization API asks for at least; less than that is quicker read than summarized. */
        const val MIN_CHARS = 400
        private const val LOG_TAG = "FetchSummary"
    }
}

private val EngineSessionState.documentUrl: String get() = url.substringBefore('#')
