package com.aidaily.server

import com.aidaily.server.http.ErrorCodes
import com.aidaily.server.model.ErrorResponse
import com.aidaily.server.model.ExtractResponse
import com.aidaily.server.model.SessionResponse
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.options
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiContractTest {
    private suspend fun HttpResponse.assertError(
        expectedStatus: Int,
        expectedCode: String,
        expectedRequestId: String? = null,
    ): ErrorResponse {
        assertEquals("status for $expectedCode", expectedStatus, status.value)
        val text = bodyAsText()
        val raw = Json.parseToJsonElement(text).jsonObject
        assertFalse("error responses must never contain candidates", raw.containsKey("candidates"))
        val error = TEST_JSON.decodeFromString(ErrorResponse.serializer(), text)
        assertEquals(expectedCode, error.error.code)
        assertTrue(error.error.message.isNotBlank())
        assertNotNull(error.error.retryable)
        if (expectedRequestId != null) assertEquals(expectedRequestId, error.requestId)
        return error
    }

    private fun assertJsonResponse(response: HttpResponse) {
        assertTrue(
            "content type should be JSON, was ${response.headers[HttpHeaders.ContentType]}",
            response.headers[HttpHeaders.ContentType]?.lowercase()?.startsWith("application/json") == true,
        )
    }

    @Test
    fun healthzIsPublicAndReturnsOkJson() = testApplication {
        application { testModule(config = testConfig(requireAuth = true)) }
        val client = createClient {}
        val response = client.get("/healthz")
        assertEquals(200, response.status.value)
        assertJsonResponse(response)
        assertEquals("""{"status":"ok"}""", response.bodyAsText())
    }

    @Test
    fun sessionIssuesShortLivedHmacTokenWithDefaultTtl() = testApplication {
        val clock = MutableClock(FIXED_INSTANT)
        val provider = FakeExtractionProvider()
        application { testModule(provider = provider, clock = clock) }
        val client = createClient {}

        // Body is optional -> default clientId "android".
        val emptyBody = client.postSession()
        assertEquals(200, emptyBody.status.value)
        assertJsonResponse(emptyBody)
        assertEquals("no-store", emptyBody.headers[HttpHeaders.CacheControl])
        val defaultSession = TEST_JSON.decodeFromString(SessionResponse.serializer(), emptyBody.bodyAsText())
        assertEquals(900L, defaultSession.expiresIn)
        assertEquals("2026-12-10T08:25:00", defaultSession.expiresAt)
        assertTrue(defaultSession.token.isNotBlank())
        assertEquals("android", sessionTokens(clock).verify(defaultSession.token)?.clientId)

        val custom = client.postSession("""{"clientId":"android-test-1"}""")
        assertEquals(200, custom.status.value)
        val customSession = TEST_JSON.decodeFromString(SessionResponse.serializer(), custom.bodyAsText())
        assertEquals("android-test-1", sessionTokens(clock).verify(customSession.token)?.clientId)
        assertEquals("android-test-1", sessionTokens(clock).verify(customSession.token)?.clientId)
        assertEquals("android", sessionTokens(clock).verify(defaultSession.token)?.clientId)
    }

    @Test
    fun sessionRejectsMalformedBodiesAndInvalidClientIds() = testApplication {
        application { testModule() }
        val client = createClient {}

        client.postSession("{").assertError(400, ErrorCodes.INVALID_JSON)
        client.postSession("""{"clientId":123}""").assertError(400, ErrorCodes.INVALID_REQUEST)
        client.postSession("""{"clientId":"has space!"}""").assertError(422, ErrorCodes.INVALID_REQUEST)
        client.postSession("""{"clientId":""}""").assertError(422, ErrorCodes.INVALID_REQUEST)

        val wrongType = client.post("/api/v1/session") {
            contentType(ContentType.Text.Plain)
            setBody("""{"clientId":"android"}""")
        }
        wrongType.assertError(400, ErrorCodes.INVALID_REQUEST)
    }

    @Test
    fun designSampleReturnsFixedContractWithCandidateIdsAndExplicitNulls() = testApplication {
        val provider = FakeExtractionProvider()
        application { testModule(provider = provider) }
        val client = createClient {}

        val response = client.postExtract(extractJson(sampleRequest(requestId = "demo-001")))
        assertEquals(200, response.status.value)
        assertJsonResponse(response)
        assertEquals("no-store", response.headers[HttpHeaders.CacheControl])

        val responseText = response.bodyAsText()
        val decoded = TEST_JSON.decodeFromString(ExtractResponse.serializer(), responseText)
        assertEquals("demo-001", decoded.requestId)
        assertEquals(1, decoded.schemaVersion)
        assertEquals(2, decoded.candidates.size)
        assertEquals(listOf("item-1", "item-2"), decoded.candidates.map { it.candidateId })
        assertEquals(1, provider.calls)

        val camera = decoded.candidates[0]
        assertEquals("归还相机", camera.title)
        assertEquals("我", camera.owner)
        assertEquals("2026-12-10T18:00:00", camera.deadline)
        assertEquals("明天 18:00 前", camera.deadlineText)
        assertEquals("DATE_TIME", camera.deadlinePrecision.name)
        assertEquals("2026-12-10T16:00:00", camera.windowStart)
        assertEquals("2026-12-10T17:00:00", camera.windowEnd)
        assertEquals("B203", camera.location)
        assertEquals(listOf("电池", "借用单"), camera.materials)
        assertEquals(emptyList<String>(), camera.needsConfirmation)
        assertEquals("create", camera.action)
        for ((field, excerpt) in camera.evidence) {
            assertTrue("evidence[$field] must be verbatim", SAMPLE_TEXT.contains(excerpt))
        }

        val leader = decoded.candidates[1]
        assertEquals("组长", leader.owner)
        assertEquals("2026-12-11T23:59:00", leader.deadline)
        assertEquals("周五前", leader.deadlineText)
        assertEquals("DATE", leader.deadlinePrecision.name)
        assertEquals(emptyList<String>(), leader.needsConfirmation)

        // Required keys are present even when their value is null/empty.
        val raw = Json.parseToJsonElement(responseText).jsonObject
        val rawCandidates = raw["candidates"]!!.jsonArray
        val rawLeader = rawCandidates[1].jsonObject
        for (key in listOf(
            "candidateId", "title", "owner", "deadline", "deadlineText", "deadlinePrecision",
            "windowStart", "windowEnd", "location", "materials", "evidence", "needsConfirmation", "action",
        )) {
            assertTrue("candidate JSON must contain key $key", rawLeader.containsKey(key))
        }
        assertEquals(JsonNull, rawLeader["windowStart"])
        assertEquals(JsonNull, rawLeader["windowEnd"])
    }

    @Test
    fun missingSourceSentAtReturnsNullDeadlineAndConfirmationFlagsOverHttp() = testApplication {
        application { testModule(provider = FakeExtractionProvider()) }
        val client = createClient {}
        val response = client.postExtract(extractJson(sampleRequest(requestId = "demo-no-source", sourceSentAt = null)))
        assertEquals(200, response.status.value)
        val responseText = response.bodyAsText()
        val decoded = TEST_JSON.decodeFromString(ExtractResponse.serializer(), responseText)
        assertEquals("demo-no-source", decoded.requestId)
        assertEquals(2, decoded.candidates.size)
        val camera = decoded.candidates[0]
        assertEquals(null, camera.deadline)
        assertEquals("明天 18:00 前", camera.deadlineText)
        assertEquals("NONE", camera.deadlinePrecision.name)
        assertEquals(null, camera.windowStart)
        assertEquals(null, camera.windowEnd)
        assertTrue(camera.needsConfirmation.contains("sourceSentAt"))
        val raw = Json.parseToJsonElement(responseText).jsonObject
        val rawCamera = raw["candidates"]!!.jsonArray[0].jsonObject
        assertEquals(JsonNull, rawCamera["deadline"])
        assertEquals(JsonNull, rawCamera["windowStart"])
        assertTrue(rawCamera["needsConfirmation"]!!.jsonArray.any { it.jsonPrimitive.content == "sourceSentAt" })
    }

    @Test
    fun invalidJsonUsesErrorEnvelopeAndNeverCandidates() = testApplication {
        val provider = FakeExtractionProvider()
        application { testModule(provider = provider) }
        val client = createClient {}

        client.postExtract("{not json").assertError(400, ErrorCodes.INVALID_JSON, "")
        // Best-effort requestId correlation for a truncated body.
        client.postExtract("""{"requestId":"bad-json-1","schemaVersion":1,"text":""")
            .assertError(400, ErrorCodes.INVALID_JSON, "bad-json-1")
        client.postExtract("[]").assertError(400, ErrorCodes.INVALID_REQUEST, "")
        assertEquals(0, provider.calls)
    }

    @Test
    fun requestValidationErrorsMapToStableStatusAndCodes() = testApplication {
        val provider = FakeExtractionProvider()
        application { testModule(provider = provider) }
        val client = createClient {}

        data class Case(val body: String, val status: Int, val code: String, val requestId: String?)

        val base = mapOf(
            "requestId" to jsonString("valid-1"),
            "schemaVersion" to jsonInt(1),
            "text" to jsonString("明天 18:00 前归还相机"),
            "timezone" to jsonString(TEST_TIMEZONE),
            "capturedAt" to jsonString("2026-12-10T08:10"),
        )
        fun bodyWithout(key: String): String = jsonBody(*base.filterKeys { it != key }.map { it.key to it.value }.toTypedArray())
        fun bodyWith(key: String, value: kotlinx.serialization.json.JsonElement?): String =
            jsonBody(*(base + (key to value)).map { it.key to it.value }.toTypedArray())

        val cases = listOf(
            Case(bodyWithout("requestId"), 400, ErrorCodes.INVALID_REQUEST, ""),
            Case(bodyWith("requestId", jsonString("   ")), 422, ErrorCodes.INVALID_REQUEST, "   "),
            Case(bodyWith("requestId", jsonString("x".repeat(81))), 422, ErrorCodes.INVALID_REQUEST, "x".repeat(80)),
            Case(bodyWithout("schemaVersion"), 400, ErrorCodes.INVALID_REQUEST, "valid-1"),
            Case(bodyWith("schemaVersion", jsonString("1")), 400, ErrorCodes.INVALID_REQUEST, "valid-1"),
            Case(bodyWith("schemaVersion", jsonInt(2)), 422, ErrorCodes.INVALID_REQUEST, "valid-1"),
            Case(bodyWithout("text"), 400, ErrorCodes.INVALID_REQUEST, "valid-1"),
            Case(bodyWith("text", jsonInt(123)), 400, ErrorCodes.INVALID_REQUEST, "valid-1"),
            Case(bodyWith("text", jsonString("")), 422, ErrorCodes.INVALID_REQUEST, "valid-1"),
            Case(bodyWith("text", jsonString("a".repeat(4001))), 413, ErrorCodes.TEXT_TOO_LONG, "valid-1"),
            Case(bodyWithout("timezone"), 400, ErrorCodes.INVALID_REQUEST, "valid-1"),
            Case(bodyWith("timezone", jsonString("Mars/Phobos")), 422, ErrorCodes.INVALID_REQUEST, "valid-1"),
            Case(bodyWith("timezone", jsonString("+08:00")), 422, ErrorCodes.INVALID_REQUEST, "valid-1"),
            Case(bodyWithout("capturedAt"), 400, ErrorCodes.INVALID_REQUEST, "valid-1"),
            Case(bodyWith("capturedAt", jsonString("2026-12-10 08:10")), 422, ErrorCodes.INVALID_REQUEST, "valid-1"),
            Case(bodyWith("capturedAt", jsonString("2026-12-10T08:10:00+08:00")), 422, ErrorCodes.INVALID_REQUEST, "valid-1"),
            Case(bodyWith("sourceSentAt", jsonString("yesterday")), 422, ErrorCodes.INVALID_REQUEST, "valid-1"),
            Case(bodyWith("sourceSentAt", jsonInt(42)), 400, ErrorCodes.INVALID_REQUEST, "valid-1"),
            Case(bodyWith("sourceLabel", jsonString("x".repeat(101))), 422, ErrorCodes.INVALID_REQUEST, "valid-1"),
            Case(bodyWith("sourceLabel", jsonInt(42)), 400, ErrorCodes.INVALID_REQUEST, "valid-1"),
        )

        for (case in cases) {
            val response = client.postExtract(case.body)
            response.assertError(case.status, case.code, case.requestId)
        }
        assertEquals("invalid requests must never reach the provider", 0, provider.calls)

        // Boundary: exactly 4000 code points is accepted (no tasks in filler text -> empty list).
        val atLimit = client.postExtract(extractBody(requestId = "limit-ok", text = "a".repeat(4_000)))
        assertEquals(200, atLimit.status.value)
        assertEquals(0, TEST_JSON.decodeFromString(ExtractResponse.serializer(), atLimit.bodyAsText()).candidates.size)
        val overLimit = client.postExtract(extractBody(requestId = "limit-over", text = "a".repeat(4_001)))
        overLimit.assertError(413, ErrorCodes.TEXT_TOO_LONG, "limit-over")
    }

    @Test
    fun unknownJsonFieldsAreIgnoredAndContentTypeMustBeJson() = testApplication {
        application { testModule(provider = FakeExtractionProvider()) }
        val client = createClient {}

        val withExtra = extractBody(
            requestId = "extra-fields",
            extra = { put("futureField", JsonPrimitive("ignored")); put("another", JsonPrimitive(1)) },
        )
        val ok = client.postExtract(withExtra)
        assertEquals(200, ok.status.value)
        assertEquals("extra-fields", TEST_JSON.decodeFromString(ExtractResponse.serializer(), ok.bodyAsText()).requestId)

        val plain = client.post("/api/v1/ai/extract-task") {
            contentType(ContentType.Text.Plain)
            setBody(extractJson(sampleRequest(requestId = "plain-ct")))
        }
        plain.assertError(400, ErrorCodes.INVALID_REQUEST, "")
    }

    @Test
    fun oversizedRequestBodyIsRejectedWith413() = testApplication {
        application { testModule(provider = FakeExtractionProvider(), config = testConfig(maxBodyBytes = 65_536)) }
        val client = createClient {}
        val huge = extractBody(requestId = "huge", text = "a".repeat(70_000))
        val response = client.postExtract(huge)
        response.assertError(413, ErrorCodes.TEXT_TOO_LONG)
    }

    @Test
    fun corsPreflightAllowsLocalDevelopmentOrigins() = testApplication {
        application { testModule() }
        val client = createClient {}
        val preflight = client.options("/api/v1/ai/extract-task") {
            header("Origin", "http://localhost:5173")
            header("Access-Control-Request-Method", "POST")
            header("Access-Control-Request-Headers", "authorization,content-type")
        }
        assertTrue("preflight status ${preflight.status.value}", preflight.status.value in 200..299)
        // Ktor's anyHost() answers "*"; browsers accept it here because no cookies/credentials are used.
        assertTrue(
            "expected wildcard or echoed origin, got ${preflight.headers["Access-Control-Allow-Origin"]}",
            preflight.headers["Access-Control-Allow-Origin"] in setOf("*", "http://localhost:5173"),
        )
        val allowedHeaders = preflight.headers["Access-Control-Allow-Headers"]?.lowercase().orEmpty()
        assertTrue("preflight should allow Authorization", allowedHeaders.contains("authorization"))
        assertTrue("preflight should allow Content-Type", allowedHeaders.contains("content-type"))
    }

    @Test
    fun unknownRoutesAndMethodsUseTheJsonErrorEnvelope() = testApplication {
        application { testModule() }
        val client = createClient {}
        val notFound = client.get("/api/v1/does-not-exist")
        notFound.assertError(404, ErrorCodes.NOT_FOUND, "")
        val wrongMethod = client.get("/api/v1/ai/extract-task")
        wrongMethod.assertError(405, ErrorCodes.METHOD_NOT_ALLOWED, "")
    }
}
