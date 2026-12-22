package org.iloni.fetch.core.engine.gecko

import kotlinx.coroutines.flow.MutableSharedFlow
import org.iloni.fetch.core.engine.DownloadRequest
import org.iloni.fetch.core.engine.EngineEvent
import org.iloni.fetch.core.engine.downloadRequestOf
import org.mozilla.geckoview.WebResponse

/**
 * [this] as a download that carries Gecko's body stream. Gecko holds the response back until its
 * first read, so it costs nothing while the user decides.
 */
internal fun WebResponse.toDownloadRequest(
    pageUrl: String?,
    isPrivate: Boolean,
): DownloadRequest =
    downloadRequestOf(
        url = uri,
        responseHeaders = headers,
        pageUrl = pageUrl,
        isPrivate = isPrivate,
        skipConfirmation = skipConfirmation,
        body = body,
    )

/**
 * Hands [request] and its body to whoever follows the session, or closes it when nobody does. The
 * app's collector never suspends and shares the main thread with Gecko's callbacks, so the
 * buffer does not fill up and drop one unclosed.
 */
internal fun MutableSharedFlow<EngineEvent>.offerDownload(request: DownloadRequest) {
    val delivered = subscriptionCount.value > 0 && tryEmit(EngineEvent.DownloadRequested(request))
    if (!delivered) request.close()
}
