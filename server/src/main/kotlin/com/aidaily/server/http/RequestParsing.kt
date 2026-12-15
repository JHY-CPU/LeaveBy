package com.aidaily.server.http

import com.aidaily.server.model.ExtractRequest
import com.aidaily.server.util.Hashing
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import java.time.DateTimeException
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Validation failure that is safe to expose. [echoedRequestId] is best-effort (capped at 80 chars,
 * control characters removed) so the client can correlate errors even when the body is malformed.
 */
class RequestValidationError(
    val status: HttpStatusCode,
    val code: String,
    override val message: String,
    val echoedRequestId: String = "",
) : RuntimeException(message)

/**
 * A fully validated and normalized extract request. Relative-date calculations and fingerprints use
 * these parsed values, never raw strings.
 */
data class ValidatedExtractRequest(
    val requestId: String,
    val text: String,
    val timezone: ZoneId,
    val capturedAt: LocalDateTime,
    val sourceSentAt: LocalDateTime?,
    val sourceLabel: String?,
) {
    val schemaVersion: Int get() = 1

    fun toApiRequest(): ExtractRequest = ExtractRequest(
        requestId = requestId,
        schemaVersion = 1,
        text = text,
        timezone = timezone.id,
        capturedAt = capturedAt.toString(),
        sourceSentAt = sourceSentAt?.toString(),
        sourceLabel = sourceLabel,
    )

    /**
     * Canonical request fingerprint for idempotency. Semantically equal requests (e.g. JSON
     * whitespace/key-order differences or equivalent timestamp spellings) match; `text`,
     * `timezone`, `capturedAt`, `sourceSentAt` and `sourceLabel` differences do not.
     */
    fun fingerprint(): String {
        val builder = StringBuilder()
        fun append(value: String?) {
            if (value == null) {
                builder.append("-1:")
            } else {
                builder.append(value.length).append(':').append(value)
            }
            builder.append('|')
        }
        append(requestId)
        append(schemaVersion.toString())
        append(text)
        append(timezone.id)
        append(capturedAt.toString())
        append(sourceSentAt?.toString())
        append(sourceLabel)
        return Hashing.sha256Hex(builder.toString())
    }
}

object RequestParser {
    private val json = Json { ignoreUnknownKeys = true }
    private const val MAX_TIMEZONE_CHARS = 64
    private const val MAX_SOURCE_LABEL_CHARS = 100
    private val CLIENT_ID_REGEX = Regex("^[A-Za-z0-9._-]{1,64}$")
    private val RAW_REQUEST_ID_REGEX = Regex("\"requestId\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")

    fun parseExtract(
        rawBody: String,
        maxTextChars: Int = 4_000,
        maxRequestIdChars: Int = 80,
    ): ValidatedExtractRequest {
        if (rawBody.isBlank()) {
            throw RequestValidationError(HttpStatusCode.BadRequest, ErrorCodes.INVALID_JSON, "请求体不能为空")
        }
        val root = try {
            json.parseToJsonElement(rawBody)
        } catch (e: Exception) {
            throw RequestValidationError(
                HttpStatusCode.BadRequest,
                ErrorCodes.INVALID_JSON,
                "请求体不是合法的 JSON",
                bestEffortRequestIdFromRaw(rawBody),
            )
        }
        if (root !is JsonObject) {
            throw RequestValidationError(
                HttpStatusCode.BadRequest,
                ErrorCodes.INVALID_REQUEST,
                "请求体必须是 JSON 对象",
            )
        }

        val rawRequestId = root["requestId"]
        val echo = when (rawRequestId) {
            is JsonPrimitive -> if (rawRequestId.isString) sanitizeEcho(rawRequestId.content) else ""
            else -> ""
        }
        if (rawRequestId == null || rawRequestId is JsonNull) {
            throw RequestValidationError(HttpStatusCode.BadRequest, ErrorCodes.INVALID_REQUEST, "requestId 为必填项", echo)
        }
        if (rawRequestId !is JsonPrimitive || !rawRequestId.isString) {
            throw RequestValidationError(HttpStatusCode.BadRequest, ErrorCodes.INVALID_REQUEST, "requestId 必须是字符串", echo)
        }
        val requestId = rawRequestId.content
        if (requestId.isBlank()) {
            throw RequestValidationError(HttpStatusCode.UnprocessableEntity, ErrorCodes.INVALID_REQUEST, "requestId 不能为空", echo)
        }
        if (requestId.any { it.isISOControl() }) {
            throw RequestValidationError(
                HttpStatusCode.UnprocessableEntity,
                ErrorCodes.INVALID_REQUEST,
                "requestId 不能包含控制字符",
                echo,
            )
        }
        if (requestId.codePointCount(0, requestId.length) > maxRequestIdChars) {
            throw RequestValidationError(
                HttpStatusCode.UnprocessableEntity,
                ErrorCodes.INVALID_REQUEST,
                "requestId 不能超过 $maxRequestIdChars 个字符",
                echo,
            )
        }

        val rawSchemaVersion = root["schemaVersion"]
        if (rawSchemaVersion == null || rawSchemaVersion is JsonNull) {
            throw RequestValidationError(HttpStatusCode.BadRequest, ErrorCodes.INVALID_REQUEST, "schemaVersion 为必填项", echo)
        }
        if (rawSchemaVersion !is JsonPrimitive || rawSchemaVersion.isString) {
            throw RequestValidationError(HttpStatusCode.BadRequest, ErrorCodes.INVALID_REQUEST, "schemaVersion 必须是整数 1", echo)
        }
        val schemaVersion = rawSchemaVersion.intOrNull
        if (schemaVersion == null) {
            throw RequestValidationError(HttpStatusCode.BadRequest, ErrorCodes.INVALID_REQUEST, "schemaVersion 必须是整数 1", echo)
        }
        if (schemaVersion != 1) {
            throw RequestValidationError(
                HttpStatusCode.UnprocessableEntity,
                ErrorCodes.INVALID_REQUEST,
                "仅支持 schemaVersion=1",
                echo,
            )
        }

        val rawText = root["text"]
        if (rawText == null || rawText is JsonNull) {
            throw RequestValidationError(HttpStatusCode.BadRequest, ErrorCodes.INVALID_REQUEST, "text 为必填项", echo)
        }
        if (rawText !is JsonPrimitive || !rawText.isString) {
            throw RequestValidationError(HttpStatusCode.BadRequest, ErrorCodes.INVALID_REQUEST, "text 必须是字符串", echo)
        }
        val text = rawText.content
        if (text.isBlank()) {
            throw RequestValidationError(HttpStatusCode.UnprocessableEntity, ErrorCodes.INVALID_REQUEST, "text 不能为空", echo)
        }
        if (text.codePointCount(0, text.length) > maxTextChars) {
            throw RequestValidationError(
                HttpStatusCode.PayloadTooLarge,
                ErrorCodes.TEXT_TOO_LONG,
                "text 超过 $maxTextChars 字上限",
                echo,
            )
        }

        val rawTimezone = root["timezone"]
        if (rawTimezone == null || rawTimezone is JsonNull) {
            throw RequestValidationError(HttpStatusCode.BadRequest, ErrorCodes.INVALID_REQUEST, "timezone 为必填项", echo)
        }
        if (rawTimezone !is JsonPrimitive || !rawTimezone.isString) {
            throw RequestValidationError(HttpStatusCode.BadRequest, ErrorCodes.INVALID_REQUEST, "timezone 必须是字符串", echo)
        }
        val timezoneText = rawTimezone.content.trim()
        if (timezoneText.isEmpty() || timezoneText.length > MAX_TIMEZONE_CHARS) {
            throw RequestValidationError(
                HttpStatusCode.UnprocessableEntity,
                ErrorCodes.INVALID_REQUEST,
                "timezone 必须是有效的 IANA 时区，例如 Asia/Shanghai",
                echo,
            )
        }
        val timezone = try {
            ZoneId.of(timezoneText)
        } catch (e: DateTimeException) {
            throw RequestValidationError(
                HttpStatusCode.UnprocessableEntity,
                ErrorCodes.INVALID_REQUEST,
                "timezone 必须是有效的 IANA 时区，例如 Asia/Shanghai",
                echo,
            )
        }
        if (timezone is ZoneOffset) {
            throw RequestValidationError(
                HttpStatusCode.UnprocessableEntity,
                ErrorCodes.INVALID_REQUEST,
                "timezone 必须是 IANA 时区（例如 Asia/Shanghai），不能是固定偏移",
                echo,
            )
        }

        val capturedAt = parseRequiredLocalDateTime(root, "capturedAt", echo)
        val sourceSentAt = parseOptionalLocalDateTime(root, "sourceSentAt", echo)

        val rawSourceLabel = root["sourceLabel"]
        val sourceLabel = when {
            rawSourceLabel == null || rawSourceLabel is JsonNull -> null
            rawSourceLabel !is JsonPrimitive || !rawSourceLabel.isString -> throw RequestValidationError(
                HttpStatusCode.BadRequest,
                ErrorCodes.INVALID_REQUEST,
                "sourceLabel 必须是字符串或 null",
                echo,
            )
            else -> {
                val trimmed = rawSourceLabel.content.trim()
                if (trimmed.isEmpty()) {
                    null
                } else {
                    if (trimmed.codePointCount(0, trimmed.length) > MAX_SOURCE_LABEL_CHARS) {
                        throw RequestValidationError(
                            HttpStatusCode.UnprocessableEntity,
                            ErrorCodes.INVALID_REQUEST,
                            "sourceLabel 不能超过 $MAX_SOURCE_LABEL_CHARS 个字符",
                            echo,
                        )
                    }
                    trimmed
                }
            }
        }

        return ValidatedExtractRequest(
            requestId = requestId,
            text = text,
            timezone = timezone,
            capturedAt = capturedAt,
            sourceSentAt = sourceSentAt,
            sourceLabel = sourceLabel,
        )
    }

    /**
     * Parses the optional body of POST /api/v1/session. Returns the validated client id
     * ("android" when no body/clientId is supplied).
     */
    fun parseSessionClientId(rawBody: String?): String {
        if (rawBody == null || rawBody.isBlank()) return "android"
        val root = try {
            json.parseToJsonElement(rawBody)
        } catch (e: Exception) {
            throw RequestValidationError(HttpStatusCode.BadRequest, ErrorCodes.INVALID_JSON, "请求体不是合法的 JSON")
        }
        if (root !is JsonObject) {
            throw RequestValidationError(HttpStatusCode.BadRequest, ErrorCodes.INVALID_REQUEST, "请求体必须是 JSON 对象")
        }
        val rawClientId = root["clientId"]
        if (rawClientId == null || rawClientId is JsonNull) return "android"
        if (rawClientId !is JsonPrimitive || !rawClientId.isString) {
            throw RequestValidationError(HttpStatusCode.BadRequest, ErrorCodes.INVALID_REQUEST, "clientId 必须是字符串")
        }
        val clientId = rawClientId.content.trim()
        if (!CLIENT_ID_REGEX.matches(clientId)) {
            throw RequestValidationError(
                HttpStatusCode.UnprocessableEntity,
                ErrorCodes.INVALID_REQUEST,
                "clientId 只能包含字母、数字、点、下划线和连字符，长度为 1..64",
            )
        }
        return clientId
    }

    private fun parseRequiredLocalDateTime(root: JsonObject, field: String, echo: String): LocalDateTime {
        val raw = root[field]
        if (raw == null || raw is JsonNull) {
            throw RequestValidationError(HttpStatusCode.BadRequest, ErrorCodes.INVALID_REQUEST, "$field 为必填项", echo)
        }
        if (raw !is JsonPrimitive || !raw.isString) {
            throw RequestValidationError(HttpStatusCode.BadRequest, ErrorCodes.INVALID_REQUEST, "$field 必须是字符串", echo)
        }
        return parseLocalDateTime(raw.content, field, echo)
    }

    private fun parseOptionalLocalDateTime(root: JsonObject, field: String, echo: String): LocalDateTime? {
        val raw = root[field]
        if (raw == null || raw is JsonNull) return null
        if (raw !is JsonPrimitive || !raw.isString) {
            throw RequestValidationError(HttpStatusCode.BadRequest, ErrorCodes.INVALID_REQUEST, "$field 必须是字符串或 null", echo)
        }
        return parseLocalDateTime(raw.content, field, echo)
    }

    private fun parseLocalDateTime(value: String, field: String, echo: String): LocalDateTime {
        val parsed = try {
            LocalDateTime.parse(value.trim(), DateTimeFormatter.ISO_LOCAL_DATE_TIME)
        } catch (e: Exception) {
            throw RequestValidationError(
                HttpStatusCode.UnprocessableEntity,
                ErrorCodes.INVALID_REQUEST,
                "$field 必须是 ISO local date-time（不含时区），例如 2026-12-10T08:10",
                echo,
            )
        }
        if (parsed.year !in 2000..2100) {
            throw RequestValidationError(
                HttpStatusCode.UnprocessableEntity,
                ErrorCodes.INVALID_REQUEST,
                "$field 的年份必须在 2000..2100 之间",
                echo,
            )
        }
        return parsed
    }

    /** Removes control characters and caps length for error correlation and log safety. */
    fun sanitizeEcho(raw: String?): String =
        raw.orEmpty().filterNot { it.isISOControl() }.take(80)

    fun bestEffortRequestIdFromRaw(raw: String): String {
        val match = RAW_REQUEST_ID_REGEX.find(raw) ?: return ""
        return sanitizeEcho(match.groupValues[1].replace("\\\"", "\"").replace("\\\\", "\\"))
    }

    fun requestIdFromJsonElement(root: JsonElement?): String {
        val obj = root as? JsonObject ?: return ""
        val primitive = obj["requestId"] as? JsonPrimitive ?: return ""
        return if (primitive.isString) sanitizeEcho(primitive.content) else ""
    }
}
