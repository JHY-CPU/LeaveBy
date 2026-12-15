package com.aidaily.server

import ch.qos.logback.classic.Logger as LogbackLogger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.aidaily.server.extract.ProviderInvalidOutputException
import com.aidaily.server.extract.ProviderTimeoutException
import com.aidaily.server.extract.ProviderUnavailableException
import com.aidaily.server.extract.RulesExtractionProvider
import com.aidaily.server.http.ErrorCodes
import com.aidaily.server.model.ErrorResponse
import com.aidaily.server.model.ExtractResponse
import com.aidaily.server.model.SessionResponse
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.slf4j.LoggerFactory

class AuthAndErrorMappingTest {
    private suspend fun HttpResponse.error(): ErrorResponse =
        TEST_JSON.decodeFromString(ErrorResponse.serializer(), bodyAsText())

    private suspend fun HttpResponse.expectError(status: Int, code: String, requestId: String? = null): ErrorResponse {
        assertEquals(status, this.status.value)
        val text = bodyAsText()
        assertFalse("error response must not contain candidates", Json.parseToJsonElement(text).jsonObject.containsKey("candidates"))
        val error = TEST_JSON.decodeFromString(ErrorResponse.serializer(), text)
        assertEquals(code, error.error.code)
        if (requestId != null) assertEquals(requestId, error.requestId)
        return error
    }

    @Test
    fun requireAuthRejectsMissingForgedAndMalformedTokensWith401() = testApplication {
        val clock = MutableClock(FIXED_INSTANT)
        val provider = FakeExtractionProvider()
        application {
            testModule(provider = provider, clock = clock, config = testConfig(requireAuth = true))
        }
        val client = createClient {}
        val body = extractJson(sampleRequest(requestId = "auth-req-1"))

        val missing = client.postExtract(body)
        val missingError = missing.expectError(401, ErrorCodes.UNAUTHORIZED, "auth-req-1")
        assertFalse(missingError.error.retryable)
        assertTrue(missing.headers[HttpHeaders.WWWAuthenticate]?.startsWith("Bearer") == true)

        val session = client.postSession("""{"clientId":"android"}""")
        val token = TEST_JSON.decodeFromString(SessionResponse.serializer(), session.bodyAsText()).token
        assertTrue(token.isNotBlank())

        // Tampered signature.
        val tampered = token.dropLast(4) + (if (token.endsWith("AAAA")) "BBBB" else "AAAA")
        client.postExtract(body, token = tampered).expectError(401, ErrorCodes.UNAUTHORIZED, "auth-req-1")
        // Tampered payload without a matching signature.
        val parts = token.split(".")
        val payloadTampered = "${parts[0]}.${parts[1].dropLast(2)}AA.${parts[2]}"
        client.postExtract(body, token = payloadTampered).expectError(401, ErrorCodes.UNAUTHORIZED, "auth-req-1")
        // Garbage / wrong scheme / empty bearer.
        client.postExtract(body, token = "not-a-token").expectError(401, ErrorCodes.UNAUTHORIZED, "auth-req-1")
        val wrongScheme = client.post("/api/v1/ai/extract-task") {
            header(HttpHeaders.Authorization, "Basic dXNlcjpwYXNz")
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        wrongScheme.expectError(401, ErrorCodes.UNAUTHORIZED, "auth-req-1")
        assertEquals("rejected credentials must not reach the provider", 0, provider.calls)

        val ok = client.postExtract(body, token = token)
        assertEquals(200, ok.status.value)
        assertEquals(2, TEST_JSON.decodeFromString(ExtractResponse.serializer(), ok.bodyAsText()).candidates.size)
        assertEquals(1, provider.calls)
    }

    @Test
    fun expiredTokenIsRejectedAtTheExpiryBoundary() = testApplication {
        val clock = MutableClock(FIXED_INSTANT)
        application {
            testModule(
                provider = FakeExtractionProvider(),
                clock = clock,
                config = testConfig(requireAuth = true, sessionTtlSeconds = 900L),
            )
        }
        val client = createClient {}
        val token = TEST_JSON.decodeFromString(
            SessionResponse.serializer(),
            client.postSession("""{"clientId":"expiry-test"}""").bodyAsText(),
        ).token

        clock.advanceSeconds(899)
        assertEquals(200, client.postExtract(extractBody(requestId = "exp-ok", text = "明天 18:00 前归还相机"), token = token).status.value)

        clock.advanceSeconds(1) // now exactly at exp
        val expired = client.postExtract(extractBody(requestId = "exp-now", text = "明天 18:00 前归还相机"), token = token)
        expired.expectError(401, ErrorCodes.UNAUTHORIZED, "exp-now")
        assertTrue(expired.headers[HttpHeaders.WWWAuthenticate]?.startsWith("Bearer") == true)
    }

    @Test
    fun optionalAuthModeAllowsAnonymousButStillValidatesSuppliedTokens() = testApplication {
        val clock = MutableClock(FIXED_INSTANT)
        application {
            testModule(
                provider = FakeExtractionProvider(),
                clock = clock,
                config = testConfig(requireAuth = false),
            )
        }
        val client = createClient {}
        val token = TEST_JSON.decodeFromString(
            SessionResponse.serializer(),
            client.postSession("""{"clientId":"optional-test"}""").bodyAsText(),
        ).token

        assertEquals(200, client.postExtract(extractBody(requestId = "opt-anon", text = "明天 18:00 前归还相机")).status.value)
        assertEquals(200, client.postExtract(extractBody(requestId = "opt-token", text = "明天 18:00 前归还相机"), token = token).status.value)
        client.postExtract(extractBody(requestId = "opt-bad", text = "明天 18:00 前归还相机"), token = "forged.token.here")
            .expectError(401, ErrorCodes.UNAUTHORIZED, "opt-bad")
    }

    @Test
    fun modelTimeoutMapsTo504AndIsNotCached() = testApplication {
        val provider = FakeExtractionProvider(behavior = timeoutBehavior())
        application { testModule(provider = provider) }
        val client = createClient {}
        val body = extractBody(requestId = "err-timeout-1", text = "明天 18:00 前归还相机")

        val first = client.postExtract(body)
        val error = first.expectError(504, ErrorCodes.MODEL_TIMEOUT, "err-timeout-1")
        assertTrue(error.error.retryable)
        assertEquals(1, provider.calls)

        // Failures are not cached: a retry reaches the provider again.
        val second = client.postExtract(body)
        second.expectError(504, ErrorCodes.MODEL_TIMEOUT, "err-timeout-1")
        assertEquals(2, provider.calls)
    }

    @Test
    fun providerUnavailableMapsTo502AndInvalidJsonMapsTo422() = testApplication {
        val unavailable = FakeExtractionProvider(behavior = unavailableBehavior())
        application { testModule(provider = unavailable) }
        val client = createClient {}
        val unavailableResponse = client.postExtract(extractBody(requestId = "err-unavailable", text = "明天 18:00 前归还相机"))
        val unavailableError = unavailableResponse.expectError(502, ErrorCodes.MODEL_UNAVAILABLE, "err-unavailable")
        assertTrue(unavailableError.error.retryable)
    }

    @Test
    fun invalidModelJsonMapsTo422WithoutCandidates() = testApplication {
        val invalid = FakeExtractionProvider(behavior = { throw ProviderInvalidOutputException("invalid_model_json") })
        application { testModule(provider = invalid) }
        val client = createClient {}
        val response = client.postExtract(extractBody(requestId = "err-invalid-json", text = "明天 18:00 前归还相机"))
        val error = response.expectError(422, ErrorCodes.INVALID_MODEL_OUTPUT, "err-invalid-json")
        assertFalse(error.error.retryable)
        assertEquals(1, invalid.calls)
    }

    @Test
    fun ungroundedEvidenceInModelOutputIsRejectedAsInvalidModelOutput() = testApplication {
        val provider = FakeExtractionProvider(
            behavior = {
                listOf(
                    candidate(
                        location = "B999",
                        evidence = mapOf(
                            "title" to "归还相机",
                            "deadline" to "明天 18:00 前",
                            "location" to "B999",
                        ),
                    ),
                )
            },
        )
        application { testModule(provider = provider) }
        val client = createClient {}
        val response = client.postExtract(extractBody(requestId = "err-evidence", text = "明天 18:00 前归还相机"))
        response.expectError(422, ErrorCodes.INVALID_MODEL_OUTPUT, "err-evidence")
    }

    @Test
    fun ownerLabelsArePassedThroughAndNeverRewrittenToMe() = testApplication {
        val text = "请各组长明天 18:00 前归还相机"
        val provider = FakeExtractionProvider(
            behavior = {
                listOf(
                    candidate(
                        owner = "组长",
                        evidence = mapOf(
                            "title" to "归还相机",
                            "deadline" to "明天 18:00 前",
                            "owner" to "各组长",
                        ),
                    ),
                    candidate(
                        title = "归还相机",
                        owner = null,
                        evidence = mapOf(
                            "title" to "归还相机",
                            "deadline" to "明天 18:00 前",
                        ),
                    ),
                )
            },
        )
        application { testModule(provider = provider) }
        val client = createClient {}
        val response = client.postExtract(extractBody(requestId = "err-owner", text = text))
        assertEquals(200, response.status.value)
        val decoded = TEST_JSON.decodeFromString(ExtractResponse.serializer(), response.bodyAsText())
        assertEquals(2, decoded.candidates.size)
        assertEquals("组长", decoded.candidates[0].owner)
        assertEquals(null, decoded.candidates[1].owner)
    }

    @Test
    fun unexpectedProviderFailureBecomes500WithoutLeakingItsMessageOrText() = testApplication {
        val provider = FakeExtractionProvider(
            behavior = { throw IllegalStateException("SECRET_EXCEPTION_DETAIL 归还相机 明天 18:00 前") },
        )
        application { testModule(provider = provider) }
        val client = createClient {}
        val response = client.postExtract(extractBody(requestId = "err-internal", text = "明天 18:00 前归还相机"))
        val text = response.bodyAsText()
        assertEquals(500, response.status.value)
        assertFalse(text.contains("SECRET_EXCEPTION_DETAIL"))
        assertFalse(text.contains("归还相机"))
        assertFalse(Json.parseToJsonElement(text).jsonObject.containsKey("candidates"))
        val error = TEST_JSON.decodeFromString(ErrorResponse.serializer(), text)
        assertEquals(ErrorCodes.INTERNAL_ERROR, error.error.code)
        assertEquals("err-internal", error.requestId)
    }

    @Test
    fun extractionLogsContainOnlyRequestIdDurationProviderStatusAndErrorCode() = testApplication {
        val extractLogger = LoggerFactory.getLogger("aidaily.extract") as LogbackLogger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        extractLogger.addAppender(appender)
        val clock = MutableClock(FIXED_INSTANT)
        val provider = FakeExtractionProvider(
            name = "openai",
            behavior = { request ->
                if (request.requestId == "log-timeout") throw ProviderTimeoutException()
                RulesExtractionProvider().extract(request)
            },
        )
        var token = ""
        try {
            application {
                testModule(provider = provider, clock = clock, config = testConfig(requireAuth = true))
            }
            val client = createClient {}
            token = TEST_JSON.decodeFromString(
                SessionResponse.serializer(),
                client.postSession("""{"clientId":"log-client"}""").bodyAsText(),
            ).token

            val ok = client.postExtract(extractJson(sampleRequest(requestId = "log-ok")), token = token)
            assertEquals(200, ok.status.value)
            val timeout = client.postExtract(
                extractBody(requestId = "log-timeout", text = "明天 18:00 前归还相机"),
                token = token,
            )
            assertEquals(504, timeout.status.value)
            val invalid = client.postExtract(
                extractBody(requestId = "log-invalid", text = "明天 18:00 前归还相机", timezone = "Mars/Phobos"),
                token = token,
            )
            assertEquals(422, invalid.status.value)
            // 401 errors are logged too, with requestId and error code only.
            val unauthorized = client.postExtract(extractJson(sampleRequest(requestId = "log-unauth")))
            assertEquals(401, unauthorized.status.value)
        } finally {
            extractLogger.detachAppender(appender)
            appender.stop()
        }
        val messages = appender.list.map { it.formattedMessage }
        assertEquals("one structured line per extract request", 4, messages.size)
        assertTrue(
            "success log line: ${messages.getOrNull(0)}",
            messages.any { it.matches(Regex("extract requestId=log-ok durationMs=\\d+ provider=openai status=200 error=-")) },
        )
        assertTrue(messages.any { it.matches(Regex("extract requestId=log-timeout durationMs=\\d+ provider=openai status=504 error=MODEL_TIMEOUT")) })
        assertTrue(messages.any { it.matches(Regex("extract requestId=log-invalid durationMs=\\d+ provider=openai status=422 error=INVALID_REQUEST")) })
        assertTrue(messages.any { it.matches(Regex("extract requestId=log-unauth durationMs=\\d+ provider=openai status=401 error=UNAUTHORIZED")) })

        val forbidden = listOf(
            "归还相机", "电池", "借用单", "器材室", "B203", "明天 18:00 前", SAMPLE_TEXT,
            token, TEST_SECRET, "Authorization", "Bearer ", "LLM_API_KEY", "SECRET",
        )
        for (message in messages) {
            for (needle in forbidden) {
                if (needle.isEmpty()) continue
                assertFalse("log line leaked '$needle': $message", message.contains(needle))
            }
        }
        assertTrue(messages.all { it.startsWith("extract requestId=") })
        assertNotNull(token)
        assertTrue(token.isNotBlank())
    }
}
