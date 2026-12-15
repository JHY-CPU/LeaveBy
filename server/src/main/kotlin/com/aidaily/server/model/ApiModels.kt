package com.aidaily.server.model

import kotlinx.serialization.Serializable

/** Body of `POST /api/v1/session`. The request body itself is optional. */
@Serializable
data class SessionRequest(
    val clientId: String? = null,
)

@Serializable
data class SessionResponse(
    val token: String,
    val expiresAt: String,
    val expiresIn: Long,
)

/**
 * Request of `POST /api/v1/ai/extract-task`.
 *
 * The raw JSON is validated manually (see RequestValidator) so that malformed input can be
 * mapped to the public error envelope. This type is the canonical, normalized representation.
 */
@Serializable
data class ExtractRequest(
    val requestId: String,
    val schemaVersion: Int,
    val text: String,
    val timezone: String,
    val capturedAt: String,
    val sourceSentAt: String? = null,
    val sourceLabel: String? = null,
)

@Serializable
enum class DeadlinePrecision {
    NONE,
    DATE,
    DATE_TIME,
}

@Serializable
data class Candidate(
    val candidateId: String = "",
    val title: String,
    val owner: String? = null,
    val deadline: String? = null,
    val deadlineText: String? = null,
    val deadlinePrecision: DeadlinePrecision = DeadlinePrecision.NONE,
    val windowStart: String? = null,
    val windowEnd: String? = null,
    val location: String? = null,
    val materials: List<String> = emptyList(),
    val evidence: Map<String, String> = emptyMap(),
    val needsConfirmation: List<String> = emptyList(),
    val action: String = "create",
)

@Serializable
data class ExtractResponse(
    val requestId: String,
    val schemaVersion: Int = 1,
    val candidates: List<Candidate>,
)

@Serializable
data class ErrorDetail(
    val code: String,
    val message: String,
    val retryable: Boolean = false,
)

/** Every non-2xx response uses this envelope. Errors never carry candidates. */
@Serializable
data class ErrorResponse(
    val requestId: String,
    val error: ErrorDetail,
)
