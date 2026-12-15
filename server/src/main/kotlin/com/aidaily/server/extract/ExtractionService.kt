package com.aidaily.server.extract

import com.aidaily.server.http.ApiException
import com.aidaily.server.http.ErrorCodes
import com.aidaily.server.http.ValidatedExtractRequest
import com.aidaily.server.idempotency.IdempotencyStore
import com.aidaily.server.model.ExtractResponse
import com.aidaily.server.ratelimit.RateLimiter
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException

/**
 * Orchestrates idempotency, rate limiting, provider invocation, output validation and error
 * mapping. Order of operations for a new request:
 *
 *   validate (route) -> idempotency claim -> rate limit -> provider -> validate output -> cache 200
 *
 * Replays bypass the rate limiter and the provider, so a retried request never triggers a second
 * model call. Failures release the idempotency key; only successful responses are cached.
 */
class ExtractionService(
    private val provider: ExtractionProvider,
    private val idempotencyStore: IdempotencyStore,
    private val rateLimiter: RateLimiter,
    private val validator: ModelOutputValidator,
) {
    /** Log-safe provider identifier ("rules" or "openai"). */
    val providerName: String get() = provider.name

    suspend fun extract(validated: ValidatedExtractRequest, rateLimitKey: String): ExtractResponse {
        val request = validated.toApiRequest()
        val fingerprint = validated.fingerprint()
        val requestId = validated.requestId

        return when (val claim = idempotencyStore.claim(requestId, fingerprint)) {
            is IdempotencyStore.Claim.Replay -> claim.response
            is IdempotencyStore.Claim.Conflict -> throw conflict(requestId)
            is IdempotencyStore.Claim.Wait -> claim.deferred.await()
            is IdempotencyStore.Claim.Execute -> executeNew(request, fingerprint, rateLimitKey, claim.deferred)
        }
    }

    private suspend fun executeNew(
        request: com.aidaily.server.model.ExtractRequest,
        fingerprint: String,
        rateLimitKey: String,
        deferred: kotlinx.coroutines.CompletableDeferred<ExtractResponse>,
    ): ExtractResponse {
        val requestId = request.requestId

        val decision = rateLimiter.acquire(rateLimitKey)
        if (!decision.allowed) {
            val error = ApiException(
                status = HttpStatusCode.TooManyRequests,
                code = ErrorCodes.RATE_LIMITED,
                message = "请求过于频繁，请稍后再试",
                retryable = true,
                headers = mapOf("Retry-After" to decision.retryAfterSeconds.toString()),
            )
            idempotencyStore.fail(requestId, fingerprint, error)
            throw error
        }

        try {
            val rawCandidates = provider.extract(request)
            val candidates = validator.validate(request, rawCandidates)
            val response = ExtractResponse(
                requestId = requestId,
                schemaVersion = 1,
                candidates = candidates,
            )
            idempotencyStore.complete(requestId, fingerprint, response)
            return response
        } catch (e: CancellationException) {
            idempotencyStore.fail(requestId, fingerprint, null)
            throw e
        } catch (e: Throwable) {
            val mapped = mapError(e)
            idempotencyStore.fail(requestId, fingerprint, mapped)
            throw mapped
        }
    }

    private fun mapError(error: Throwable): ApiException = when (error) {
        is ApiException -> error
        is ProviderTimeoutException -> ApiException(
            status = HttpStatusCode.GatewayTimeout,
            code = ErrorCodes.MODEL_TIMEOUT,
            message = "模型响应超时，请稍后重试或手动整理",
            retryable = true,
        )
        is ProviderUnavailableException -> ApiException(
            status = HttpStatusCode.BadGateway,
            code = ErrorCodes.MODEL_UNAVAILABLE,
            message = "模型服务暂时不可用，请稍后重试或手动整理",
            retryable = true,
        )
        is ProviderInvalidOutputException -> invalidModelOutput()
        is InvalidModelOutputException -> if (provider.isRemoteModel) {
            invalidModelOutput()
        } else {
            ApiException(
                status = HttpStatusCode.InternalServerError,
                code = ErrorCodes.INTERNAL_ERROR,
                message = "服务内部错误，请稍后重试",
                retryable = true,
            )
        }
        else -> ApiException(
            status = HttpStatusCode.InternalServerError,
            code = ErrorCodes.INTERNAL_ERROR,
            message = "服务内部错误，请稍后重试",
            retryable = true,
        )
    }

    private fun invalidModelOutput(): ApiException = ApiException(
        status = HttpStatusCode.UnprocessableEntity,
        code = ErrorCodes.INVALID_MODEL_OUTPUT,
        message = "模型返回内容不符合约定，请重试或手动整理",
        retryable = false,
    )

    private fun conflict(requestId: String): ApiException = ApiException(
        status = HttpStatusCode.Conflict,
        code = ErrorCodes.REQUEST_ID_CONFLICT,
        message = "requestId 已用于不同的请求内容，请更换 requestId 后重试",
        retryable = false,
    )
}
