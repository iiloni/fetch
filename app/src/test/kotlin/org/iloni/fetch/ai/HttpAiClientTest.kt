package org.iloni.fetch.ai

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.iloni.fetch.core.data.ai.AiAccess
import org.iloni.fetch.core.data.ai.AiProvider
import org.iloni.fetch.core.data.ai.AiProvider.Anthropic
import org.iloni.fetch.core.data.ai.AiProvider.Compatible
import org.iloni.fetch.core.data.ai.AiProvider.Gemini
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.util.concurrent.TimeUnit

/** Every provider's format as its documentation has it, from a server on this machine. None of them was asked anything. */
@RunWith(AndroidJUnit4::class)
class HttpAiClientTest {
    @get:Rule
    val server = FakeAiServer()

    private val client = HttpAiClient()
    private val request =
        AiRequest(
            system = "Be brief.",
            messages =
                listOf(
                    AiMessage(AiRole.User, "One \u20AC?"),
                    AiMessage(AiRole.Model, "Yes."),
                    AiMessage(AiRole.User, "Two?"),
                ),
        )

    private fun access(
        provider: AiProvider,
        key: String? = KEY,
        address: String = server.address,
        model: String = "m-1",
    ) = AiAccess(provider, if (provider == Compatible) "$address/v1" else address, model, key)

    private fun ask(
        provider: AiProvider,
        with: AiAccess = access(provider),
        client: AiClient = this.client,
    ): AiAnswer = runBlocking { client.ask(with, request).toList().last() }

    private fun problemOf(block: suspend () -> Unit): AiException {
        try {
            runBlocking { block() }
        } catch (error: AiException) {
            assertFalse("the key is in what it says", KEY in error.stackTraceToString())
            return error
        }
        fail("It did not fail")
        error("unreachable")
    }

    private fun problemAsking(
        provider: AiProvider,
        with: AiAccess = access(provider),
    ) = problemOf { client.ask(with, request).toList() }.problem

    private val sent get() = server.requests.single()
    private val sentBody get() = JSONObject(sent.body)

    // What is asked

    @Test
    fun anthropicIsAskedInItsFormat() {
        server.stream(*ANTHROPIC)
        ask(Anthropic)

        assertEquals("POST /v1/messages", "${sent.method} ${sent.target}")
        assertEquals(KEY, sent.headers["x-api-key"])
        assertEquals("2026-10-21", sent.headers["anthropic-version"])
        assertEquals("application/json", sent.headers["content-type"])
        assertEquals("m-1", sentBody.getString("model"))
        assertEquals("Be brief.", sentBody.getString("system"))
        assertTrue(sentBody.getInt("max_tokens") > 0)
        assertTrue(sentBody.getBoolean("stream"))
        assertEquals(
            """[{"role":"user","content":"One €?"},{"role":"assistant","content":"Yes."},{"role":"user","content":"Two?"}]""",
            sentBody.getJSONArray("messages").toString(),
        )
    }

    @Test
    fun geminiIsAskedInItsFormat() {
        server.stream(*GEMINI)
        ask(Gemini, access(Gemini, model = "models/m 1/x"))

        // The key is in no address, where a log would have it.
        assertEquals("/v1beta/models/m%201%2Fx:streamGenerateContent?alt=sse", sent.target)
        assertEquals(KEY, sent.headers["x-goog-api-key"])
        assertEquals("""{"parts":[{"text":"Be brief."}]}""", sentBody.getJSONObject("systemInstruction").toString())
        val said = sentBody.getJSONArray("contents")
        assertEquals(listOf("user", "model", "user"), (0..2).map { said.getJSONObject(it).getString("role") })
        assertEquals("""[{"text":"Two?"}]""", said.getJSONObject(2).getJSONArray("parts").toString())
        assertFalse(sentBody.getBoolean("store"))
    }

    @Test
    fun aCompatibleServerIsAskedInOpenAisFormat() {
        server.stream(*COMPATIBLE)
        ask(Compatible)

        assertEquals("POST /v1/chat/completions", "${sent.method} ${sent.target}")
        assertEquals("Bearer $KEY", sent.headers["authorization"])
        val said = sentBody.getJSONArray("messages")
        val roles = (0..3).map { said.getJSONObject(it).getString("role") }
        assertEquals(listOf("system", "user", "assistant", "user"), roles)
        // Nothing that a server may not know.
        assertEquals(setOf("model", "messages", "stream"), sentBody.keys().asSequence().toSet())
    }

    @Test
    fun openAiIsToldNotToKeepIt() {
        val openAi = AiAccess(Compatible, "https://api.openai.com/v1", "m", KEY)

        assertFalse(JSONObject(CompatibleProtocol.ask(openAi, request).body!!).getBoolean("store"))
    }

    @Test
    fun aServerWithoutAKeyGetsNone() {
        server.stream(*COMPATIBLE)
        ask(Compatible, access(Compatible, key = null))

        assertNull(sent.headers["authorization"])
    }

    @Test
    fun nothingSaysWhoAsks() {
        server.stream(*ANTHROPIC)
        ask(Anthropic)

        assertEquals("Fetch-Android", sent.headers["user-agent"])
    }

    // What is answered

    @Test
    fun theAnswerIsReadInEveryFormat() {
        for ((provider, events) in mapOf(Anthropic to ANTHROPIC, Gemini to GEMINI, Compatible to COMPATIBLE)) {
            server.stream(*events)
            val answer = ask(provider)

            assertEquals("$provider", "Hello, w\u00F6rld", answer.text)
            assertEquals(AiEnd.Complete, answer.end)
        }
    }

    @Test
    fun theAnswerShowsAsItGrows() {
        val events = COMPATIBLE.map { "data: $it\r\n\r\n" }
        server.respond = {
            FakeAiServer.Response(
                body = events.take(2).joinToString(""),
                more = { out ->
                    // Held back until the first part has been seen.
                    firstSeen.await(10, TimeUnit.SECONDS)
                    out.write(events.drop(2).joinToString("").toByteArray())
                    out.flush()
                },
            )
        }
        val answers = mutableListOf<AiAnswer>()
        runBlocking {
            client.ask(access(Compatible), request).collect {
                answers += it
                firstSeen.countDown()
            }
        }

        assertEquals("Hello", answers.first().text)
        assertNull(answers.first().end)
        assertEquals("Hello, w\u00F6rld", answers.last().text)
    }

    private val firstSeen = java.util.concurrent.CountDownLatch(1)

    @Test
    fun anAnswerAtItsLimitSaysSo() {
        server.stream(
            """{"type":"content_block_delta","delta":{"type":"text_delta","text":"Half"}}""",
            """{"type":"message_delta","delta":{"stop_reason":"max_tokens"}}""",
            """{"type":"message_stop"}""",
        )
        assertEquals(AiEnd.Cut, ask(Anthropic).end)
        server.stream("""{"candidates":[{"content":{"parts":[{"text":"Half"}]},"finishReason":"MAX_TOKENS"}]}""")
        assertEquals(AiEnd.Cut, ask(Gemini).end)
        server.stream("""{"choices":[{"delta":{"content":"Half"},"finish_reason":"length"}]}""", "[DONE]")
        assertEquals(AiEnd.Cut, ask(Compatible).end)
    }

    @Test
    fun whatIsRefusedSaysSo() {
        server.stream("""{"type":"message_delta","delta":{"stop_reason":"refusal"}}""")
        assertEquals(AiProblem.Refused, problemAsking(Anthropic))
        for (event in listOf(
            """{"candidates":[{"finishReason":"SAFETY"}]}""",
            """{"promptFeedback":{"blockReason":"OTHER"}}""",
        )) {
            server.stream(event)
            assertEquals(AiProblem.Refused, problemAsking(Gemini))
        }
        for (event in listOf(
            """{"choices":[{"delta":{},"finish_reason":"content_filter"}]}""",
            """{"choices":[{"delta":{"refusal":"No."}}]}""",
        )) {
            server.stream(event)
            assertEquals(AiProblem.Refused, problemAsking(Compatible))
        }
    }

    @Test
    fun anAnswerThatBreaksOffIsNone() {
        for ((provider, events) in mapOf(Anthropic to ANTHROPIC, Gemini to GEMINI, Compatible to COMPATIBLE)) {
            server.stream(*events.take(2).toTypedArray())
            assertEquals("$provider", AiProblem.BadAnswer, problemAsking(provider))
        }
    }

    @Test
    fun whatMakesNoSenseIsNoAnswer() {
        for (body in listOf("", "<html>Hello</html>", "data: [1]\n\n", "data: {\n\n", "data: \"x\"\n\n")) {
            server.respond = { FakeAiServer.Response(body = body) }
            for (provider in AiProvider.entries) {
                assertEquals("$provider, $body", AiProblem.BadAnswer, problemAsking(provider))
            }
        }
    }

    /** An endless answer ends here, and so does the connection it comes on. */
    @Test
    fun anAnswerIsBounded() {
        val event = """data: {"choices":[{"delta":{"content":"${"x".repeat(1_000)}"}}]}""" + "\n\n"
        server.respond = {
            FakeAiServer.Response(more = { out -> while (true) out.write(event.toByteArray()) })
        }
        val answer = ask(Compatible)

        assertEquals(AiClient.MAX_ANSWER_CHARS, answer.text.length)
        assertEquals(AiEnd.Cut, answer.end)
        assertTrue(server.clientLeft.await(10, TimeUnit.SECONDS))
    }

    @Test
    fun aLineWithoutEndIsBounded() {
        server.respond = {
            FakeAiServer.Response(
                body = "data: ",
                more = { out ->
                    val part = ByteArray(64 * 1024) { 'x'.code.toByte() }
                    while (true) out.write(part)
                },
            )
        }

        assertEquals(AiProblem.BadAnswer, problemAsking(Compatible))
    }

    @Test
    fun noLongerListeningEndsTheConnection() {
        server.respond = {
            FakeAiServer.Response(
                body = "data: ${COMPATIBLE[1]}\n\n",
                more = { out ->
                    while (true) {
                        out.write(": still there\n".toByteArray())
                        out.flush()
                        Thread.sleep(20)
                    }
                },
            )
        }

        assertEquals("Hello", runBlocking { client.ask(access(Compatible), request).first() }.text)
        assertTrue(server.clientLeft.await(10, TimeUnit.SECONDS))
    }

    @Test
    fun aServerThatSaysNothingTimesOut() {
        server.respond = { FakeAiServer.Response(more = { Thread.sleep(5_000) }) }
        val silent = HttpAiClient(AiHttp(readTimeoutMs = 200))
        val endless = HttpAiClient(AiHttp(totalTimeoutMs = 200))

        assertEquals(AiProblem.Timeout, problemOf { silent.ask(access(Compatible), request).toList() }.problem)
        assertEquals(AiProblem.Timeout, problemOf { endless.ask(access(Compatible), request).toList() }.problem)
    }

    // What goes wrong

    private fun refuse(
        status: Int,
        body: String = "",
    ) {
        server.respond = { FakeAiServer.Response(status, body) }
    }

    @Test
    fun aStatusSaysWhatToDo() {
        val expected =
            mapOf(
                401 to AiProblem.WrongKey,
                402 to AiProblem.NoCredit,
                403 to AiProblem.NotAllowed,
                400 to AiProblem.BadRequest,
                413 to AiProblem.TooLong,
                429 to AiProblem.TooManyRequests,
                500 to AiProblem.Busy,
                503 to AiProblem.Busy,
                529 to AiProblem.Busy,
            )
        for ((status, problem) in expected) {
            refuse(status, "<html>whatever $KEY</html>")
            for (provider in AiProvider.entries) {
                assertEquals("$provider, $status", problem, problemAsking(provider))
            }
        }
    }

    @Test
    fun anthropicsErrorsAreKnown() {
        fun error(
            type: String,
            more: String = "",
        ) = """{"type":"error","error":{"type":"$type","message":"m"$more}}"""

        refuse(401, error("authentication_error"))
        assertEquals(AiProblem.WrongKey, problemAsking(Anthropic))
        refuse(402, error("billing_error"))
        assertEquals(AiProblem.NoCredit, problemAsking(Anthropic))
        refuse(429, error("rate_limit_error"))
        assertEquals(AiProblem.TooManyRequests, problemAsking(Anthropic))
        refuse(429, error("rate_limit_error", ""","details":{"error_code":"enforced_spend_limit_reached"}"""))
        assertEquals(AiProblem.NoCredit, problemAsking(Anthropic))
        refuse(404, error("not_found_error"))
        assertEquals(AiProblem.NoModel, problemAsking(Anthropic))
        server.stream(ANTHROPIC[0], error("overloaded_error"))
        assertEquals("after it began", AiProblem.Busy, problemAsking(Anthropic))
    }

    @Test
    fun geminisErrorsAreKnown() {
        refuse(
            400,
            """{"error":{"code":400,"status":"INVALID_ARGUMENT","message":"m",
                "details":[{"@type":"t","reason":"API_KEY_INVALID"}]}}""",
        )
        assertEquals(AiProblem.WrongKey, problemAsking(Gemini))
        refuse(429, """{"error":{"code":429,"status":"RESOURCE_EXHAUSTED","message":"m"}}""")
        assertEquals(AiProblem.TooManyRequests, problemAsking(Gemini))
        refuse(404, """{"error":{"code":404,"status":"NOT_FOUND","message":"m"}}""")
        assertEquals(AiProblem.NoModel, problemAsking(Gemini))
        server.stream(GEMINI[0], """{"error":{"code":503,"status":"UNAVAILABLE","message":"m"}}""")
        assertEquals("after it began", AiProblem.Busy, problemAsking(Gemini))
    }

    @Test
    fun openAisErrorsAreKnown() {
        fun error(
            code: String?,
            type: String = "invalid_request_error",
        ) = """{"error":{"message":"m","type":"$type","param":null,"code":${code?.let { "\"$it\"" }}}}"""

        refuse(401, error("invalid_api_key"))
        assertEquals(AiProblem.WrongKey, problemAsking(Compatible))
        refuse(429, error("insufficient_quota", "insufficient_quota"))
        assertEquals(AiProblem.NoCredit, problemAsking(Compatible))
        refuse(429, error("project_spend_limit_exceeded"))
        assertEquals(AiProblem.NoCredit, problemAsking(Compatible))
        refuse(429, error("rate_limit_exceeded", "tokens"))
        assertEquals(AiProblem.TooManyRequests, problemAsking(Compatible))
        refuse(400, error("context_length_exceeded"))
        assertEquals(AiProblem.TooLong, problemAsking(Compatible))
        refuse(404, error("model_not_found"))
        assertEquals(AiProblem.NoModel, problemAsking(Compatible))
        // Ollama's.
        refuse(404, error(null, "not_found_error"))
        assertEquals(AiProblem.NoModel, problemAsking(Compatible))
        refuse(404, "404 page not found")
        assertEquals("nothing of the kind there", AiProblem.BadAddress, problemAsking(Compatible))
        server.stream(COMPATIBLE[1], error("server_error"))
        assertEquals("after it began", AiProblem.Busy, problemAsking(Compatible))
        // OpenRouter's.
        server.stream(COMPATIBLE[1], """{"error":{"code":429,"message":"m"}}""")
        assertEquals(AiProblem.TooManyRequests, problemAsking(Compatible))
        server.stream(COMPATIBLE[1], """{"error":{"code":402,"message":"m"}}""")
        assertEquals(AiProblem.NoCredit, problemAsking(Compatible))
    }

    // Where it goes

    @Test
    fun aRedirectIsNotFollowed() {
        for (status in listOf(301, 302, 303, 307, 308)) {
            server.requests.clear()
            val elsewhere = mapOf("Location" to "${server.address}/elsewhere")
            server.respond = { FakeAiServer.Response(status, headers = elsewhere) }

            assertEquals(AiProblem.BadAddress, problemAsking(Anthropic))
            assertEquals(listOf("/v1/messages"), server.requests.map { it.target })
        }
    }

    @Test
    fun nothingIsSentUnencryptedOutsideTheOwnNetwork() {
        val outside = AiAccess(Compatible, "http://a.example/v1", "m", KEY)
        assertEquals(AiProblem.NotOwnNetwork, problemAsking(Compatible, outside))

        // A name of the own network that leads elsewhere.
        val misled = AiHttp(resolve = { listOf(InetAddress.getByName("8.8.8.8")) })
        val local = AiAccess(Compatible, server.address.replace("127.0.0.1", "localhost") + "/v1", "m", KEY)
        val problem = problemOf { HttpAiClient(misled).ask(local, request).toList() }.problem
        assertEquals(AiProblem.NotOwnNetwork, problem)
        assertTrue(server.requests.isEmpty())
    }

    /** A computer at home can have an address on the internet too, which gets nothing. */
    @Test
    fun aNameWithAnAddressOnTheInternetTooIsReachedInTheOwnNetwork() {
        server.stream(*COMPATIBLE)
        val addresses = listOf("2001:db8::1", "::1", "127.0.0.1").map(InetAddress::getByName)
        val client = HttpAiClient(AiHttp(resolve = { addresses }))
        val address = server.address.replace("127.0.0.1", "nas.lan") + "/v1"

        runBlocking { client.ask(AiAccess(Compatible, address, "m", KEY), request).toList() }

        assertEquals("/v1/chat/completions", server.requests.single().target)
    }

    @Test
    fun otherKindsOfAddressesAreRefused() {
        assertEquals(AiProblem.BadAddress, problemAsking(Compatible, AiAccess(Compatible, "file:///v1", "m", KEY)))
    }

    @Test
    fun aServerWithoutEncryptionIsNoHttpsServer() {
        val secure = access(Compatible, address = server.address.replace("http:", "https:"))

        assertEquals(AiProblem.Insecure, problemAsking(Compatible, secure))
    }

    @Test
    fun whereNothingAnswersIsUnreachable() {
        // Port 1 is never in use.
        assertEquals(
            AiProblem.Unreachable,
            problemAsking(Compatible, access(Compatible, address = "http://127.0.0.1:1")),
        )
    }

    @Test
    fun aKeyThatCannotBeOneIsNotSent() {
        for (key in listOf("two words", "line\nX-Other: 1", "k\u00E9y", "")) {
            assertEquals(AiProblem.WrongKey, problemAsking(Anthropic, access(Anthropic, key = key)))
        }
        assertEquals(AiProblem.KeyMissing, problemAsking(Gemini, access(Gemini, key = null)))
        assertTrue(server.requests.isEmpty())
    }

    // Models

    private fun models(provider: AiProvider) = runBlocking { client.models(access(provider)) }

    @Test
    fun anthropicsModelsAreListedPageByPage() {
        server.respond = {
            FakeAiServer.Response(
                body =
                    if ("after_id=m-1" in it.target) {
                        """{"data":[{"type":"model","id":"m-2","display_name":"Two"}],"has_more":false,"last_id":"m-2"}"""
                    } else {
                        """{"data":[{"type":"model","id":"m-1","display_name":"One"}],"has_more":true,"last_id":"m-1"}"""
                    },
            )
        }

        assertEquals(listOf(AiModel("m-1", "One"), AiModel("m-2", "Two")), models(Anthropic))
        assertEquals("GET", server.requests.first().method)
        assertEquals(KEY, server.requests.last().headers["x-api-key"])
    }

    @Test
    fun geminisModelsAreThoseThatWrite() {
        server.respond = {
            FakeAiServer.Response(
                body =
                    """{"models":[
                    {"name":"models/g-1","displayName":"G One","supportedGenerationMethods":["generateContent"]},
                    {"name":"models/e-1","displayName":"E One","supportedGenerationMethods":["embedContent"]}]}""",
            )
        }

        assertEquals(listOf(AiModel("g-1", "G One")), models(Gemini))
        assertFalse(KEY in sent.target)
    }

    @Test
    fun aCompatibleServersModelsAreListed() {
        server.respond = {
            FakeAiServer.Response(
                body = """{"object":"list","data":[{"id":"llama:8b"},{"id":"bad\u202Ename"},{"id":""},{"no":1}]}""",
            )
        }

        assertEquals(listOf(AiModel("llama:8b")), models(Compatible))
        assertEquals("/v1/models", sent.target)
    }

    @Test
    fun aListThatNeverEndsIsBounded() {
        server.respond = { FakeAiServer.Response(body = """{"data":[{"id":"m"}],"has_more":true,"last_id":"m"}""") }

        assertEquals(5, models(Anthropic).size)
    }

    @Test
    fun askingForModelsTellsAWrongKey() {
        refuse(400, """{"error":{"code":400,"status":"INVALID_ARGUMENT","message":"m"}}""")
        assertEquals(AiProblem.WrongKey, problemOf { client.models(access(Gemini)) }.problem)
        refuse(404, """{"error":{"message":"m"}}""")
        assertEquals(AiProblem.BadAddress, problemOf { client.models(access(Compatible)) }.problem)
    }

    /** What reads the answer runs in the background, whoever asks. */
    @Test
    fun itCanBeAskedFromAnyThread() {
        server.stream(*GEMINI)
        val answer =
            runBlocking {
                withContext(Dispatchers.Unconfined) { client.ask(access(Gemini), request).toList() }
            }

        assertEquals(AiEnd.Complete, answer.last().end)
    }

    private companion object {
        const val KEY = "test-key-0123456789"

        val ANTHROPIC =
            arrayOf(
                """{"type":"message_start","message":{"id":"msg_1","role":"assistant","content":[]}}""",
                """{"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":""}}""",
                """{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"Hm."}}""",
                """{"type":"ping"}""",
                """{"type":"content_block_start","index":1,"content_block":{"type":"text","text":""}}""",
                """{"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":"Hello"}}""",
                """{"type":"something_new","x":1}""",
                """{"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":", wörld"}}""",
                """{"type":"content_block_stop","index":1}""",
                """{"type":"message_delta","delta":{"stop_reason":"end_turn","stop_sequence":null},"usage":{}}""",
                """{"type":"message_stop"}""",
            )
        val GEMINI =
            arrayOf(
                """{"candidates":[{"content":{"parts":[{"text":"Hm.","thought":true}],"role":"model"},"index":0}]}""",
                """{"candidates":[{"content":{"parts":[{"text":"Hello"}],"role":"model"},"index":0}]}""",
                """{"candidates":[{"content":{"parts":[{"text":", wörld"}],"role":"model"},"finishReason":"STOP"}]}""",
                """{"usageMetadata":{"totalTokenCount":3}}""",
            )
        val COMPATIBLE =
            arrayOf(
                """{"id":"c","choices":[{"index":0,"delta":{"role":"assistant","content":null},"finish_reason":null}]}""",
                """{"id":"c","choices":[{"index":0,"delta":{"content":"Hello"},"finish_reason":null}]}""",
                """{"id":"c","choices":[{"index":0,"delta":{"content":", wörld"},"finish_reason":null}]}""",
                """{"id":"c","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}""",
                """{"id":"c","choices":[],"usage":{"total_tokens":3}}""",
                "[DONE]",
            )
    }
}
