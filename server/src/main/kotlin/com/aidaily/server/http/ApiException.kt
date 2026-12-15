package com.aidaily.server.http

import io.ktor.http.HttpStatusCode

/** Stable public error codes. Keep in sync with docs/openapi.yaml and docs/backend.md. */
object ErrorCodes {
    const val INVALID_JSON = "INVALID_JSON"
    const val INVALID_REQUEST = "INVALID_REQUEST"
    const val TEXT_TOO_LONG = "TEXT_TOO_LONG"
    const val UNAUTHORIZED = "UNAUTHORIZED"
    const val REQUEST_ID_CONFLICT = "REQUEST_ID_CONFLICT"
    const val RATE_LIMITED = "RATE_LIMITED"
    const val MODEL_TIMEOUT = "MODEL_TIMEOUT"
    const val MODEL_UNAVAILABLE = "MODEL_UNAVAILABLE"
    const val INVALID_MODEL_OUTPUT = "INVALID_MODEL_OUTPUT"

    // Protocol-level fallbacks (not produced by normal endpoint validation).
    const val NOT_FOUND = "NOT_FOUND"
    const val METHOD_NOT_ALLOWED = "METHOD_NOT_ALLOWED"
    const val INTERNAL_ERROR = "INTERNAL_ERROR"
}

/**
 * An error that is safe to expose to the client. Messages never contain user text, raw model
 * output, tokens or secrets. Response headers are limited to protocol hints (e.g. Retry-After).
 */
class ApiException(
    val status: HttpStatusCode,
    val code: String,
    override val message: String,
    val retryable: Boolean = false,
    val headers: Map<String, String> = emptyMap(),
) : RuntimeException(message)
