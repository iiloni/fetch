package org.iloni.fetch.summary

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.io.File
import java.time.Duration

/** Debug builds only, and only once this file is in the app's own files: see [fakeSummarizers]. */
internal const val FAKE_SUMMARIZER_FILE = "fake-summarizer"

/**
 * A made-up model, to look at the card on an emulator, which has no real one. What the file [script]
 * holds decides how it goes, read anew each time: `download`, `busy`, `limit`, `unavailable`, or
 * anything else for a summary.
 *
 *     adb shell "run-as org.iloni.fetch.dev sh -c 'echo limit > files/fake-summarizer'"
 */
internal fun fakeSummarizers(script: File): OnDeviceSummarizers =
    OnDeviceSummarizers(SummaryMethod.entries.map { FakeSummarizer(it, script) }) { true }

private class FakeSummarizer(
    override val method: SummaryMethod,
    private val script: File,
) : PageSummarizer {
    override val maxTokens = 3_500

    override fun supports(language: String?) =
        method == SummaryMethod.Prompt || language == null || language.startsWith("en")

    override fun open(language: String?): SummaryModel =
        object : SummaryModel {
            private val plan = runCatching { script.readText().trim() }.getOrDefault("")

            override suspend fun readiness() =
                when (plan) {
                    "download" -> ModelReadiness.NeedsDownload
                    "unavailable" -> ModelReadiness.Unavailable
                    else -> ModelReadiness.Ready
                }

            override fun download(): Flow<DownloadProgress> =
                flow {
                    for (step in 0..DOWNLOAD_STEPS) {
                        emit(DownloadProgress(step * STEP_BYTES, DOWNLOAD_STEPS * STEP_BYTES))
                        delay(STEP_MS)
                    }
                }

            override fun summarize(text: String): Flow<String> =
                flow {
                    delay(FIRST_TEXT_MS)
                    when (plan) {
                        "busy" -> throw SummaryException(SummaryProblem.Busy)
                        "limit" -> throw SummaryException(SummaryProblem.LimitReached, Duration.ofHours(1))
                    }
                    val soFar = StringBuilder()
                    // Not a summary, and it says so.
                    for (word in "* Fake summary for looking at the card.\n* No model ran.\n* <b>Not bold</b>".split(
                        ' ',
                    )) {
                        emit(soFar.append(word).append(' ').toString())
                        delay(STEP_MS)
                    }
                }

            override suspend fun name() = "fake"

            override fun close() = Unit
        }

    private companion object {
        const val DOWNLOAD_STEPS = 40
        const val STEP_BYTES = 1_000_000L
        const val STEP_MS = 100L
        const val FIRST_TEXT_MS = 800L
    }
}
