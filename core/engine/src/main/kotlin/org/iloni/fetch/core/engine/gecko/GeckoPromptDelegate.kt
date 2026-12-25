package org.iloni.fetch.core.engine.gecko

import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import org.iloni.fetch.core.engine.ChoiceMode
import org.iloni.fetch.core.engine.EnginePromptRequest
import org.iloni.fetch.core.engine.EngineRequestQueue
import org.iloni.fetch.core.engine.PromptChoice
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PromptDelegate.AlertPrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.AuthPrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.BasePrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.BeforeUnloadPrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.ButtonPrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.ChoicePrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.FilePrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PromptResponse
import org.mozilla.geckoview.GeckoSession.PromptDelegate.RepostConfirmPrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.TextPrompt

/**
 * Turns GeckoView's prompts into [EnginePromptRequest]s on [queue]. Each prompt's
 * [GeckoResult] completes with whatever answers the request first: the user, Gecko
 * withdrawing the prompt (the page navigated away), or the session closing, which dismisses
 * the whole queue. No result is left pending.
 *
 * Prompts this adapter does not offer yet (colors, dates, logins, sharing) are left to
 * GeckoView's defaults, which dismiss them; pages then fall back to their own controls.
 */
internal class GeckoPromptDelegate(
    private val context: Context,
    private val queue: EngineRequestQueue<EnginePromptRequest>,
    /** The page has the user asked whether to leave it, and whether they chose to stay. */
    private val onLeaveAsked: () -> Unit = {},
    private val onStay: () -> Unit = {},
) : GeckoSession.PromptDelegate {
    override fun onAlertPrompt(
        session: GeckoSession,
        prompt: AlertPrompt,
    ): GeckoResult<PromptResponse> = askPrompt(queue, prompt, ::alertRequest)

    override fun onButtonPrompt(
        session: GeckoSession,
        prompt: ButtonPrompt,
    ): GeckoResult<PromptResponse> = askPrompt(queue, prompt, ::confirmRequest)

    override fun onTextPrompt(
        session: GeckoSession,
        prompt: TextPrompt,
    ): GeckoResult<PromptResponse> = askPrompt(queue, prompt, ::textRequest)

    override fun onAuthPrompt(
        session: GeckoSession,
        prompt: AuthPrompt,
    ): GeckoResult<PromptResponse> = askPrompt(queue, prompt, ::authRequest)

    override fun onChoicePrompt(
        session: GeckoSession,
        prompt: ChoicePrompt,
    ): GeckoResult<PromptResponse> = askPrompt(queue, prompt, ::choiceRequest)

    override fun onFilePrompt(
        session: GeckoSession,
        prompt: FilePrompt,
    ): GeckoResult<PromptResponse> {
        // A folder upload needs a directory tree picker Fetch does not offer yet.
        if (prompt.type == FilePrompt.Type.FOLDER) return GeckoResult.fromValue(prompt.dismiss())
        return askPrompt(queue, prompt) { file, respond -> fileRequest(file, context, respond) }
    }

    override fun onBeforeUnloadPrompt(
        session: GeckoSession,
        prompt: BeforeUnloadPrompt,
    ): GeckoResult<PromptResponse> {
        onLeaveAsked()
        return askPrompt(queue, prompt) { current, respond -> beforeUnloadRequest(current, respond, onStay) }
    }

    override fun onRepostConfirmPrompt(
        session: GeckoSession,
        prompt: RepostConfirmPrompt,
    ): GeckoResult<PromptResponse> = askPrompt(queue, prompt, ::resubmitRequest)
}

/**
 * Queues [prompt] as the request [build] makes of it and returns the result GeckoView waits
 * on, completed by whichever answer comes first. Gecko withdrawing the prompt (navigation, a
 * closed frame) dismisses the request; Gecko updating it (a `<select>` whose options
 * changed) replaces the request in place, answering through the updated prompt.
 */
internal fun <P : BasePrompt> askPrompt(
    queue: EngineRequestQueue<EnginePromptRequest>,
    prompt: P,
    build: (P, respond: (PromptResponse) -> Unit) -> EnginePromptRequest,
): GeckoResult<PromptResponse> {
    val result = GeckoResult<PromptResponse>()
    val respond: (PromptResponse) -> Unit = { response -> result.complete(response) }
    val promptType = prompt.javaClass

    fun track(
        current: P,
        request: EnginePromptRequest,
    ) {
        current.delegate =
            object : GeckoSession.PromptDelegate.PromptInstanceDelegate {
                override fun onPromptDismiss(prompt: BasePrompt) = request.dismiss()

                override fun onPromptUpdate(prompt: BasePrompt) {
                    if (request.isComplete || !promptType.isInstance(prompt)) return
                    val updated = promptType.cast(prompt)
                    val replacement = build(updated, respond)
                    track(updated, replacement)
                    queue.replace(request, replacement)
                }
            }
    }

    val request = build(prompt, respond)
    track(prompt, request)
    queue.add(request)
    return result
}

// Each GeckoView prompt as a request. The answers call the prompt's own confirm or dismiss and
// pass the response on, so they are tested with prompts built in the test, without a runtime.

internal fun alertRequest(
    prompt: AlertPrompt,
    respond: (PromptResponse) -> Unit,
) = EnginePromptRequest.Alert(
    title = prompt.title.orEmpty(),
    message = prompt.message.orEmpty(),
    onDismiss = { respond(prompt.dismiss()) },
)

internal fun confirmRequest(
    prompt: ButtonPrompt,
    respond: (PromptResponse) -> Unit,
) = EnginePromptRequest.Confirm(
    title = prompt.title.orEmpty(),
    message = prompt.message.orEmpty(),
    onResult = { confirmed ->
        respond(prompt.confirm(if (confirmed) ButtonPrompt.Type.POSITIVE else ButtonPrompt.Type.NEGATIVE))
    },
    onDismiss = { respond(prompt.dismiss()) },
)

internal fun textRequest(
    prompt: TextPrompt,
    respond: (PromptResponse) -> Unit,
) = EnginePromptRequest.TextPrompt(
    title = prompt.title.orEmpty(),
    message = prompt.message.orEmpty(),
    defaultValue = prompt.defaultValue.orEmpty(),
    onSubmit = { text -> respond(prompt.confirm(text)) },
    onDismiss = { respond(prompt.dismiss()) },
)

internal fun authRequest(
    prompt: AuthPrompt,
    respond: (PromptResponse) -> Unit,
): EnginePromptRequest.HttpAuth {
    val options = prompt.authOptions
    val flags = options.flags
    val passwordOnly = flags and AuthPrompt.AuthOptions.Flags.ONLY_PASSWORD != 0
    return EnginePromptRequest.HttpAuth(
        title = prompt.title.orEmpty(),
        message = prompt.message.orEmpty(),
        host = displayHost(options.uri.orEmpty()),
        username = options.username.orEmpty(),
        passwordOnly = passwordOnly,
        previousFailed = flags and AuthPrompt.AuthOptions.Flags.PREVIOUS_FAILED != 0,
        isProxy = flags and AuthPrompt.AuthOptions.Flags.PROXY != 0,
        onSubmit = { username, password ->
            respond(if (passwordOnly) prompt.confirm(password) else prompt.confirm(username, password))
        },
        onDismiss = { respond(prompt.dismiss()) },
    )
}

internal fun choiceRequest(
    prompt: ChoicePrompt,
    respond: (PromptResponse) -> Unit,
): EnginePromptRequest.Choice {
    val mode =
        when (prompt.type) {
            ChoicePrompt.Type.MULTIPLE -> ChoiceMode.Multiple
            ChoicePrompt.Type.MENU -> ChoiceMode.Menu
            else -> ChoiceMode.Single
        }
    return EnginePromptRequest.Choice(
        title = prompt.title.orEmpty(),
        message = prompt.message.orEmpty(),
        mode = mode,
        choices = prompt.choices.orEmpty().map { it.toPromptChoice() },
        onSelect = { ids ->
            respond(
                if (mode ==
                    ChoiceMode.Multiple
                ) {
                    prompt.confirm(ids.toTypedArray())
                } else {
                    prompt.confirm(ids.first())
                },
            )
        },
        onDismiss = { respond(prompt.dismiss()) },
    )
}

internal fun fileRequest(
    prompt: FilePrompt,
    context: Context,
    respond: (PromptResponse) -> Unit,
    extensionToMimeType: (String) -> String? = { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) },
) = EnginePromptRequest.FileChooser(
    title = prompt.title.orEmpty(),
    mimeTypes = fileChooserMimeTypes(prompt.mimeTypes, extensionToMimeType),
    multiple = prompt.type == FilePrompt.Type.MULTIPLE,
    prefersCapture = prompt.capture != FilePrompt.Capture.NONE,
    onSelect = { uris ->
        // GeckoView reads content:// documents itself, through the resolver.
        val response =
            if (uris.size ==
                1
            ) {
                prompt.confirm(context, uris.first())
            } else {
                prompt.confirm(context, uris.toTypedArray<Uri>())
            }
        respond(response)
    },
    onDismiss = { respond(prompt.dismiss()) },
)

internal fun beforeUnloadRequest(
    prompt: BeforeUnloadPrompt,
    respond: (PromptResponse) -> Unit,
    onStay: () -> Unit = {},
) = EnginePromptRequest.BeforeUnload(
    title = prompt.title.orEmpty(),
    onResult = { leave ->
        if (!leave) onStay()
        respond(prompt.confirm(if (leave) AllowOrDeny.ALLOW else AllowOrDeny.DENY))
    },
)

internal fun resubmitRequest(
    prompt: RepostConfirmPrompt,
    respond: (PromptResponse) -> Unit,
) = EnginePromptRequest.Resubmit(
    title = prompt.title.orEmpty(),
    onResult = { resend -> respond(prompt.confirm(if (resend) AllowOrDeny.ALLOW else AllowOrDeny.DENY)) },
)

internal fun ChoicePrompt.Choice.toPromptChoice(): PromptChoice =
    PromptChoice(
        id = id.orEmpty(),
        label = label.orEmpty(),
        enabled = !disabled,
        selected = selected,
        isSeparator = separator,
        children = items.orEmpty().map { it.toPromptChoice() },
    )

/**
 * What a file input accepts, as MIME types a document picker understands. A page's `accept`
 * mixes MIME types (`image/png`, `video/` plus `*`) and extensions (`.pdf`); extensions are
 * looked up, unknown ones dropped. Accepting nothing recognizable means accepting anything,
 * as the page's input would.
 */
internal fun fileChooserMimeTypes(
    accept: Array<String>?,
    extensionToMimeType: (String) -> String?,
): List<String> {
    val types =
        accept
            .orEmpty()
            .map { it.trim().lowercase() }
            .mapNotNull { token ->
                when {
                    token.startsWith('.') -> extensionToMimeType(token.removePrefix("."))
                    token.contains('/') -> token
                    else -> null
                }
            }.distinct()
    return types.ifEmpty { listOf(EnginePromptRequest.FileChooser.ANY_MIME_TYPE) }
}

/** The host to show for [uri], the whole of it when it has none. */
internal fun displayHost(uri: String): String = Uri.parse(uri).host?.takeIf { it.isNotEmpty() } ?: uri
