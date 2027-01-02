package org.iloni.fetch.ai

import org.iloni.fetch.core.data.ai.AiAccess
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.net.URLEncoder

/** One page of a provider's models, and what asks for the [next]. */
internal class ModelPage(
    val models: List<AiModel>,
    val next: String? = null,
)

/**
 * A provider's interface, by its documentation as of January 2027. What a provider says about a failure is only
 * looked at for its codes: its words can change, and could be anyone's.
 */
internal interface AiProtocol {
    fun ask(
        access: AiAccess,
        request: AiRequest,
    ): AiCall

    /** Takes in the data of one event of an answer. Throws an [AiException] where that is an error. */
    fun read(
        event: String,
        answer: AnswerBuilder,
    )

    fun models(
        access: AiAccess,
        next: String?,
    ): AiCall

    fun modelsIn(answer: JSONObject): ModelPage

    /** What [status] means with an answer of [body]. */
    fun problem(
        status: Int,
        body: String,
    ): AiProblem

    /** The same where the models were asked for, when there is less that can be wrong. */
    fun modelsProblem(
        status: Int,
        body: String,
    ): AiProblem = problem(status, body).let { if (it == AiProblem.NoModel) AiProblem.BadAddress else it }
}

/** Anthropic's Messages API. */
internal object AnthropicProtocol : AiProtocol {
    override fun ask(
        access: AiAccess,
        request: AiRequest,
    ) = AiCall(
        url = "${access.address}/v1/messages",
        headers = headers(access) + ("Accept" to "text/event-stream"),
        body =
            JSONObject()
                .put("model", access.model)
                .put("max_tokens", MAX_TOKENS)
                .put("system", request.system)
                .put("messages", request.messages.toJson(model = "assistant"))
                .put("stream", true)
                .toString(),
    )

    override fun read(
        event: String,
        answer: AnswerBuilder,
    ) {
        val data = parseObject(event)
        when (data.text("type")) {
            "content_block_delta" -> {
                val delta = data.optJSONObject("delta")
                if (delta?.text("type") == "text_delta") answer.add(delta.text("text").orEmpty())
            }

            "message_delta" -> {
                when (data.optJSONObject("delta")?.text("stop_reason")) {
                    null -> Unit
                    "max_tokens", "model_context_window_exceeded" -> answer.end = AiEnd.Cut
                    "refusal" -> throw AiException(AiProblem.Refused)
                    else -> answer.end = AiEnd.Complete
                }
            }

            "message_stop" -> {
                answer.isOver = true
            }

            "error" -> {
                throw AiException(problemOf(null, data.optJSONObject("error")))
            }
        }
    }

    override fun models(
        access: AiAccess,
        next: String?,
    ) = AiCall(
        url = "${access.address}/v1/models?limit=1000" + next?.let { "&after_id=${it.encoded()}" }.orEmpty(),
        headers = headers(access),
    )

    override fun modelsIn(answer: JSONObject) =
        ModelPage(
            models =
                answer.list("data").mapNotNull { model ->
                    model.text("id")?.let { AiModel(it, model.text("display_name") ?: it) }
                },
            next = answer.text("last_id").takeIf { answer.optBoolean("has_more") },
        )

    override fun problem(
        status: Int,
        body: String,
    ) = problemOf(status, errorIn(body))

    private fun problemOf(
        status: Int?,
        error: JSONObject?,
    ): AiProblem =
        when (error?.text("type")) {
            "authentication_error" -> {
                AiProblem.WrongKey
            }

            "billing_error" -> {
                AiProblem.NoCredit
            }

            "permission_error" -> {
                AiProblem.NotAllowed
            }

            "not_found_error" -> {
                AiProblem.NoModel
            }

            "request_too_large" -> {
                AiProblem.TooLong
            }

            "rate_limit_error" -> {
                val isLimitOfTheirOwn =
                    error.optJSONObject("details")?.text("error_code") == "enforced_spend_limit_reached"
                if (isLimitOfTheirOwn) AiProblem.NoCredit else AiProblem.TooManyRequests
            }

            "overloaded_error", "api_error", "timeout_error" -> {
                AiProblem.Busy
            }

            else -> {
                problemOf(status)
            }
        }

    private fun headers(access: AiAccess) =
        mapOf("x-api-key" to access.key.orEmpty(), "anthropic-version" to "2026-10-21")

    /** It has to be said, and what the model thinks counts too. */
    private const val MAX_TOKENS = 16_000
}

/** Google's Gemini API. */
internal object GeminiProtocol : AiProtocol {
    override fun ask(
        access: AiAccess,
        request: AiRequest,
    ) = AiCall(
        url =
            "${access.address}/v1beta/models/" +
                "${access.model.removePrefix(MODELS).encoded()}:streamGenerateContent?alt=sse",
        headers = headers(access) + ("Accept" to "text/event-stream"),
        body =
            JSONObject()
                .put("systemInstruction", JSONObject().put("parts", parts(request.system)))
                .put(
                    "contents",
                    JSONArray(
                        request.messages.map {
                            JSONObject()
                                .put("role", if (it.role == AiRole.Model) "model" else "user")
                                .put("parts", parts(it.text))
                        },
                    ),
                ).put("store", false)
                .toString(),
    )

    private fun parts(text: String) = JSONArray().put(JSONObject().put("text", text))

    override fun read(
        event: String,
        answer: AnswerBuilder,
    ) {
        val data = parseObject(event)
        data.optJSONObject("error")?.let { throw AiException(problemOf(it.optInt("code"), it)) }
        if (data.optJSONObject("promptFeedback")?.text("blockReason") != null) throw AiException(AiProblem.Refused)
        val candidate = data.list("candidates").firstOrNull() ?: return
        candidate
            .optJSONObject("content")
            ?.list("parts")
            .orEmpty()
            // What it thought on the way.
            .filterNot { it.optBoolean("thought") }
            .forEach { answer.add(it.text("text").orEmpty()) }
        when (candidate.text("finishReason")) {
            null -> Unit
            "STOP" -> if (answer.end == null) answer.end = AiEnd.Complete
            "MAX_TOKENS" -> answer.end = AiEnd.Cut
            in REFUSALS -> throw AiException(AiProblem.Refused)
            else -> throw AiException(AiProblem.BadAnswer)
        }
    }

    override fun models(
        access: AiAccess,
        next: String?,
    ) = AiCall(
        url =
            "${access.address}/v1beta/models?pageSize=1000" +
                next?.let { "&pageToken=${it.encoded()}" }.orEmpty(),
        headers = headers(access),
    )

    override fun modelsIn(answer: JSONObject) =
        ModelPage(
            models =
                answer.list("models").filter { it.writesText }.mapNotNull { model ->
                    model.text("name")?.removePrefix(MODELS)?.let { AiModel(it, model.text("displayName") ?: it) }
                },
            next = answer.text("nextPageToken")?.ifEmpty { null },
        )

    private val JSONObject.writesText: Boolean
        get() {
            val methods = optJSONArray("supportedGenerationMethods") ?: return true
            return (0 until methods.length()).any { methods.opt(it) == "generateContent" }
        }

    override fun problem(
        status: Int,
        body: String,
    ) = problemOf(status, errorIn(body))

    /** Asking for the models takes nothing but a key. */
    override fun modelsProblem(
        status: Int,
        body: String,
    ) = if (status == HTTP_BAD_REQUEST) AiProblem.WrongKey else super.modelsProblem(status, body)

    private fun problemOf(
        status: Int?,
        error: JSONObject?,
    ): AiProblem {
        val isWrongKey = error?.list("details").orEmpty().any { it.text("reason") == "API_KEY_INVALID" }
        return if (isWrongKey) AiProblem.WrongKey else problemOf(status)
    }

    private fun headers(access: AiAccess) = mapOf("x-goog-api-key" to access.key.orEmpty())

    private const val MODELS = "models/"
    private val REFUSALS =
        setOf("SAFETY", "RECITATION", "LANGUAGE", "BLOCKLIST", "PROHIBITED_CONTENT", "SPII")
}

/** OpenAI's Chat Completions, in the parts that the services and programs that copy it have too. */
internal object CompatibleProtocol : AiProtocol {
    override fun ask(
        access: AiAccess,
        request: AiRequest,
    ): AiCall {
        val messages = request.messages.toJson(model = "assistant", system = request.system)
        val body =
            JSONObject()
                .put("model", access.model)
                .put("messages", messages)
                .put("stream", true)
        // Others can refuse what they do not know.
        if (hostOf(access.address) == OPENAI) body.put("store", false)
        return AiCall(
            url = "${access.address}/chat/completions",
            headers = headers(access) + ("Accept" to "text/event-stream"),
            body = body.toString(),
        )
    }

    override fun read(
        event: String,
        answer: AnswerBuilder,
    ) {
        if (event.trim() == "[DONE]") {
            if (answer.end == null) answer.end = AiEnd.Complete
            answer.isOver = true
            return
        }
        val data = parseObject(event)
        if (data.has("error") && !data.isNull("error")) {
            val error = data.optJSONObject("error")
            // Some say there what the status would have been, had the answer not begun.
            throw AiException(problemOf((error?.opt("code") as? Number)?.toInt(), error))
        }
        val choice = data.list("choices").firstOrNull() ?: return
        val delta = choice.optJSONObject("delta")
        if (!delta?.text("refusal").isNullOrEmpty()) throw AiException(AiProblem.Refused)
        delta?.text("content")?.let(answer::add)
        when (choice.text("finish_reason")) {
            null, "" -> Unit
            "length" -> answer.end = AiEnd.Cut
            "content_filter" -> throw AiException(AiProblem.Refused)
            else -> if (answer.end == null) answer.end = AiEnd.Complete
        }
    }

    override fun models(
        access: AiAccess,
        next: String?,
    ) = AiCall(
        url = "${access.address}/models" + next?.let { "?after=${it.encoded()}" }.orEmpty(),
        headers = headers(access),
    )

    override fun modelsIn(answer: JSONObject) =
        ModelPage(
            models = answer.list("data").mapNotNull { model -> model.text("id")?.let { AiModel(it) } },
            next = answer.text("last_id").takeIf { answer.optBoolean("has_more") },
        )

    override fun problem(
        status: Int,
        body: String,
    ): AiProblem {
        // A server that has the address but not the model says so as an error of its own.
        val isPage = status == HTTP_NOT_FOUND && !parseOrNull(body).let { it != null && it.has("error") }
        return if (isPage) AiProblem.BadAddress else problemOf(status, errorIn(body))
    }

    private fun problemOf(
        status: Int?,
        error: JSONObject?,
    ): AiProblem {
        val codes = listOfNotNull(error?.text("code"), error?.text("type"))
        return when {
            codes.any { it in NO_CREDIT || it.endsWith("_spend_limit_exceeded") } -> AiProblem.NoCredit
            "invalid_api_key" in codes -> AiProblem.WrongKey
            "context_length_exceeded" in codes -> AiProblem.TooLong
            "model_not_found" in codes -> AiProblem.NoModel
            "rate_limit_exceeded" in codes -> AiProblem.TooManyRequests
            "server_error" in codes -> AiProblem.Busy
            else -> problemOf(status)
        }
    }

    private fun headers(access: AiAccess): Map<String, String> =
        access.key?.let { mapOf("Authorization" to "Bearer $it") }.orEmpty()

    private const val OPENAI = "api.openai.com"
    private val NO_CREDIT =
        setOf("insufficient_quota", "credit_balance_exhausted", "organization_usage_limit_exceeded")
}

/** What a [status] means by itself, or a failure without one. */
private fun problemOf(status: Int?): AiProblem =
    when (status) {
        null, 0 -> AiProblem.BadAnswer
        401 -> AiProblem.WrongKey
        402 -> AiProblem.NoCredit
        403 -> AiProblem.NotAllowed
        HTTP_NOT_FOUND -> AiProblem.NoModel
        408 -> AiProblem.Busy
        413 -> AiProblem.TooLong
        429 -> AiProblem.TooManyRequests
        in 500..599 -> AiProblem.Busy
        in 400..499 -> AiProblem.BadRequest
        else -> AiProblem.BadAnswer
    }

private fun List<AiMessage>.toJson(
    model: String,
    system: String? = null,
): JSONArray {
    val said = map { (if (it.role == AiRole.Model) model else "user") to it.text }
    val all = listOfNotNull(system?.let { "system" to it }) + said
    return JSONArray(all.map { (role, text) -> JSONObject().put("role", role).put("content", text) })
}

/** [text] as a JSON object. Anything else is a [AiProblem.BadAnswer]. */
internal fun parseObject(text: String): JSONObject = parseOrNull(text) ?: throw AiException(AiProblem.BadAnswer)

private fun parseOrNull(text: String): JSONObject? =
    try {
        JSONObject(text)
    } catch (_: JSONException) {
        null
    } catch (_: StackOverflowError) {
        // Android's parser goes as deep as what it reads.
        null
    }

private fun errorIn(body: String): JSONObject? = parseOrNull(body)?.optJSONObject("error")

/** A string, where `optString` makes one of anything, of a null too. */
private fun JSONObject.text(name: String): String? = opt(name) as? String

private fun JSONObject.list(name: String): List<JSONObject> {
    val array = optJSONArray(name) ?: return emptyList()
    return (0 until array.length()).mapNotNull(array::optJSONObject)
}

/** As one part of an address. */
private fun String.encoded(): String = URLEncoder.encode(this, "UTF-8").replace("+", "%20")

private const val HTTP_BAD_REQUEST = 400
private const val HTTP_NOT_FOUND = 404
