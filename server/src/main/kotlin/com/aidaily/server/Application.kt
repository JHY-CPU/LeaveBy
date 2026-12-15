package com.aidaily.server

import com.aidaily.server.auth.SessionTokens
import com.aidaily.server.config.ServerConfig
import com.aidaily.server.extract.ExtractionProvider
import com.aidaily.server.extract.ExtractionService
import com.aidaily.server.extract.ModelOutputValidator
import com.aidaily.server.extract.ProviderFactory
import com.aidaily.server.http.configureApi
import com.aidaily.server.idempotency.IdempotencyStore
import com.aidaily.server.ratelimit.FixedWindowRateLimiter
import com.aidaily.server.ratelimit.RateLimiter
import io.ktor.server.application.Application
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import org.slf4j.LoggerFactory
import java.time.Clock
import kotlin.system.exitProcess

/**
 * Process entry point (mainClass = com.aidaily.server.ApplicationKt).
 *
 * Reads HOST (default 0.0.0.0), PORT (default 8080) and the other variables documented in
 * docs/backend.md. A JVM shutdown hook stops Netty gracefully and releases the model HTTP client;
 * the application is safe to stop with Ctrl+C or SIGTERM (container stop).
 */
fun main(args: Array<String>) {
    val config = try {
        ServerConfig.fromEnvironment()
    } catch (e: Exception) {
        System.err.println("AI Daily 后端配置错误: ${e.message}")
        exitProcess(1)
    }
    val provider = try {
        ProviderFactory.create(config)
    } catch (e: Exception) {
        System.err.println("AI Daily 后端配置错误: ${e.message}")
        exitProcess(1)
    }

    val serverLog = LoggerFactory.getLogger("aidaily.server")
    serverLog.info(
        "starting host={} port={} provider={} auth={}",
        config.host,
        config.port,
        provider.name,
        if (config.requireAuth) "required" else "optional",
    )

    val server = embeddedServer(Netty, port = config.port, host = config.host) {
        module(
            config = config,
            clock = Clock.systemUTC(),
            extractionProvider = provider,
        )
    }

    Runtime.getRuntime().addShutdownHook(
        Thread({
            runCatching { server.stop(1_500L, 3_000L) }
            runCatching { provider.close() }
        }, "aidaily-shutdown"),
    )

    try {
        server.start(wait = true)
    } catch (e: Exception) {
        System.err.println("AI Daily 后端启动失败: ${e.message ?: e.javaClass.simpleName}")
        runCatching { provider.close() }
        exitProcess(1)
    }
}

/**
 * Testable application module. All dependencies that matter for behavior can be injected:
 * configuration, clock (session TTL, expiration, idempotency TTL, rate-limit windows), provider,
 * session token signer, rate limiter, idempotency store and the extraction access logger.
 *
 * Calling `module()` with no arguments reads configuration from the environment and builds the
 * production wiring (the `main` function passes an already-built provider so it can close it).
 */
fun Application.module(
    config: ServerConfig = ServerConfig.fromEnvironment(),
    clock: Clock = Clock.systemUTC(),
    extractionProvider: ExtractionProvider? = null,
    sessionTokens: SessionTokens? = null,
    rateLimiter: RateLimiter? = null,
    idempotencyStore: IdempotencyStore? = null,
    extractLogger: org.slf4j.Logger = LoggerFactory.getLogger("aidaily.extract"),
) {
    val serverLog = LoggerFactory.getLogger("aidaily.server")
    val provider = extractionProvider ?: ProviderFactory.create(config)
    val tokens = sessionTokens ?: run {
        val secretText = config.sessionSecret?.takeIf { it.isNotBlank() }
        val key = if (secretText != null) {
            SessionTokens.secretFromText(secretText)
        } else {
            serverLog.warn(
                "SESSION_SECRET 未设置：使用进程内随机临时密钥；服务重启后旧令牌立即失效（仅适合本地演示）",
            )
            SessionTokens.randomSecret()
        }
        SessionTokens(
            secret = key,
            clock = clock,
            ttlSeconds = config.sessionTtlSeconds,
            sessionTimeZone = config.sessionTimeZone,
        )
    }
    val limiter = rateLimiter ?: FixedWindowRateLimiter(
        limit = config.rateLimitPerMinute,
        windowMillis = config.rateLimitWindowMillis,
        clock = clock,
    )
    val store = idempotencyStore ?: IdempotencyStore(
        ttlMillis = config.idempotencyTtlMillis,
        clock = clock,
    )
    val validator = ModelOutputValidator(config.maxCandidates)
    val service = ExtractionService(
        provider = provider,
        idempotencyStore = store,
        rateLimiter = limiter,
        validator = validator,
    )
    configureApi(
        config = config,
        clock = clock,
        tokens = tokens,
        service = service,
        extractLogger = extractLogger,
    )
}
