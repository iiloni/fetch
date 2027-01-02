package org.iloni.fetch.ai

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import org.iloni.fetch.core.data.ai.AiAccess
import org.iloni.fetch.core.data.ai.AiProvider
import java.io.InputStream

enum class AiRole { User, Model }

data class AiMessage(
    val role: AiRole,
    val text: String,
)

/** What a model is asked: how to go about it ([system]), then the conversation so far, whose last message is the user's. */
class AiRequest(
    val system: String,
    val messages: List<AiMessage>,
)

/** How an answer ended, other than by failing. */
enum class AiEnd {
    Complete,

    /** At a limit, the model's or [AiClient.MAX_ANSWER_CHARS]. */
    Cut,
}

/** The answer so far, until it has an [end]. The model wrote it, so it is as untrusted as what the model was given. */
class AiAnswer(
    val text: String,
    val end: AiEnd? = null,
)

/** A model the provider has, by the [id] that requests name. */
data class AiModel(
    val id: String,
    val name: String = id,
)

/** Why a request failed, by what the user can do about it. What the provider wrote about it is not passed on. */
enum class AiProblem {
    /** Something that a provider takes is not entered any more. */
    NotSetUp,

    /** There is none, or Android cannot decrypt it any more. */
    KeyMissing,
    WrongKey,
    NotAllowed,
    NoCredit,
    TooManyRequests,
    NoModel,
    TooLong,

    /** The provider or the model will not answer this. */
    Refused,
    Busy,
    Unreachable,

    /** No trusted encrypted connection. */
    Insecure,

    /** Not encrypted, and not to the user's own network. */
    NotOwnNetwork,
    Timeout,

    /** Something answers there, but not as a provider does. */
    BadAddress,
    BadRequest,

    /** It broke off, or makes no sense. */
    BadAnswer,
}

/** Says only what [problem] it is and the HTTP [status], so that it can be logged. */
class AiException(
    val problem: AiProblem,
    val status: Int? = null,
) : Exception(if (status == null) problem.name else "${problem.name} ($status)")

/** Asks AI providers. Each request goes to the address in its [AiAccess] and nowhere else. */
interface AiClient {
    /**
     * The answer as it grows, the last one with its end. Collecting it sends the request, and no longer collecting
     * it ends it. Fails with an [AiException], also where the answer breaks off.
     */
    fun ask(
        access: AiAccess,
        request: AiRequest,
    ): Flow<AiAnswer>

    /** The models the provider says it has. Throws an [AiException]. */
    suspend fun models(access: AiAccess): List<AiModel>

    companion object {
        /** Longer than any answer asked for here. */
        const val MAX_ANSWER_CHARS = 32_000
    }
}

/** [AiClient] over plain HTTPS requests, in each provider's own format ([AiProtocol]). */
internal class HttpAiClient(
    private val http: AiHttp = AiHttp(),
) : AiClient {
    override fun ask(
        access: AiAccess,
        request: AiRequest,
    ): Flow<AiAnswer> =
        channelFlow {
            val protocol = protocolOf(access)
            val answer = AnswerBuilder()
            http.send(protocol.ask(access, request), protocol::problem) { body ->
                body.forEachEvent { event ->
                    val length = answer.length
                    protocol.read(event, answer)
                    if (answer.length != length) trySend(AiAnswer(answer.text))
                    !answer.isOver
                }
            }
            send(AiAnswer(answer.text, answer.end ?: throw AiException(AiProblem.BadAnswer)))
            // Only how far the answer has got matters.
        }.buffer(Channel.CONFLATED)

    override suspend fun models(access: AiAccess): List<AiModel> {
        val protocol = protocolOf(access)
        val models = mutableListOf<AiModel>()
        var next: String? = null
        repeat(MAX_MODEL_PAGES) {
            val page =
                http.send(protocol.models(access, next), protocol::modelsProblem) { body ->
                    protocol.modelsIn(parseObject(body.readText(MAX_LIST_BYTES)))
                }
            models += page.models.filter { isModelName(it.id) }.map { it.copy(name = it.name.onOneLine()) }
            next = page.next ?: return models.take(MAX_MODELS)
        }
        return models.take(MAX_MODELS)
    }

    private fun protocolOf(access: AiAccess): AiProtocol {
        val key = access.key
        if (key == null && access.provider != AiProvider.Compatible) throw AiException(AiProblem.KeyMissing)
        // A header's own check would quote it.
        if (key != null && !isKey(key)) throw AiException(AiProblem.WrongKey)
        return when (access.provider) {
            AiProvider.Anthropic -> AnthropicProtocol
            AiProvider.Gemini -> GeminiProtocol
            AiProvider.Compatible -> CompatibleProtocol
        }
    }

    private companion object {
        const val MAX_MODEL_PAGES = 5
        const val MAX_MODELS = 2_000
        const val MAX_LIST_BYTES = 4 * 1024 * 1024
    }
}

/** An answer as it comes in. */
internal class AnswerBuilder {
    private val written = StringBuilder()

    /** How it ended, once that is known. */
    var end: AiEnd? = null

    /** Whether nothing more is to come. */
    var isOver = false

    val length: Int get() = written.length
    val text: String get() = written.toString()

    fun add(text: String) {
        written.append(text, 0, minOf(text.length, AiClient.MAX_ANSWER_CHARS - written.length))
        if (written.length >= AiClient.MAX_ANSWER_CHARS) {
            end = AiEnd.Cut
            isOver = true
        }
    }
}

/** Whether [text] can be a key: one word of plain characters, as it goes into a header. */
internal fun isKey(text: String): Boolean = text.length in 1..MAX_KEY_CHARS && text.all { it in '!'..'~' }

/** Whether [text] can name a model. */
internal fun isModelName(text: String): Boolean =
    text.length in 1..MAX_MODEL_CHARS && text == text.trim() &&
        text.none { it.isISOControl() || it.category == CharCategory.FORMAT }

private fun String.onOneLine(): String =
    take(MAX_MODEL_CHARS).filterNot { it.isISOControl() || it.category == CharCategory.FORMAT }

/** Up to [maxBytes] as text. More than that is a [AiProblem.BadAnswer]. */
internal fun InputStream.readText(maxBytes: Int): String {
    val bytes = readNBytesCompat(maxBytes + 1)
    if (bytes.size > maxBytes) throw AiException(AiProblem.BadAnswer)
    return bytes.decodeToString()
}

private const val MAX_KEY_CHARS = 1_024
private const val MAX_MODEL_CHARS = 200
