package com.aidaily.server

import com.aidaily.server.auth.SessionTokens
import com.aidaily.server.config.ServerConfig
import com.aidaily.server.extract.ExtractionProvider
import com.aidaily.server.extract.ProviderTimeoutException
import com.aidaily.server.extract.ProviderUnavailableException
import com.aidaily.server.extract.RulesExtractionProvider
import com.aidaily.server.model.Candidate
import com.aidaily.server.model.DeadlinePrecision
import com.aidaily.server.model.ExtractRequest
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.server.application.Application
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import kotlinx.serialization.json.Json
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/** A settable clock for session expiry, idempotency TTL, rate-limit windows and window tests. */
class MutableClock(
    private var current: Instant = FIXED_INSTANT,
    private val zone: ZoneId = ZoneId.of("Asia/Shanghai"),
) : Clock() {
    override fun getZone(): ZoneId = zone
    override fun withZone(zone: ZoneId): Clock = MutableClock(current, zone)
    override fun instant(): Instant = current
    fun advanceSeconds(seconds: Long) {
        current = current.plusSeconds(seconds)
    }
    fun advanceMillis(millis: Long) {
        current = current.plusMillis(millis)
    }
    fun set(instant: Instant) {
        current = instant
    }
}

/** 2026-12-10 08:10:00 in Asia/Shanghai. */
val FIXED_INSTANT: Instant = Instant.parse("2026-12-10T00:10:00Z")
const val TEST_SECRET = "test-session-secret-0123456789abcdef"
const val TEST_TIMEZONE = "Asia/Shanghai"

const val SAMPLE_TEXT = "器材室通知：明天 18:00 前归还相机。\n" +
    "B203 窗口 16:00–17:00，记得带电池和借用单。\n" +
    "另外，请各组长周五前把纸质版交到 B203。"

val TEST_JSON: Json = Json {
    encodeDefaults = true
    explicitNulls = true
    ignoreUnknownKeys = true
}

fun testConfig(
    requireAuth: Boolean = false,
    rateLimitPerMinute: Int = 20,
    rateLimitWindowMillis: Long = 60_000L,
    idempotencyTtlMillis: Long = 600_000L,
    sessionTtlSeconds: Long = 900L,
    maxBodyBytes: Int = 65_536,
): ServerConfig = ServerConfig(
    host = "127.0.0.1",
    port = 8080,
    sessionSecret = TEST_SECRET,
    sessionTtlSeconds = sessionTtlSeconds,
    sessionTimeZone = ZoneId.of(TEST_TIMEZONE),
    requireAuth = requireAuth,
    rateLimitPerMinute = rateLimitPerMinute,
    rateLimitWindowMillis = rateLimitWindowMillis,
    idempotencyTtlMillis = idempotencyTtlMillis,
    maxBodyBytes = maxBodyBytes,
)

fun sampleRequest(
    requestId: String = "demo-001",
    text: String = SAMPLE_TEXT,
    timezone: String = TEST_TIMEZONE,
    capturedAt: String = "2026-12-10T08:10",
    sourceSentAt: String? = "2026-12-09T20:40",
    sourceLabel: String? = "器材室通知群",
): ExtractRequest = ExtractRequest(
    requestId = requestId,
    schemaVersion = 1,
    text = text,
    timezone = timezone,
    capturedAt = capturedAt,
    sourceSentAt = sourceSentAt,
    sourceLabel = sourceLabel,
)

fun extractJson(request: ExtractRequest = sampleRequest()): String =
    TEST_JSON.encodeToString(ExtractRequest.serializer(), request)

/**
 * Test double for the extraction provider. Default behavior delegates to the real offline rules
 * provider so generic API tests exercise genuine candidates; specific tests override [behavior]
 * to simulate timeouts, invalid output, upstream failures or to count calls.
 */
class FakeExtractionProvider(
    override val name: String = "fake",
    override val isRemoteModel: Boolean = true,
    var behavior: suspend (ExtractRequest) -> List<Candidate> = { request ->
        RulesExtractionProvider().extract(request)
    },
) : ExtractionProvider {
    var calls: Int = 0
        private set
    var lastRequest: ExtractRequest? = null
        private set

    override suspend fun extract(request: ExtractRequest): List<Candidate> {
        calls += 1
        lastRequest = request
        return behavior(request)
    }
}

fun candidate(
    title: String = "归还相机",
    owner: String? = "我",
    deadline: String? = "2026-12-10T18:00:00",
    deadlineText: String? = "明天 18:00 前",
    deadlinePrecision: DeadlinePrecision = DeadlinePrecision.DATE_TIME,
    windowStart: String? = null,
    windowEnd: String? = null,
    location: String? = null,
    materials: List<String> = emptyList(),
    evidence: Map<String, String> = mapOf(
        "title" to "归还相机",
        "deadline" to "明天 18:00 前",
    ),
    needsConfirmation: List<String> = emptyList(),
    action: String = "create",
): Candidate = Candidate(
    candidateId = "",
    title = title,
    owner = owner,
    deadline = deadline,
    deadlineText = deadlineText,
    deadlinePrecision = deadlinePrecision,
    windowStart = windowStart,
    windowEnd = windowEnd,
    location = location,
    materials = materials,
    evidence = evidence,
    needsConfirmation = needsConfirmation,
    action = action,
)

fun validFakeCandidate(): Candidate = candidate()

fun timeoutBehavior(): suspend (ExtractRequest) -> List<Candidate> = {
    throw ProviderTimeoutException()
}

fun unavailableBehavior(): suspend (ExtractRequest) -> List<Candidate> = {
    throw ProviderUnavailableException()
}

fun sessionTokens(clock: Clock = Clock.fixed(FIXED_INSTANT, ZoneOffset.UTC), ttlSeconds: Long = 900L): SessionTokens =
    SessionTokens(
        secret = TEST_SECRET.toByteArray(Charsets.UTF_8),
        clock = clock,
        ttlSeconds = ttlSeconds,
        sessionTimeZone = ZoneId.of(TEST_TIMEZONE),
    )

/** Wires the test application module with the given fakes/config/clock. */
fun Application.testModule(
    provider: ExtractionProvider = FakeExtractionProvider(),
    config: ServerConfig = testConfig(),
    clock: MutableClock = MutableClock(),
    extractLogger: Logger? = null,
) {
    module(
        config = config,
        clock = clock,
        extractionProvider = provider,
        extractLogger = extractLogger ?: LoggerFactory.getLogger("aidaily.extract"),
    )
}

suspend fun HttpClient.postExtract(
    body: String,
    token: String? = null,
    contentType: ContentType? = ContentType.Application.Json,
): HttpResponse = post("/api/v1/ai/extract-task") {
    if (contentType != null) contentType(contentType)
    if (token != null) header(HttpHeaders.Authorization, "Bearer $token")
    setBody(body)
}

suspend fun HttpClient.postSession(body: String? = null): HttpResponse = post("/api/v1/session") {
    if (body != null) {
        contentType(ContentType.Application.Json)
        setBody(body)
    }
}

/** Builds an extract JSON body, omitting fields mapped to null (except JSON null values). */
fun extractBody(
    requestId: String = "req-001",
    text: String = "明天 18:00 前归还相机",
    timezone: String = TEST_TIMEZONE,
    capturedAt: String = "2026-12-10T08:10",
    sourceSentAt: String? = "2026-12-09T20:40",
    schemaVersion: Int = 1,
    sourceLabel: String? = null,
    extra: (kotlinx.serialization.json.JsonObjectBuilder.() -> Unit)? = null,
): String {
    val map = LinkedHashMap<String, JsonElement>()
    map["requestId"] = JsonPrimitive(requestId)
    map["schemaVersion"] = JsonPrimitive(schemaVersion)
    map["text"] = JsonPrimitive(text)
    map["timezone"] = JsonPrimitive(timezone)
    map["capturedAt"] = JsonPrimitive(capturedAt)
    if (sourceSentAt != null) map["sourceSentAt"] = JsonPrimitive(sourceSentAt) else map["sourceSentAt"] = JsonNull
    if (sourceLabel != null) map["sourceLabel"] = JsonPrimitive(sourceLabel)
    return buildJsonObject {
        for ((key, value) in map) put(key, value)
        extra?.invoke(this)
    }.toString()
}

/** Builds a JSON object from explicit fields; null entries mean "omit the key". */
fun jsonBody(vararg fields: Pair<String, JsonElement?>): String = buildJsonObject {
    for ((key, value) in fields) {
        if (value != null) put(key, value)
    }
}.toString()

fun jsonString(value: String): JsonElement = JsonPrimitive(value)
fun jsonInt(value: Int): JsonElement = JsonPrimitive(value)
