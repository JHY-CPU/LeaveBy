package com.aidaily.server.http

import com.aidaily.server.auth.SessionTokens
import com.aidaily.server.config.ServerConfig
import com.aidaily.server.extract.ExtractionService
import com.aidaily.server.model.ErrorDetail
import com.aidaily.server.model.ErrorResponse
import com.aidaily.server.model.ExtractResponse
import com.aidaily.server.model.SessionResponse
import com.aidaily.server.util.Hashing
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.withCharset
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.plugins.cors.routing.CORS
import io.ktor.server.plugins.origin
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.contentType
import io.ktor.server.request.httpMethod
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

private val API_JSON: Json = Json {
    encodeDefaults = true
    explicitNulls = true
    ignoreUnknownKeys = true
}

private const val SESSION_MAX_BODY_BYTES = 8_192
private val JSON_MEDIA_TYPE: ContentType = ContentType.Application.Json.withCharset(Charsets.UTF_8)

private class BodyTooLargeException : Exception()

/**
 * Installs the HTTP layer: CORS, uniform JSON errors, health, session and extraction endpoints.
 *
 * Logging discipline: only the extract handler writes an access-style line, and that line contains
 * only requestId, durationMs, provider, status and error code. No request text, no candidates, no
 * tokens, no Authorization headers, no IP addresses, no upstream bodies and no secrets are logged.
 * We intentionally do NOT install Ktor CallLogging (which logs raw paths/methods and cannot carry
 * our requestId/duration/provider correlation).
 */
fun Application.configureApi(
    config: ServerConfig,
    clock: java.time.Clock,
    tokens: SessionTokens,
    service: ExtractionService,
    extractLogger: Logger = LoggerFactory.getLogger("aidaily.extract"),
) {
    install(CORS) {
        anyHost()
        allowMethod(HttpMethod.Get)
        allowMethod(HttpMethod.Post)
        allowMethod(HttpMethod.Options)
        allowHeader(HttpHeaders.Authorization)
        allowHeader(HttpHeaders.ContentType)
        allowHeader(HttpHeaders.Accept)
        allowHeader(HttpHeaders.UserAgent)
        exposeHeader(HttpHeaders.RetryAfter)
        allowNonSimpleContentTypes = true
        allowCredentials = false
    }

    install(StatusPages) {
        status(HttpStatusCode.NotFound) { call, _ ->
            call.respondError(
                status = HttpStatusCode.NotFound,
                requestId = "",
                code = ErrorCodes.NOT_FOUND,
                message = "接口不存在",
                retryable = false,
            )
        }
        status(HttpStatusCode.MethodNotAllowed) { call, _ ->
            call.respondError(
                status = HttpStatusCode.MethodNotAllowed,
                requestId = "",
                code = ErrorCodes.METHOD_NOT_ALLOWED,
                message = "请求方法不受支持",
                retryable = false,
            )
        }
        exception<Throwable> { call, cause ->
            LoggerFactory.getLogger("aidaily.server").error("unhandled error type={}", cause.javaClass.simpleName)
            runCatching {
                call.respondError(
                    status = HttpStatusCode.InternalServerError,
                    requestId = "",
                    code = ErrorCodes.INTERNAL_ERROR,
                    message = "服务内部错误，请稍后重试",
                    retryable = true,
                )
            }
        }
    }

    routing {
        get("/healthz") {
            call.respondApiJson(HttpStatusCode.OK, """{"status":"ok"}""")
        }
        post("/api/v1/session") {
            handleSession(call, tokens)
        }
        post("/api/v1/ai/extract-task") {
            handleExtract(call, config, tokens, service, extractLogger)
        }
    }
}

private suspend fun handleSession(call: ApplicationCall, tokens: SessionTokens) {
    try {
        val bodyText = readSessionBody(call)
        if (bodyText != null && bodyText.isNotBlank() && !isJsonContentType(call.request.contentType())) {
            throw RequestValidationError(
                HttpStatusCode.BadRequest,
                ErrorCodes.INVALID_REQUEST,
                "会话请求仅支持 application/json",
            )
        }
        val clientId = RequestParser.parseSessionClientId(bodyText)
        val issued = tokens.issue(clientId)
        val response = SessionResponse(issued.token, issued.expiresAt, issued.expiresIn)
        call.respondApiJson(HttpStatusCode.OK, API_JSON.encodeToString(SessionResponse.serializer(), response))
    } catch (e: RequestValidationError) {
        call.respondError(e.status, "", e.code, e.message, retryable = false)
    } catch (e: ApiException) {
        call.respondError(e.status, "", e.code, e.message, e.retryable, e.headers)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        call.respondError(
            HttpStatusCode.InternalServerError,
            "",
            ErrorCodes.INTERNAL_ERROR,
            "服务内部错误，请稍后重试",
            retryable = true,
        )
    }
}

private suspend fun handleExtract(
    call: ApplicationCall,
    config: ServerConfig,
    tokens: SessionTokens,
    service: ExtractionService,
    logger: Logger,
) {
    val startedNanos = System.nanoTime()
    var logRequestId = "-"
    var finalStatus = HttpStatusCode.OK
    var errorCode: String? = null

    try {
        if (!isJsonContentType(call.request.contentType())) {
            throw RequestValidationError(
                HttpStatusCode.BadRequest,
                ErrorCodes.INVALID_REQUEST,
                "仅支持 application/json 请求体",
            )
        }
        val bodyText = readExtractBody(call, config.maxBodyBytes)
        val earlyRequestId = RequestParser.sanitizeEcho(RequestParser.bestEffortRequestIdFromRaw(bodyText))
        logRequestId = earlyRequestId.ifEmpty { "-" }

        // Authenticate before parsing/validating the payload. requestId for a 401 is best-effort
        // extracted from the raw body so clients can still correlate the failure.
        val rateLimitKey = authenticate(call, config, tokens)

        val validated = RequestParser.parseExtract(bodyText, config.maxTextChars, config.maxRequestIdChars)
        logRequestId = RequestParser.sanitizeEcho(validated.requestId).ifEmpty { "-" }

        val response = service.extract(validated, rateLimitKey)
        call.respondApiJson(HttpStatusCode.OK, API_JSON.encodeToString(ExtractResponse.serializer(), response))
    } catch (e: RequestValidationError) {
        finalStatus = e.status
        errorCode = e.code
        if (e.echoedRequestId.isNotEmpty()) {
            logRequestId = RequestParser.sanitizeEcho(e.echoedRequestId).ifEmpty { logRequestId }
        }
        call.respondError(
            status = e.status,
            requestId = logRequestId.takeIf { it != "-" }.orEmpty(),
            code = e.code,
            message = e.message,
            retryable = false,
        )
    } catch (e: ApiException) {
        finalStatus = e.status
        errorCode = e.code
        call.respondError(
            status = e.status,
            requestId = logRequestId.takeIf { it != "-" }.orEmpty(),
            code = e.code,
            message = e.message,
            retryable = e.retryable,
            extraHeaders = e.headers,
        )
    } catch (e: CancellationException) {
        finalStatus = HttpStatusCode.InternalServerError
        errorCode = "CANCELLED"
        throw e
    } catch (e: Exception) {
        finalStatus = HttpStatusCode.InternalServerError
        errorCode = ErrorCodes.INTERNAL_ERROR
        call.respondError(
            status = HttpStatusCode.InternalServerError,
            requestId = logRequestId.takeIf { it != "-" }.orEmpty(),
            code = ErrorCodes.INTERNAL_ERROR,
            message = "服务内部错误，请稍后重试",
            retryable = true,
        )
    } finally {
        val durationMs = (System.nanoTime() - startedNanos) / 1_000_000L
        logger.info(
            "extract requestId={} durationMs={} provider={} status={} error={}",
            logRequestId,
            durationMs,
            service.providerName,
            finalStatus.value,
            errorCode ?: "-",
        )
    }
}

/**
 * Returns the rate-limit bucket key: `token:<sha256(token)>` for an authenticated caller, otherwise
 * `ip:<remoteHost>`. Raw tokens are never used as map keys or logged.
 */
private fun authenticate(call: ApplicationCall, config: ServerConfig, tokens: SessionTokens): String {
    val headers = call.request.headers.getAll(HttpHeaders.Authorization)
    if (headers.isNullOrEmpty()) {
        if (config.requireAuth) {
            throw ApiException(
                HttpStatusCode.Unauthorized,
                ErrorCodes.UNAUTHORIZED,
                "需要 Authorization: Bearer <token> 会话令牌，请先调用 POST /api/v1/session",
                retryable = false,
            )
        }
        val ip = call.request.origin.remoteHost.trim().take(64).ifEmpty { "unknown" }
        return "ip:$ip"
    }
    if (headers.size != 1) throw unauthorized()
    val value = headers[0].trim()
    val token = if (value.length > 7 && value.regionMatches(0, "Bearer ", 0, 7, ignoreCase = true)) {
        value.substring(7).trim()
    } else {
        ""
    }
    if (token.isEmpty() || tokens.verify(token) == null) throw unauthorized()
    return "token:${Hashing.sha256Hex(token)}"
}

private fun unauthorized(): ApiException = ApiException(
    status = HttpStatusCode.Unauthorized,
    code = ErrorCodes.UNAUTHORIZED,
    message = "会话令牌无效或已过期，请重新调用 POST /api/v1/session 获取",
    retryable = false,
)

private fun isJsonContentType(contentType: ContentType): Boolean {
    if (contentType == ContentType.Any) return true
    val type = contentType.contentType.lowercase()
    val subtype = contentType.contentSubtype.lowercase()
    return type == "application" && (subtype == "json" || subtype.endsWith("+json"))
}

private suspend fun readExtractBody(call: ApplicationCall, maxBytes: Int): String {
    val declared = call.request.headers[HttpHeaders.ContentLength]?.trim()?.toLongOrNull()
    if (declared != null && declared > maxBytes) {
        throw RequestValidationError(
            HttpStatusCode.PayloadTooLarge,
            ErrorCodes.TEXT_TOO_LONG,
            "请求体超过 ${maxBytes / 1024}KB 上限",
        )
    }
    val bytes = try {
        call.readBodyLimited(maxBytes)
    } catch (e: BodyTooLargeException) {
        throw RequestValidationError(
            HttpStatusCode.PayloadTooLarge,
            ErrorCodes.TEXT_TOO_LONG,
            "请求体超过 ${maxBytes / 1024}KB 上限",
        )
    }
    return decodeUtf8Strict(bytes)
        ?: throw RequestValidationError(
            HttpStatusCode.BadRequest,
            ErrorCodes.INVALID_JSON,
            "请求体必须是 UTF-8 编码的 JSON",
        )
}

private suspend fun readSessionBody(call: ApplicationCall): String? {
    val bytes = try {
        call.readBodyLimited(SESSION_MAX_BODY_BYTES)
    } catch (e: BodyTooLargeException) {
        throw RequestValidationError(
            HttpStatusCode.BadRequest,
            ErrorCodes.INVALID_REQUEST,
            "会话请求体过大",
        )
    }
    if (bytes.isEmpty()) return null
    return decodeUtf8Strict(bytes)
        ?: throw RequestValidationError(
            HttpStatusCode.BadRequest,
            ErrorCodes.INVALID_JSON,
            "请求体必须是 UTF-8 编码的 JSON",
        )
}

private suspend fun ApplicationCall.readBodyLimited(maxBytes: Int): ByteArray {
    val channel = receiveChannel()
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(8_192)
    while (true) {
        val read = channel.readAvailable(buffer, 0, buffer.size)
        if (read == -1) break
        if (read == 0) continue
        if (out.size() + read > maxBytes) throw BodyTooLargeException()
        out.write(buffer, 0, read)
    }
    return out.toByteArray()
}

private fun decodeUtf8Strict(bytes: ByteArray): String? = try {
    val decoder = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
    decoder.decode(ByteBuffer.wrap(bytes)).toString()
} catch (e: Exception) {
    null
}

private suspend fun ApplicationCall.respondApiJson(status: HttpStatusCode, body: String) {
    response.headers.append(HttpHeaders.CacheControl, "no-store")
    response.headers.append("X-Content-Type-Options", "nosniff")
    respondText(body, JSON_MEDIA_TYPE, status)
}

private suspend fun ApplicationCall.respondError(
    status: HttpStatusCode,
    requestId: String,
    code: String,
    message: String,
    retryable: Boolean,
    extraHeaders: Map<String, String> = emptyMap(),
) {
    if (status == HttpStatusCode.Unauthorized) {
        response.headers.append(HttpHeaders.WWWAuthenticate, "Bearer realm=\"aidaily\"")
    }
    for ((name, value) in extraHeaders) {
        response.headers.append(name, value)
    }
    val envelope = ErrorResponse(requestId, ErrorDetail(code, message, retryable))
    val body = API_JSON.encodeToString(ErrorResponse.serializer(), envelope)
    response.headers.append(HttpHeaders.CacheControl, "no-store")
    response.headers.append("X-Content-Type-Options", "nosniff")
    respondText(body, JSON_MEDIA_TYPE, status)
}
