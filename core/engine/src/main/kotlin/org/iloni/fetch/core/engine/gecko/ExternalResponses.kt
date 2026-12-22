package org.iloni.fetch.core.engine.gecko

import kotlinx.coroutines.flow.MutableSharedFlow
import org.iloni.fetch.core.engine.DownloadRequest
import org.iloni.fetch.core.engine.EngineEvent
import org.iloni.fetch.core.engine.downloadRequestOf
import org.mozilla.geckoview.WebResponse

/**
 * [this] as a download that carries Gecko's body stream. Gecko holds the response back until its
 * first read, so it costs nothing while the user decides. A read waits [READ_TIMEOUT_MS] for bytes.
 */
internal fun WebResponse.toDownloadRequest(
    pageUrl: String?,
    isPrivate: Boolean,
): DownloadRequest {
    setReadTimeoutMillis(READ_TIMEOUT_MS)
    return downloadRequestOf(
        url = uri,
        responseHeaders = headers,
        pageUrl = pageUrl,
        isPrivate = isPrivate,
        skipConfirmation = skipConfirmation,
        body = body,
    )
}

/**
 * How long a download may go without a byte. GeckoView's 30 s would throw a file away over a short
 * loss of signal; Gecko itself gives a silent server five minutes.
 */
internal const val READ_TIMEOUT_MS = 5 * 60 * 1_000L

/**
 * Hands [request] and its body to whoever follows the session, or closes it when nobody does. The
 * app's collector never suspends and shares the main thread with Gecko's callbacks, so the
 * buffer does not fill up and drop one unclosed.
 */
internal fun MutableSharedFlow<EngineEvent>.offerDownload(request: DownloadRequest) {
    val delivered = subscriptionCount.value > 0 && tryEmit(EngineEvent.DownloadRequested(request))
    if (!delivered) request.close()
}
