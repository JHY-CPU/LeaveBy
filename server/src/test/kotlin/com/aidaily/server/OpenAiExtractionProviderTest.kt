package com.aidaily.server

import com.aidaily.server.config.LlmSettings
import com.aidaily.server.extract.OpenAiExtractionProvider
import com.aidaily.server.http.ErrorCodes
import com.aidaily.server.model.ErrorResponse
import com.aidaily.server.model.ExtractResponse
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Exercises the real OpenAI-compatible provider against Ktor MockEngine: no network, no paid API,
 * no real key. Only the HTTP client is mocked; prompt construction, response parsing and full
 * route-level validation/error mapping are the production code paths.
 */
class OpenAiExtractionProviderTest {
    private val jsonContentType = headersOf(HttpHeaders.ContentType, "application/json")

    private val validModelJson = """
        {"candidates":[{
          "title":"归还相机",
          "owner":"我",
          "deadline":"2026-12-10T18:00:00",
          "deadlineText":"明天 18:00 前",
          "deadlinePrecision":"DATE_TIME",
          "windowStart":null,
          "windowEnd":null,
          "location":null,
          "materials":[],
          "evidence":{"title":"归还相机","deadline":"明天 18:00 前"},
          "needsConfirmation":[],
          "action":"create"
        }]}
    """.trimIndent()

    private fun completionBody(content: String, finishReason: String = "stop"): String = buildJsonObject {
        put(
            "choices",
            buildJsonArray {
                add(
                    buildJsonObject {
                        put(
                            "message",
                            buildJsonObject {
                                put("role", "assistant")
                                put("content", content)
                            },
                        )
                        put("finish_reason", finishReason)
                    },
                )
            },
        )
    }.toString()

    private fun settings(timeoutMillis: Long = 2_000L, maxRetries: Int = 0) = LlmSettings(
        baseUrl = "https://llm.example.test/v1",
        apiKey = "sk-test-key",
        model = "test-model",
        timeoutMillis = timeoutMillis,
        maxRetries = maxRetries,
        retryBackoffMillis = 0L,
        maxResponseBytes = 200_000,
    )

    private fun httpClient(engine: MockEngine, timeoutMillis: Long = 2_000L): HttpClient = HttpClient(engine) {
        expectSuccess = false
        install(HttpTimeout) {
            requestTimeoutMillis = timeoutMillis
            connectTimeoutMillis = timeoutMillis
            socketTimeoutMillis = timeoutMillis
        }
    }

    private suspend fun io.ktor.client.statement.HttpResponse.error(): ErrorResponse =
        TEST_JSON.decodeFromString(ErrorResponse.serializer(), bodyAsText())

    @Test
    fun openAiCompatibleCompletionIsValidatedEndToEndAndOnlyNeededDataIsSent() = testApplication {
        var capturedUrl = ""
        var capturedAuth: String? = null
        var capturedBody = ""
        val engine = MockEngine { request ->
            capturedUrl = request.url.toString()
            capturedAuth = request.headers[HttpHeaders.Authorization]
            capturedBody = request.body.toByteArray().decodeToString()
            respond(completionBody("```json\n$validModelJson\n```"), HttpStatusCode.OK, jsonContentType)
        }
        val client = httpClient(engine)
        val provider = OpenAiExtractionProvider(settings(), client)
        try {
            application { testModule(provider = provider) }
            val http = createClient {}
            val request = sampleRequest(requestId = "openai-req-1", sourceLabel = "秘密来源群")
            val response = http.postExtract(extractJson(request))
            assertEquals(200, response.status.value)
            val decoded = TEST_JSON.decodeFromString(ExtractResponse.serializer(), response.bodyAsText())
            assertEquals("openai-req-1", decoded.requestId)
            assertEquals(1, decoded.candidates.size)
            assertEquals("item-1", decoded.candidates[0].candidateId)
            assertEquals("归还相机", decoded.candidates[0].title)
            assertEquals("2026-12-10T18:00:00", decoded.candidates[0].deadline)
        } finally {
            client.close()
            provider.close()
        }

        assertEquals("https://llm.example.test/v1/chat/completions", capturedUrl)
        assertEquals("Bearer sk-test-key", capturedAuth)
        assertTrue(capturedBody.contains("\"model\":\"test-model\""))
        assertTrue("prompt must include selected text", capturedBody.contains("归还相机"))
        assertTrue(capturedBody.contains("sourceSentAt: 2026-12-09T20:40"))
        assertTrue(capturedBody.contains("capturedAt: 2026-12-10T08:10"))
        assertTrue(capturedBody.contains("timezone: Asia/Shanghai"))

        // Privacy: only selected text + needed date context are sent. No requestId, sourceLabel,
        // session secret, token, or API key travels in the LLM request body.
        assertFalse(capturedBody.contains("openai-req-1"))
        assertFalse(capturedBody.contains("秘密来源群"))
        assertFalse(capturedBody.contains("sk-test-key"))
        assertFalse(capturedBody.contains(TEST_SECRET))
        assertEquals(1, engine.requestHistory.size)
    }

    @Test
    fun invalidModelJsonMapsTo422AndIsNotRetried() = testApplication {
        val engine = MockEngine {
            respond(completionBody("这不是 JSON，只是一段解释文字"), HttpStatusCode.OK, jsonContentType)
        }
        val client = httpClient(engine)
        val provider = OpenAiExtractionProvider(settings(maxRetries = 2), client)
        try {
            application { testModule(provider = provider) }
            val http = createClient {}
            val response = http.postExtract(extractBody(requestId = "openai-bad-json", text = "明天 18:00 前归还相机"))
            val text = response.bodyAsText()
            assertEquals(422, response.status.value)
            assertFalse(Json.parseToJsonElement(text).jsonObject.containsKey("candidates"))
            val error = TEST_JSON.decodeFromString(ErrorResponse.serializer(), text)
            assertEquals(ErrorCodes.INVALID_MODEL_OUTPUT, error.error.code)
            assertEquals("openai-bad-json", error.requestId)
            assertEquals("invalid model output should not be retried", 1, engine.requestHistory.size)
        } finally {
            client.close()
            provider.close()
        }
    }

    @Test
    fun structurallyInvalidModelJsonMapsTo422() = testApplication {
        // Valid JSON, but not the agreed envelope.
        val engine = MockEngine {
            respond(completionBody("""{"tasks":[]}"""), HttpStatusCode.OK, jsonContentType)
        }
        val client = httpClient(engine)
        val provider = OpenAiExtractionProvider(settings(), client)
        try {
            application { testModule(provider = provider) }
            val http = createClient {}
            val response = http.postExtract(extractBody(requestId = "openai-bad-envelope", text = "明天 18:00 前归还相机"))
            assertEquals(422, response.status.value)
            assertEquals(ErrorCodes.INVALID_MODEL_OUTPUT, response.error().error.code)
        } finally {
            client.close()
            provider.close()
        }
    }

    @Test
    fun modelOutputWithUngroundedEvidenceIsRejectedAsInvalidModelOutput() = testApplication {
        val fakeEvidence = validModelJson.replace("明天 18:00 前", "明天 19:00 前")
        val engine = MockEngine {
            respond(completionBody(fakeEvidence), HttpStatusCode.OK, jsonContentType)
        }
        val client = httpClient(engine)
        val provider = OpenAiExtractionProvider(settings(), client)
        try {
            application { testModule(provider = provider) }
            val http = createClient {}
            val response = http.postExtract(extractBody(requestId = "openai-bad-evidence", text = "明天 18:00 前归还相机"))
            assertEquals(422, response.status.value)
            assertEquals(ErrorCodes.INVALID_MODEL_OUTPUT, response.error().error.code)
        } finally {
            client.close()
            provider.close()
        }
    }

    @Test
    fun upstream5xxMapsTo502AndUpstreamBodyIsNotForwarded() = testApplication {
        val engine = MockEngine {
            respond("UPSTREAM_PRIVATE_BODY sk-test-key", HttpStatusCode.InternalServerError, jsonContentType)
        }
        val client = httpClient(engine)
        val provider = OpenAiExtractionProvider(settings(maxRetries = 0), client)
        try {
            application { testModule(provider = provider) }
            val http = createClient {}
            val response = http.postExtract(extractBody(requestId = "openai-500", text = "明天 18:00 前归还相机"))
            val text = response.bodyAsText()
            assertEquals(502, response.status.value)
            assertFalse(text.contains("UPSTREAM_PRIVATE_BODY"))
            assertFalse(text.contains("sk-test-key"))
            assertFalse(Json.parseToJsonElement(text).jsonObject.containsKey("candidates"))
            val error = TEST_JSON.decodeFromString(ErrorResponse.serializer(), text)
            assertEquals(ErrorCodes.MODEL_UNAVAILABLE, error.error.code)
            assertTrue(error.error.retryable)
        } finally {
            client.close()
            provider.close()
        }
    }

    @Test
    fun upstream5xxIsRetriedOnceThenSucceeds() = testApplication {
        val engine = MockEngine(MockEngineConfig().apply {
            addHandler { respond("temporary upstream failure", HttpStatusCode.ServiceUnavailable, jsonContentType) }
            addHandler { respond(completionBody(validModelJson), HttpStatusCode.OK, jsonContentType) }
        })
        val client = httpClient(engine)
        val provider = OpenAiExtractionProvider(settings(maxRetries = 1), client)
        try {
            application { testModule(provider = provider) }
            val http = createClient {}
            val response = http.postExtract(extractBody(requestId = "openai-retry", text = "明天 18:00 前归还相机"))
            assertEquals(200, response.status.value)
            assertEquals(1, TEST_JSON.decodeFromString(ExtractResponse.serializer(), response.bodyAsText()).candidates.size)
            assertEquals("one retry after the 503", 2, engine.requestHistory.size)
        } finally {
            client.close()
            provider.close()
        }
    }

    @Test
    fun slowModelRequestMapsTo504ModelTimeout() = testApplication {
        val engine = MockEngine {
            delay(3_000)
            respond(completionBody(validModelJson), HttpStatusCode.OK, jsonContentType)
        }
        val client = httpClient(engine, timeoutMillis = 120L)
        val provider = OpenAiExtractionProvider(settings(timeoutMillis = 120L, maxRetries = 0), client)
        try {
            application { testModule(provider = provider) }
            val http = createClient {}
            val response = http.postExtract(extractBody(requestId = "openai-timeout", text = "明天 18:00 前归还相机"))
            val text = response.bodyAsText()
            assertEquals(504, response.status.value)
            assertFalse(Json.parseToJsonElement(text).jsonObject.containsKey("candidates"))
            val error = TEST_JSON.decodeFromString(ErrorResponse.serializer(), text)
            assertEquals(ErrorCodes.MODEL_TIMEOUT, error.error.code)
            assertTrue(error.error.retryable)
        } finally {
            client.close()
            provider.close()
        }
    }

    @Test
    fun helperFunctionsHandleBaseUrlsCodeFencesAndInvalidContent() {
        assertEquals(
            "https://api.deepseek.com/v1/chat/completions",
            OpenAiExtractionProvider.chatCompletionsUrl(null),
        )
        assertEquals(
            "https://llm.example.test/v1/chat/completions",
            OpenAiExtractionProvider.chatCompletionsUrl("https://llm.example.test/v1/"),
        )
        assertEquals(
            "https://llm.example.test/v1/chat/completions",
            OpenAiExtractionProvider.chatCompletionsUrl("https://llm.example.test/v1/chat/completions"),
        )
        assertEquals("""{"a":1}""", OpenAiExtractionProvider.extractJsonObject("```json\n{\"a\":1}\n```"))
        assertEquals("""{"candidates":[]}""", OpenAiExtractionProvider.extractJsonObject("前缀 {\"candidates\":[]} 后缀"))
        assertNull(OpenAiExtractionProvider.extractJsonObject("no json here"))
        assertNull(OpenAiExtractionProvider.extractJsonObject("}{"))
        assertEquals("""{"a":{"b":1}}""", OpenAiExtractionProvider.extractJsonObject("""{"a":{"b":1}}"""))
    }
}
