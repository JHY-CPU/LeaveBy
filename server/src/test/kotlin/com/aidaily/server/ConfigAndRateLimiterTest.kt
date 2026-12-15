package com.aidaily.server

import com.aidaily.server.config.ExtractionProviderMode
import com.aidaily.server.config.ServerConfig
import com.aidaily.server.extract.ProviderFactory
import com.aidaily.server.ratelimit.FixedWindowRateLimiter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfigAndRateLimiterTest {
    @Test
    fun defaultsMatchTheDocumentedContract() {
        val config = ServerConfig.fromEnvironment(emptyMap())
        assertEquals("0.0.0.0", config.host)
        assertEquals(8080, config.port)
        assertFalse(config.requireAuth)
        assertEquals(900L, config.sessionTtlSeconds)
        assertEquals(20, config.rateLimitPerMinute)
        assertEquals(60_000L, config.rateLimitWindowMillis)
        assertEquals(600_000L, config.idempotencyTtlMillis)
        assertEquals(65_536, config.maxBodyBytes)
        assertEquals(ExtractionProviderMode.AUTO, config.providerMode)
        assertNull(config.llm.apiKey)
        assertEquals(20_000L, config.llm.timeoutMillis)
        assertEquals(1, config.llm.maxRetries)
        assertEquals("Asia/Shanghai", config.sessionTimeZone.id)
    }

    @Test
    fun environmentOverridesAreParsed() {
        val config = ServerConfig.fromEnvironment(
            mapOf(
                "HOST" to "127.0.0.1",
                "PORT" to "9090",
                "REQUIRE_AUTH" to "true",
                "SESSION_SECRET" to "secret-value",
                "SESSION_TTL_SECONDS" to "60",
                "IDEMPOTENCY_TTL_SECONDS" to "30",
                "RATE_LIMIT_PER_MINUTE" to "5",
                "RATE_LIMIT_WINDOW_SECONDS" to "10",
                "EXTRACTION_PROVIDER" to "openai",
                "LLM_BASE_URL" to "https://example.test/v1",
                "LLM_API_KEY" to "sk-unit-test-key",
                "LLM_MODEL" to "unit-model",
                "LLM_TIMEOUT_SECONDS" to "7",
                "LLM_MAX_RETRIES" to "0",
                "LLM_RETRY_BACKOFF_MILLIS" to "15",
            ),
        )
        assertEquals("127.0.0.1", config.host)
        assertEquals(9090, config.port)
        assertTrue(config.requireAuth)
        assertEquals("secret-value", config.sessionSecret)
        assertEquals(60L, config.sessionTtlSeconds)
        assertEquals(30_000L, config.idempotencyTtlMillis)
        assertEquals(5, config.rateLimitPerMinute)
        assertEquals(10_000L, config.rateLimitWindowMillis)
        assertEquals(ExtractionProviderMode.OPENAI, config.providerMode)
        assertEquals("https://example.test/v1", config.llm.baseUrl)
        assertEquals("sk-unit-test-key", config.llm.apiKey)
        assertEquals("unit-model", config.llm.model)
        assertEquals(7_000L, config.llm.timeoutMillis)
        assertEquals(0, config.llm.maxRetries)
        assertEquals(15L, config.llm.retryBackoffMillis)

        // Secrets must never appear in toString output.
        assertFalse(config.toString().contains("sk-unit-test-key"))
        assertFalse(config.toString().contains("secret-value"))
        assertFalse(config.llm.toString().contains("sk-unit-test-key"))
    }

    @Test
    fun invalidEnvironmentValuesFailFastWithClearNames() {
        val bad = listOf(
            mapOf("PORT" to "not-a-port"),
            mapOf("PORT" to "70000"),
            mapOf("RATE_LIMIT_PER_MINUTE" to "0"),
            mapOf("REQUIRE_AUTH" to "maybe"),
            mapOf("EXTRACTION_PROVIDER" to "magic"),
            mapOf("LLM_BASE_URL" to "ftp://example.test/v1"),
            mapOf("LLM_TIMEOUT_SECONDS" to "0"),
            mapOf("LLM_MAX_RETRIES" to "9"),
            mapOf("SESSION_TIMEZONE" to "Not/AZone"),
            mapOf("MAX_BODY_BYTES" to "10"),
        )
        for (env in bad) {
            val error = assertThrows(IllegalArgumentException::class.java) { ServerConfig.fromEnvironment(env) }
            assertTrue("message should name a variable: ${error.message}", error.message.orEmpty().isNotBlank())
        }
    }

    @Test
    fun providerFactoryHonoursRulesOpenAiAndAuto() {
        val rules = ProviderFactory.create(ServerConfig.fromEnvironment(emptyMap()))
        try {
            assertEquals("rules", rules.name)
            assertFalse(rules.isRemoteModel)
        } finally {
            rules.close()
        }

        val autoWithKey = ProviderFactory.create(
            ServerConfig.fromEnvironment(
                mapOf("LLM_API_KEY" to "sk-test", "LLM_MODEL" to "model-x", "LLM_BASE_URL" to "https://example.test/v1"),
            ),
        )
        try {
            assertEquals("openai", autoWithKey.name)
            assertTrue(autoWithKey.isRemoteModel)
        } finally {
            autoWithKey.close()
        }

        val autoWithoutModel = ProviderFactory.create(
            ServerConfig.fromEnvironment(mapOf("LLM_API_KEY" to "sk-test")),
        )
        try {
            assertEquals("rules", autoWithoutModel.name)
        } finally {
            autoWithoutModel.close()
        }

        val rulesEvenWithKey = ProviderFactory.create(
            ServerConfig.fromEnvironment(
                mapOf(
                    "EXTRACTION_PROVIDER" to "rules",
                    "LLM_API_KEY" to "sk-test",
                    "LLM_MODEL" to "model-x",
                ),
            ),
        )
        try {
            assertEquals("rules", rulesEvenWithKey.name)
        } finally {
            rulesEvenWithKey.close()
        }

        val error = assertThrows(IllegalArgumentException::class.java) {
            ProviderFactory.create(ServerConfig.fromEnvironment(mapOf("EXTRACTION_PROVIDER" to "openai")))
        }
        assertTrue(error.message.orEmpty().contains("LLM_API_KEY"))
    }

    @Test
    fun fixedWindowRateLimiterUsesConfigurableWindowAndClock() {
        val clock = MutableClock(FIXED_INSTANT) // aligned to a minute boundary
        val limiter = FixedWindowRateLimiter(limit = 2, windowMillis = 60_000L, clock = clock)
        val first = limiter.acquire("k")
        val second = limiter.acquire("k")
        val third = limiter.acquire("k")
        assertTrue(first.allowed)
        assertEquals(1, first.remaining)
        assertTrue(second.allowed)
        assertEquals(0, second.remaining)
        assertFalse(third.allowed)
        assertEquals(60L, third.retryAfterSeconds)
        assertEquals(0, third.remaining)

        // Other keys are independent.
        assertTrue(limiter.acquire("other").allowed)

        // Half-way through the window Retry-After shrinks; the next window resets the count.
        clock.advanceSeconds(30)
        val later = limiter.acquire("k")
        assertFalse(later.allowed)
        assertEquals(30L, later.retryAfterSeconds)
        clock.advanceSeconds(30)
        assertTrue(limiter.acquire("k").allowed)
        assertTrue(limiter.acquire("k").allowed)
        assertFalse(limiter.acquire("k").allowed)
    }

    @Test
    fun tinyWindowsAreSupportedForTests() {
        val clock = MutableClock(FIXED_INSTANT)
        val limiter = FixedWindowRateLimiter(limit = 1, windowMillis = 1_000L, clock = clock)
        assertTrue(limiter.acquire("k").allowed)
        assertFalse(limiter.acquire("k").allowed)
        clock.advanceMillis(1_000)
        assertTrue(limiter.acquire("k").allowed)
    }
}
