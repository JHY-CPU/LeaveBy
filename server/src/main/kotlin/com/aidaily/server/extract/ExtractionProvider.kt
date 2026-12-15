package com.aidaily.server.extract

import com.aidaily.server.model.Candidate
import com.aidaily.server.model.ExtractRequest

/**
 * A source of candidate tasks. Implementations:
 *  - [RulesExtractionProvider]: deterministic offline extractor (default).
 *  - [OpenAiExtractionProvider]: OpenAI-compatible chat completions (optional, server-side key).
 *  - test doubles.
 *
 * Providers are untrusted with respect to structure: their output always passes through
 * [ModelOutputValidator] before it reaches a response.
 */
interface ExtractionProvider {
    /** Public, log-safe provider identifier: "rules" or "openai". Never contains secrets. */
    val name: String

    /** True for remote model providers; validation failures are then reported as INVALID_MODEL_OUTPUT. */
    val isRemoteModel: Boolean

    suspend fun extract(request: ExtractRequest): List<Candidate>

    /** Releases resources (e.g. the HTTP client). */
    fun close() {}
}

/** The model did not answer within the configured request budget. Maps to MODEL_TIMEOUT (504). */
class ProviderTimeoutException(cause: Throwable? = null) : RuntimeException("model request timed out", cause)

/** The model endpoint failed (5xx/429/transport/config/4xx). Maps to MODEL_UNAVAILABLE (502). */
class ProviderUnavailableException(cause: Throwable? = null) : RuntimeException("model endpoint unavailable", cause)

/** The model answered, but not with usable structured task JSON. Maps to INVALID_MODEL_OUTPUT (422). */
class ProviderInvalidOutputException(val reason: String, cause: Throwable? = null) :
    RuntimeException("invalid model output: $reason", cause)

/** Thrown by [ModelOutputValidator] when output is structurally valid JSON but violates the contract. */
class InvalidModelOutputException(val reason: String) : RuntimeException("invalid model output: $reason")
