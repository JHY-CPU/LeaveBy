package com.aidaily.core.network

import kotlinx.serialization.Serializable

/** 与 docs/openapi.yaml 的 ExtractTaskRequest 对齐。日期时间为无时区 ISO 本地时间，时区由 timezone 字段声明。 */
@Serializable
data class ExtractionRequest(
    val requestId: String,
    val schemaVersion: Int = 1,
    val text: String,
    val timezone: String,
    val capturedAt: String,
    val sourceSentAt: String? = null,
    val sourceLabel: String? = null,
)

@Serializable
data class ExtractionResponse(
    val requestId: String,
    val schemaVersion: Int = 1,
    val candidates: List<ExtractedCandidateDto> = emptyList(),
)

@Serializable
data class ExtractedCandidateDto(
    val candidateId: String,
    val title: String,
    val owner: String? = null,
    val deadline: String? = null,
    val deadlineText: String? = null,
    val deadlinePrecision: String? = null,
    val windowStart: String? = null,
    val windowEnd: String? = null,
    val location: String? = null,
    val materials: List<String> = emptyList(),
    val evidence: Map<String, String> = emptyMap(),
    val needsConfirmation: List<String> = emptyList(),
    val action: String = "create",
)

@Serializable
data class SessionRequest(val clientId: String = "android")

@Serializable
data class SessionResponse(
    val token: String,
    val expiresAt: String? = null,
    val expiresIn: Int = 0,
)

@Serializable
data class ApiErrorEnvelope(
    val requestId: String? = null,
    val error: ApiErrorBody,
)

@Serializable
data class ApiErrorBody(
    val code: String,
    val message: String = "",
    val retryable: Boolean = false,
)

sealed interface ExtractionResult {
    data class Success(val response: ExtractionResponse, val provider: String? = null) : ExtractionResult
    data class Failure(
        val code: String,
        val message: String,
        val retryable: Boolean = false,
        val httpStatus: Int? = null,
    ) : ExtractionResult
}
