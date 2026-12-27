package org.iloni.fetch.core.engine.gecko

import android.util.Base64
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.iloni.fetch.core.engine.EngineFavicon
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings

internal fun interface SvgIconDrawer {
    /** [svg], from any website, as the bytes of a PNG, or null when nothing came of it. Called on the main thread. */
    suspend fun draw(
        svg: ByteArray,
        isPrivate: Boolean,
    ): ByteArray?
}

/**
 * Has Gecko draw an SVG, in a page of Fetch's own that nobody sees ([svgIconPage]) and that is closed as soon
 * as it has answered, or after [TIMEOUT_MS] without an answer. The file is only ever an image there, for which
 * Gecko runs no scripts and loads nothing. It is drawn in a content process, never in Fetch's own nor in the one
 * all extensions share, where a file that takes forever would hold up uBlock Origin and with it every page.
 * [CONTEXT] makes that process one no tab is in, and has Gecko end it once the session is closed, by force if the
 * file still keeps it busy. The process other pages without a site share is kept, and would go on drawing for good.
 *
 * One at a time, so that pages full of such files cannot start many processes.
 */
internal class GeckoSvgIconDrawer(
    private val runtime: GeckoRuntime,
    private val worker: CoroutineDispatcher = Dispatchers.Default,
) : SvgIconDrawer {
    private val turn = Mutex()

    override suspend fun draw(
        svg: ByteArray,
        isPrivate: Boolean,
    ): ByteArray? =
        turn.withLock {
            val page = withContext(worker) { svgIconPage(svg).toByteArray() }
            val answer = withTimeoutOrNull(TIMEOUT_MS) { answerOf(page, isPrivate) }
            if (answer == null) null else withContext(worker) { drawnIcon(answer) }
        }

    private suspend fun answerOf(
        page: ByteArray,
        isPrivate: Boolean,
    ): String? {
        val answer = CompletableDeferred<String?>()
        val session =
            GeckoSession(
                GeckoSessionSettings
                    .Builder()
                    .usePrivateMode(isPrivate)
                    .contextId(CONTEXT)
                    .build(),
            )
        session.promptDelegate =
            object : GeckoSession.PromptDelegate {
                override fun onAlertPrompt(
                    session: GeckoSession,
                    prompt: GeckoSession.PromptDelegate.AlertPrompt,
                ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                    answer.complete(prompt.message)
                    return GeckoResult.fromValue(prompt.dismiss())
                }
            }
        session.contentDelegate =
            object : GeckoSession.ContentDelegate {
                override fun onCrash(session: GeckoSession) {
                    answer.complete(null)
                }

                override fun onKill(session: GeckoSession) {
                    answer.complete(null)
                }
            }
        try {
            session.open(runtime)
            // As bytes, which go in base64: an address of plain text loses its line breaks.
            session.load(GeckoSession.Loader().data(page, "text/html"))
            return answer.await()
        } finally {
            session.close()
        }
    }

    private companion object {
        const val CONTEXT = "svg-icons"

        /** Most of it is for a slow device to start a process: drawing an icon takes milliseconds. */
        const val TIMEOUT_MS = 5_000L
    }
}

/**
 * The page that draws [svg] at the size Fetch shows, whatever size the file says it has, and tells the PNG in an
 * alert, the one way a page has to hand its app some text. The file is in it as base64, so nothing in it can end
 * the string it is in, and the page's policy allows nothing but inline images.
 *
 * The file is drawn inside an SVG of Fetch's own: icons stand on a light plate in either theme, and only an
 * `<img>` with a `color-scheme` keeps one that turns white in a dark theme as it is in a light one. A canvas
 * draws an image by itself in the theme of the app.
 */
internal fun svgIconPage(svg: ByteArray): String {
    val size = EngineFavicon.MAX_SIZE_PX
    val policy = "default-src 'none'; img-src data:; style-src 'unsafe-inline'; script-src 'unsafe-inline'"
    return """
        <!doctype html><meta charset="utf-8"><meta http-equiv="Content-Security-Policy" content="$policy">
        <script>
        const file = "data:image/svg+xml;base64,${Base64.encodeToString(svg, Base64.NO_WRAP)}";
        const framed = `<svg xmlns="http://www.w3.org/2000/svg" width="$size" height="$size">
          <foreignObject width="$size" height="$size"><img xmlns="http://www.w3.org/1999/xhtml" src="${'$'}{file}" alt=""
            style="display: block; width: ${size}px; height: ${size}px; object-fit: contain; color-scheme: light"/>
          </foreignObject></svg>`;
        const load = address => new Promise((resolve, reject) => {
          const image = new Image();
          image.onload = () => resolve(image);
          image.onerror = reject;
          image.src = address;
        });
        // The file by itself first, as the frame loads whether or not what is in it does.
        load(file).then(() => load("data:image/svg+xml," + encodeURIComponent(framed))).then(image => {
          const canvas = document.createElement("canvas");
          canvas.width = canvas.height = $size;
          canvas.getContext("2d").drawImage(image, 0, 0);
          alert(canvas.toDataURL("image/png"));
        }).catch(() => alert(""));
        </script>
        """.trimIndent()
}

/** The PNG in what the page answered. It comes from the process that read the file, so it is checked again. */
internal fun drawnIcon(answer: String): ByteArray? =
    answer
        .takeIf { it.startsWith("data:image/png;base64,") && it.length <= MAX_ANSWER_LENGTH }
        ?.let(::dataUriBytes)

private const val MAX_ANSWER_LENGTH = 256 * 1_024
