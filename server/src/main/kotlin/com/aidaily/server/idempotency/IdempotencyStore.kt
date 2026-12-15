package com.aidaily.server.idempotency

import com.aidaily.server.http.ApiException
import com.aidaily.server.http.ErrorCodes
import com.aidaily.server.model.ExtractResponse
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import java.time.Clock

/**
 * In-memory idempotency window keyed by `requestId`.
 *
 * - The same requestId with the same canonical request fingerprint replays the first 200 response
 *   (or waits for the in-flight call, so concurrent retries do not trigger a second model call).
 * - The same requestId with a different fingerprint is a conflict.
 * - Only successful responses are cached. Failed attempts release the key so the client can retry.
 * - Completed entries expire after [ttlMillis]. In-flight entries never expire mid-call.
 *
 * The store is process-local. A restart clears it; multi-replica deployments would need a shared
 * store (documented limitation).
 */
class IdempotencyStore(
    private val ttlMillis: Long,
    private val clock: Clock,
    private val maxEntries: Int = 10_000,
) {
    init {
        require(ttlMillis >= 1) { "idempotency TTL must be >= 1 ms" }
        require(maxEntries >= 1) { "maxEntries must be >= 1" }
    }

    sealed interface Claim {
        data class Replay(val response: ExtractResponse) : Claim
        data object Conflict : Claim
        data class Wait(val requestId: String, val deferred: CompletableDeferred<ExtractResponse>) : Claim
        data class Execute(
            val requestId: String,
            val fingerprint: String,
            val deferred: CompletableDeferred<ExtractResponse>,
        ) : Claim
    }

    private class Entry(val fingerprint: String) {
        val deferred = CompletableDeferred<ExtractResponse>()
        var response: ExtractResponse? = null
        var expiresAtMillis: Long = Long.MAX_VALUE
    }

    private val entries = HashMap<String, Entry>()
    private val lock = Any()

    fun claim(requestId: String, fingerprint: String): Claim {
        synchronized(lock) {
            val now = clock.millis()
            val existing = entries[requestId]
            if (existing != null && existing.response != null && now >= existing.expiresAtMillis) {
                entries.remove(requestId)
            }
            val current = entries[requestId]
            if (current != null) {
                return when {
                    current.fingerprint != fingerprint -> Claim.Conflict
                    current.response != null -> Claim.Replay(current.response!!)
                    else -> Claim.Wait(requestId, current.deferred)
                }
            }

            if (entries.size >= maxEntries) evictOne(now)
            val entry = Entry(fingerprint)
            entries[requestId] = entry
            return Claim.Execute(requestId, fingerprint, entry.deferred)
        }
    }

    /** Caches the successful response until TTL after completion and wakes in-flight waiters. */
    fun complete(requestId: String, fingerprint: String, response: ExtractResponse) {
        synchronized(lock) {
            val entry = entries[requestId] ?: return
            if (entry.fingerprint != fingerprint || entry.response != null) return
            entry.response = response
            entry.expiresAtMillis = clock.millis() + ttlMillis
            entry.deferred.complete(response)
        }
    }

    /**
     * Releases an unsuccessful attempt. Waiters receive [waiterError] (or a retryable internal
     * error when null, e.g. after caller cancellation) and the key becomes available for retry.
     */
    fun fail(requestId: String, fingerprint: String, waiterError: Throwable?) {
        synchronized(lock) {
            val entry = entries[requestId] ?: return
            if (entry.fingerprint != fingerprint || entry.response != null) return
            entries.remove(requestId)
            val error = waiterError ?: ApiException(
                status = HttpStatusCode.InternalServerError,
                code = ErrorCodes.INTERNAL_ERROR,
                message = "请求处理被中断，请重试",
                retryable = true,
            )
            entry.deferred.completeExceptionally(error)
        }
    }

    fun size(): Int = synchronized(lock) { entries.size }

    private fun evictOne(now: Long) {
        entries.entries.removeIf { it.value.response != null && now >= it.value.expiresAtMillis }
        if (entries.size < maxEntries) return
        // Prefer evicting the completed entry closest to expiry; never evict in-flight entries.
        val victim = entries.entries
            .filter { it.value.response != null }
            .minByOrNull { it.value.expiresAtMillis }
            ?.key
        if (victim != null) entries.remove(victim)
    }
}
