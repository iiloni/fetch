package org.iloni.fetch.summary

import kotlinx.coroutines.flow.Flow
import java.time.Duration

/**
 * The models on this phone that can summarize a page (FET-98, a prototype), or null on a channel that
 * has none: `onDeviceSummarizers`, in each channel's own source set, says which. Only dev has any, so
 * neither they nor their library can reach a released app.
 */
class OnDeviceSummarizers(
    /** In the order they are offered; the first is what a page is summarized with unless the user picks. */
    val all: List<PageSummarizer>,
    /**
     * Whether the phone looks able to run them. It is asked whenever the menu opens, so it must be cheap
     * and must not start anything that reports to anyone: a yes may still turn out to be a no.
     */
    val isOffered: () -> Boolean,
)

/** Which of the phone's ways to summarize it is, to tell them apart while comparing them. */
enum class SummaryMethod { Summarization, Prompt }

/** One way to summarize text on this phone. Nothing of it runs before [open]. */
interface PageSummarizer {
    val method: SummaryMethod

    /** The most text it takes, in tokens as [estimateTokens] counts them. */
    val maxTokens: Int

    /** Whether it can work in [language], a BCP 47 tag or null for unknown. */
    fun supports(language: String?): Boolean

    /** The model for text in [language], to be closed after use. */
    fun open(language: String?): SummaryModel
}

/** A model in use. Anything here can fail with a [SummaryException]. */
interface SummaryModel : AutoCloseable {
    suspend fun readiness(): ModelReadiness

    /** Downloads what the model still needs and completes when it is there; collecting less cancels it. */
    fun download(): Flow<DownloadProgress>

    /** The summary of [text] as it grows: each value is all of it so far, and the last one is final. */
    fun summarize(text: String): Flow<String>

    /** What the model calls itself, if it says. */
    suspend fun name(): String?
}

enum class ModelReadiness { Ready, NeedsDownload, Downloading, Unavailable }

data class DownloadProgress(
    val bytes: Long,
    /** Null while the size is unknown. */
    val totalBytes: Long?,
)

/** Why there is no summary. */
enum class SummaryProblem {
    NoText,
    TooShort,
    Language,
    Unavailable,
    Busy,
    LimitReached,
    TooLong,
    InBackground,
    NoSpace,
    NeedsUpdate,
    Failed,
}

/** Its message is only ever [problem] and [code]: a library's own could quote the page. */
class SummaryException(
    val problem: SummaryProblem,
    /** How long to wait before trying again, if the phone says. */
    val retryAfter: Duration? = null,
    /** The library's name for what went wrong. */
    val code: String? = null,
) : Exception(listOfNotNull(problem.name, code).joinToString(": "))
