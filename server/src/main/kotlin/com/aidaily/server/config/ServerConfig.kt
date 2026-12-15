package com.aidaily.server.config

import java.net.URI
import java.time.ZoneId

enum class ExtractionProviderMode {
    RULES,
    OPENAI,
    AUTO,
}

/**
 * Settings for the optional OpenAI-compatible chat-completions provider.
 *
 * Never log this object or [apiKey]. [toString] redacts the key.
 */
data class LlmSettings(
    val baseUrl: String? = null,
    val apiKey: String? = null,
    val model: String? = null,
    val timeoutMillis: Long = 20_000L,
    val maxRetries: Int = 1,
    val retryBackoffMillis: Long = 300L,
    val maxResponseBytes: Int = 1_000_000,
) {
    override fun toString(): String =
        "LlmSettings(baseUrl=$baseUrl, apiKey=${if (apiKey.isNullOrBlank()) "<unset>" else "***"}, " +
            "model=$model, timeoutMillis=$timeoutMillis, maxRetries=$maxRetries, " +
            "retryBackoffMillis=$retryBackoffMillis, maxResponseBytes=$maxResponseBytes)"
}

/**
 * Immutable runtime configuration. `ServerConfig.fromEnvironment()` reads environment variables;
 * tests construct copies of this data class directly and inject a clock.
 *
 * The session secret is deliberately not printed by [toString].
 */
data class ServerConfig(
    val host: String = DEFAULT_HOST,
    val port: Int = DEFAULT_PORT,
    val sessionSecret: String? = null,
    val sessionTtlSeconds: Long = DEFAULT_SESSION_TTL_SECONDS,
    /** Only used to render the local date-time `expiresAt`; token verification uses epoch seconds. */
    val sessionTimeZone: ZoneId = ZoneId.of(DEFAULT_SESSION_TIMEZONE),
    val requireAuth: Boolean = false,
    val rateLimitPerMinute: Int = DEFAULT_RATE_LIMIT_PER_MINUTE,
    val rateLimitWindowMillis: Long = 60_000L,
    val idempotencyTtlMillis: Long = DEFAULT_IDEMPOTENCY_TTL_MILLIS,
    val maxBodyBytes: Int = DEFAULT_MAX_BODY_BYTES,
    val maxTextChars: Int = 4_000,
    val maxRequestIdChars: Int = 80,
    val maxCandidates: Int = 10,
    val providerMode: ExtractionProviderMode = ExtractionProviderMode.AUTO,
    val llm: LlmSettings = LlmSettings(),
) {
    override fun toString(): String =
        "ServerConfig(host=$host, port=$port, sessionSecret=${if (sessionSecret.isNullOrBlank()) "<unset>" else "***"}, " +
            "sessionTtlSeconds=$sessionTtlSeconds, sessionTimeZone=$sessionTimeZone, requireAuth=$requireAuth, " +
            "rateLimitPerMinute=$rateLimitPerMinute, rateLimitWindowMillis=$rateLimitWindowMillis, " +
            "idempotencyTtlMillis=$idempotencyTtlMillis, maxBodyBytes=$maxBodyBytes, maxTextChars=$maxTextChars, " +
            "providerMode=$providerMode, llm=$llm)"

    companion object {
        const val DEFAULT_HOST = "0.0.0.0"
        const val DEFAULT_PORT = 8080
        const val DEFAULT_SESSION_TTL_SECONDS = 900L
        const val DEFAULT_SESSION_TIMEZONE = "Asia/Shanghai"
        const val DEFAULT_RATE_LIMIT_PER_MINUTE = 20
        const val DEFAULT_IDEMPOTENCY_TTL_MILLIS = 600_000L
        const val DEFAULT_MAX_BODY_BYTES = 65_536
        const val DEFAULT_LLM_BASE_URL = "https://api.deepseek.com/v1"
        const val DEFAULT_LLM_TIMEOUT_SECONDS = 20L
        const val DEFAULT_LLM_MAX_RETRIES = 1
        const val DEFAULT_LLM_RETRY_BACKOFF_MILLIS = 300L

        /**
         * Reads and validates environment variables. Unknown variables are ignored.
         * Invalid values fail fast with a message that names the variable (never a secret value).
         */
        fun fromEnvironment(env: Map<String, String> = System.getenv()): ServerConfig {
            fun raw(name: String): String? = env[name]?.trim()?.takeIf { it.isNotEmpty() }

            fun longValue(name: String, default: Long, min: Long, max: Long): Long {
                val text = raw(name) ?: return default
                val value = text.toLongOrNull()
                    ?: throw IllegalArgumentException("$name 必须是整数")
                if (value < min || value > max) {
                    throw IllegalArgumentException("$name 必须在 $min..$max 之间")
                }
                return value
            }

            fun intValue(name: String, default: Int, min: Int, max: Int): Int =
                longValue(name, default.toLong(), min.toLong(), max.toLong()).toInt()

            fun boolValue(name: String, default: Boolean): Boolean {
                val text = raw(name)?.lowercase() ?: return default
                return when (text) {
                    "true", "1", "yes" -> true
                    "false", "0", "no" -> false
                    else -> throw IllegalArgumentException("$name 必须是 true 或 false")
                }
            }

            val providerMode = when (val value = raw("EXTRACTION_PROVIDER")?.lowercase() ?: "auto") {
                "rules" -> ExtractionProviderMode.RULES
                "openai" -> ExtractionProviderMode.OPENAI
                "auto" -> ExtractionProviderMode.AUTO
                else -> throw IllegalArgumentException("EXTRACTION_PROVIDER 必须是 rules、openai 或 auto")
            }

            val sessionTimeZone = try {
                ZoneId.of(raw("SESSION_TIMEZONE") ?: DEFAULT_SESSION_TIMEZONE)
            } catch (e: Exception) {
                throw IllegalArgumentException("SESSION_TIMEZONE 不是有效的 IANA 时区")
            }

            val baseUrl = raw("LLM_BASE_URL")
            if (baseUrl != null) validateBaseUrl(baseUrl)

            val llm = LlmSettings(
                baseUrl = baseUrl,
                apiKey = raw("LLM_API_KEY"),
                model = raw("LLM_MODEL"),
                timeoutMillis = longValue(
                    "LLM_TIMEOUT_SECONDS",
                    DEFAULT_LLM_TIMEOUT_SECONDS,
                    1L,
                    300L,
                ) * 1_000L,
                maxRetries = intValue("LLM_MAX_RETRIES", DEFAULT_LLM_MAX_RETRIES, 0, 5),
                retryBackoffMillis = longValue(
                    "LLM_RETRY_BACKOFF_MILLIS",
                    DEFAULT_LLM_RETRY_BACKOFF_MILLIS,
                    0L,
                    10_000L,
                ),
            )

            val host = raw("HOST") ?: DEFAULT_HOST
            if (host.any { it.isWhitespace() }) {
                throw IllegalArgumentException("HOST 不能包含空白字符")
            }

            return ServerConfig(
                host = host,
                port = intValue("PORT", DEFAULT_PORT, 1, 65_535),
                sessionSecret = raw("SESSION_SECRET"),
                sessionTtlSeconds = longValue(
                    "SESSION_TTL_SECONDS",
                    DEFAULT_SESSION_TTL_SECONDS,
                    1L,
                    86_400L,
                ),
                sessionTimeZone = sessionTimeZone,
                requireAuth = boolValue("REQUIRE_AUTH", false),
                rateLimitPerMinute = intValue(
                    "RATE_LIMIT_PER_MINUTE",
                    DEFAULT_RATE_LIMIT_PER_MINUTE,
                    1,
                    1_000_000,
                ),
                rateLimitWindowMillis = longValue(
                    "RATE_LIMIT_WINDOW_SECONDS",
                    60L,
                    1L,
                    3_600L,
                ) * 1_000L,
                idempotencyTtlMillis = longValue(
                    "IDEMPOTENCY_TTL_SECONDS",
                    DEFAULT_IDEMPOTENCY_TTL_MILLIS / 1_000L,
                    1L,
                    86_400L,
                ) * 1_000L,
                maxBodyBytes = intValue(
                    "MAX_BODY_BYTES",
                    DEFAULT_MAX_BODY_BYTES,
                    1_024,
                    1_048_576,
                ),
                providerMode = providerMode,
                llm = llm,
            )
        }

        private fun validateBaseUrl(value: String) {
            val uri = try {
                URI(value)
            } catch (e: Exception) {
                throw IllegalArgumentException("LLM_BASE_URL 不是有效的 URL")
            }
            if (uri.scheme != "http" && uri.scheme != "https") {
                throw IllegalArgumentException("LLM_BASE_URL 只支持 http/https")
            }
            if (uri.host.isNullOrBlank()) {
                throw IllegalArgumentException("LLM_BASE_URL 缺少主机名")
            }
        }
    }
}
