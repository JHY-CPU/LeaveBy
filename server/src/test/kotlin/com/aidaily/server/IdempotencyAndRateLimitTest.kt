package com.aidaily.server

import com.aidaily.server.extract.ProviderTimeoutException
import com.aidaily.server.http.ErrorCodes
import com.aidaily.server.model.ErrorResponse
import com.aidaily.server.model.ExtractResponse
import com.aidaily.server.model.SessionResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IdempotencyAndRateLimitTest {
    private suspend fun io.ktor.client.statement.HttpResponse.errorBody(): ErrorResponse =
        TEST_JSON.decodeFromString(ErrorResponse.serializer(), bodyAsText())

    @Test
    fun sameRequestIdAndEquivalentBodyReplaysTheFirst200WithoutAnotherProviderCall() = testApplication {
        val provider = FakeExtractionProvider()
        application { testModule(provider = provider) }
        val client = createClient {}
        val body = extractJson(sampleRequest(requestId = "idem-replay-1"))

        val first = client.postExtract(body)
        assertEquals(200, first.status.value)
        val firstText = first.bodyAsText()
        val second = client.postExtract(body)
        assertEquals(200, second.status.value)
        assertEquals(firstText, second.bodyAsText())
        assertEquals("idempotent replay must not call the provider again", 1, provider.calls)

        // Semantic equivalence: different JSON key order, whitespace and timestamp spelling
        // ("08:10" == "08:10:00") still count as the same request body.
        val reordered = buildJsonObject {
            put("text", JsonPrimitive(SAMPLE_TEXT))
            put("schemaVersion", JsonPrimitive(1))
            put("requestId", JsonPrimitive("idem-replay-1"))
            put("capturedAt", JsonPrimitive("2026-12-10T08:10:00"))
            put("timezone", JsonPrimitive(TEST_TIMEZONE))
            put("sourceSentAt", JsonPrimitive("2026-12-09T20:40:00"))
            put("sourceLabel", JsonPrimitive("器材室通知群"))
        }.toString()
        val third = client.postExtract(reordered)
        assertEquals(200, third.status.value)
        assertEquals(firstText, third.bodyAsText())
        assertEquals(1, provider.calls)

        // A different semantic field (sourceSentAt) is a different request body -> conflict.
        val altered = extractBody(
            requestId = "idem-replay-1",
            text = SAMPLE_TEXT,
            sourceSentAt = "2026-12-10T20:40",
            sourceLabel = "器材室通知群",
        )
        val conflict = client.postExtract(altered)
        assertEquals(409, conflict.status.value)
        val error = conflict.errorBody()
        assertEquals(ErrorCodes.REQUEST_ID_CONFLICT, error.error.code)
        assertEquals("idem-replay-1", error.requestId)
        assertFalse(error.error.retryable)
        assertEquals(1, provider.calls)

        // The original cached response is still returned after a conflict.
        val again = client.postExtract(body)
        assertEquals(200, again.status.value)
        assertEquals(firstText, again.bodyAsText())
        assertEquals(1, provider.calls)
    }

    @Test
    fun sameRequestIdWithDifferentTextReturns409AndNoCandidates() = testApplication {
        val provider = FakeExtractionProvider()
        application { testModule(provider = provider) }
        val client = createClient {}
        val firstBody = extractJson(sampleRequest(requestId = "idem-conflict-1"))
        assertEquals(200, client.postExtract(firstBody).status.value)

        val secondBody = extractBody(
            requestId = "idem-conflict-1",
            text = "明天 18:00 前归还相机",
            sourceLabel = "器材室通知群",
        )
        val response = client.postExtract(secondBody)
        assertEquals(409, response.status.value)
        val conflictText = response.bodyAsText()
        val raw = Json.parseToJsonElement(conflictText).jsonObject
        assertFalse(raw.containsKey("candidates"))
        val error = TEST_JSON.decodeFromString(ErrorResponse.serializer(), conflictText)
        assertEquals(ErrorCodes.REQUEST_ID_CONFLICT, error.error.code)
        assertEquals("idem-conflict-1", error.requestId)
        assertEquals(1, provider.calls)
        assertEquals(extractJson(sampleRequest(requestId = "idem-conflict-1")), firstBody)
    }

    @Test
    fun idempotencyCacheExpiresAfterConfiguredTtl() = testApplication {
        val clock = MutableClock(FIXED_INSTANT)
        val provider = FakeExtractionProvider()
        application {
            testModule(
                provider = provider,
                clock = clock,
                config = testConfig(idempotencyTtlMillis = 600_000L, rateLimitPerMinute = 100),
            )
        }
        val client = createClient {}
        val body = extractBody(requestId = "idem-ttl-1", text = "明天 18:00 前归还相机")

        assertEquals(200, client.postExtract(body).status.value)
        assertEquals(1, provider.calls)
        clock.advanceMillis(599_999)
        assertEquals(200, client.postExtract(body).status.value)
        assertEquals("still inside TTL", 1, provider.calls)
        clock.advanceMillis(2)
        val afterExpiry = client.postExtract(body)
        assertEquals(200, afterExpiry.status.value)
        assertEquals("after TTL the request is processed again", 2, provider.calls)
        assertEquals(1, TEST_JSON.decodeFromString(ExtractResponse.serializer(), afterExpiry.bodyAsText()).candidates.size)
    }

    @Test
    fun failedAttemptsReleaseTheKeySoRetryIsAllowed() = testApplication {
        var invocations = 0
        val provider = FakeExtractionProvider(
            behavior = { request ->
                invocations += 1
                if (invocations == 1) throw ProviderTimeoutException()
                com.aidaily.server.extract.RulesExtractionProvider().extract(request)
            },
        )
        application { testModule(provider = provider) }
        val client = createClient {}
        val body = extractBody(requestId = "retry-after-timeout-1", text = "明天 18:00 前归还相机")

        val first = client.postExtract(body)
        assertEquals(504, first.status.value)
        assertEquals(ErrorCodes.MODEL_TIMEOUT, first.errorBody().error.code)
        assertEquals(1, invocations)

        val retry = client.postExtract(body)
        assertEquals("a timeout must not be cached as an idempotent result", 200, retry.status.value)
        assertEquals("retry-after-timeout-1", TEST_JSON.decodeFromString(ExtractResponse.serializer(), retry.bodyAsText()).requestId)
        assertEquals(2, invocations)
        assertEquals(2, provider.calls)

        // Now that a 200 is cached, a different body with the same id conflicts.
        val conflict = client.postExtract(extractBody(requestId = "retry-after-timeout-1", text = "明天 19:00 前归还相机"))
        assertEquals(409, conflict.status.value)
        assertEquals(ErrorCodes.REQUEST_ID_CONFLICT, conflict.errorBody().error.code)
        assertEquals(2, invocations)
    }

    @Test
    fun anonymousRateLimitIsPerRemoteAddressWithRetryAfterAndWindowReset() = testApplication {
        val clock = MutableClock(FIXED_INSTANT)
        val provider = FakeExtractionProvider()
        application {
            testModule(
                provider = provider,
                clock = clock,
                config = testConfig(rateLimitPerMinute = 2, rateLimitWindowMillis = 60_000L),
            )
        }
        val client = createClient {}

        assertEquals(200, client.postExtract(extractBody(requestId = "rl-1", text = "明天 18:00 前归还相机")).status.value)
        assertEquals(200, client.postExtract(extractBody(requestId = "rl-2", text = "明天 18:00 前归还相机")).status.value)
        assertEquals(2, provider.calls)

        val limited = client.postExtract(extractBody(requestId = "rl-3", text = "明天 18:00 前归还相机"))
        assertEquals(429, limited.status.value)
        val limitedText = limited.bodyAsText()
        val raw = Json.parseToJsonElement(limitedText).jsonObject
        assertFalse(raw.containsKey("candidates"))
        val error = TEST_JSON.decodeFromString(ErrorResponse.serializer(), limitedText)
        assertEquals(ErrorCodes.RATE_LIMITED, error.error.code)
        assertTrue(error.error.retryable)
        assertEquals("rl-3", error.requestId)
        assertEquals("60", limited.headers[HttpHeaders.RetryAfter])
        assertEquals("rate-limited calls must not reach the provider", 2, provider.calls)

        // A rate-limited attempt must not leave a cached/idempotency entry.
        clock.advanceSeconds(60)
        val afterWindow = client.postExtract(extractBody(requestId = "rl-3", text = "明天 18:00 前归还相机"))
        assertEquals(200, afterWindow.status.value)
        assertEquals(3, provider.calls)

        assertEquals(200, client.postExtract(extractBody(requestId = "rl-4", text = "明天 18:00 前归还相机")).status.value)
        assertEquals(4, provider.calls)
        val limitedAgain = client.postExtract(extractBody(requestId = "rl-5", text = "明天 18:00 前归还相机"))
        assertEquals(429, limitedAgain.status.value)
        assertEquals("60", limitedAgain.headers[HttpHeaders.RetryAfter])
    }

    @Test
    fun replaysDoNotConsumeRateLimitQuota() = testApplication {
        val clock = MutableClock(FIXED_INSTANT)
        val provider = FakeExtractionProvider()
        application {
            testModule(
                provider = provider,
                clock = clock,
                config = testConfig(rateLimitPerMinute = 1, rateLimitWindowMillis = 60_000L),
            )
        }
        val client = createClient {}
        val body = extractBody(requestId = "rl-replay-1", text = "明天 18:00 前归还相机")
        assertEquals(200, client.postExtract(body).status.value)
        assertEquals(200, client.postExtract(body).status.value)
        assertEquals(200, client.postExtract(body).status.value)
        assertEquals(1, provider.calls)

        // A new request in the same window is now over quota.
        assertEquals(429, client.postExtract(extractBody(requestId = "rl-replay-2", text = "明天 18:00 前归还相机")).status.value)
        assertEquals(1, provider.calls)
    }

    @Test
    fun authenticatedCallersAreLimitedPerTokenAndAnonymousCallersPerIp() = testApplication {
        val clock = MutableClock(FIXED_INSTANT)
        val provider = FakeExtractionProvider()
        application {
            testModule(
                provider = provider,
                clock = clock,
                config = testConfig(rateLimitPerMinute = 2, rateLimitWindowMillis = 60_000L),
            )
        }
        val client = createClient {}
        val tokenA = TEST_JSON.decodeFromString(SessionResponse.serializer(), client.postSession("""{"clientId":"client-a"}""").bodyAsText()).token
        val tokenB = TEST_JSON.decodeFromString(SessionResponse.serializer(), client.postSession("""{"clientId":"client-b"}""").bodyAsText()).token

        suspend fun call(token: String?, id: String): Int =
            client.postExtract(extractBody(requestId = id, text = "明天 18:00 前归还相机"), token = token).status.value

        assertEquals(200, call(tokenA, "tok-a-1"))
        assertEquals(200, call(tokenA, "tok-a-2"))
        assertEquals("third call for token A is over its token bucket", 429, call(tokenA, "tok-a-3"))

        assertEquals("token B has its own bucket", 200, call(tokenB, "tok-b-1"))
        assertEquals("anonymous traffic uses the IP bucket, not token A's", 200, call(null, "ip-1"))
        assertEquals(200, call(null, "ip-2"))
        assertEquals("anonymous IP bucket is now exhausted", 429, call(null, "ip-3"))
        assertEquals(5, provider.calls)
    }

    @Test
    fun concurrentDuplicateRequestsWaitForTheSingleInFlightExtraction() = testApplication {
        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        var invocations = 0
        val provider = FakeExtractionProvider(
            behavior = { request ->
                invocations += 1
                entered.complete(Unit)
                gate.await()
                com.aidaily.server.extract.RulesExtractionProvider().extract(request)
            },
        )
        application { testModule(provider = provider) }
        val client = createClient {}
        val body = extractJson(sampleRequest(requestId = "concurrent-1"))

        coroutineScope {
            val first = async { client.postExtract(body) }
            val second = async { client.postExtract(body) }
            entered.await()
            delay(30)
            gate.complete(Unit)
            val firstResponse = first.await()
            val secondResponse = second.await()
            assertEquals(200, firstResponse.status.value)
            assertEquals(200, secondResponse.status.value)
            assertEquals(firstResponse.bodyAsText(), secondResponse.bodyAsText())
        }
        assertEquals("concurrent duplicates must share one provider call", 1, invocations)
        assertEquals(1, provider.calls)
    }

}
