package org.iloni.fetch.core.engine.gecko

import androidx.annotation.OptIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import org.iloni.fetch.core.engine.PageText
import org.iloni.fetch.core.engine.pageTextOf
import org.mozilla.geckoview.ExperimentalGeckoViewApi
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.PageExtractionController.ContentParams

/**
 * The page's text through GeckoView's page extraction, which is experimental: anything it fails with,
 * or an answer that never comes, is a page without text.
 */
@OptIn(ExperimentalGeckoViewApi::class)
internal suspend fun GeckoSession.readPageText(maxChars: Int): PageText? =
    withTimeoutOrNull(EXTRACTION_TIMEOUT_MS) {
        try {
            val extractor = sessionPageExtractor
            val metadata = extractor.pageMetadata.await()
            val content = extractor.getPageContent(ContentParams(true, true)).await()
            content?.let { pageTextOf(it, metadata?.language, metadata?.isReaderable == true, maxChars) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

private const val EXTRACTION_TIMEOUT_MS = 10_000L
