package org.iloni.fetch.summary

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/** A model that does what the test sets, and keeps count of what was asked of it. */
class FakeSummarizer(
    override val method: SummaryMethod = SummaryMethod.Summarization,
    override val maxTokens: Int = 1_000,
) : PageSummarizer {
    var languages: Set<String>? = null
    var readiness = ModelReadiness.Ready
    var problem: SummaryException? = null

    /** More tokens than this are too many, whatever [maxTokens] says. */
    var reallyTakes = Int.MAX_VALUE

    /** When set, a summary stops after its first text, and a download after its first bytes, until this completes. */
    var gate: CompletableDeferred<Unit>? = null

    var opened = 0
    var closed = 0
    var downloads = 0
    var cancelled = 0
    val read = mutableListOf<String>()

    override fun supports(language: String?) = languages?.contains(language) ?: true

    override fun open(language: String?): SummaryModel {
        opened++
        return object : SummaryModel {
            override suspend fun readiness() = readiness

            override fun download(): Flow<DownloadProgress> =
                flow {
                    downloads++
                    emit(DownloadProgress(1, 10))
                    pause()
                    readiness = ModelReadiness.Ready
                }

            override fun summarize(text: String): Flow<String> =
                flow {
                    read += text
                    if (estimateTokens(text) > reallyTakes) throw SummaryException(SummaryProblem.TooLong)
                    problem?.let { throw it }
                    emit("* First")
                    pause()
                    emit("* First\n* Second")
                }

            override suspend fun name() = "fake-model"

            override fun close() {
                closed++
            }
        }
    }

    private suspend fun pause() {
        try {
            gate?.await()
        } catch (e: kotlinx.coroutines.CancellationException) {
            cancelled++
            throw e
        }
    }
}
