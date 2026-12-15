package com.aidaily.server.ratelimit

import java.time.Clock

data class RateLimitDecision(
    val allowed: Boolean,
    val limit: Int,
    val remaining: Int,
    /** At least 1. Suitable for the Retry-After header when [allowed] is false. */
    val retryAfterSeconds: Long,
    /** Epoch second at which the current window ends (rounded up). */
    val resetAtEpochSeconds: Long,
)

fun interface RateLimiter {
    /** Consumes one unit for [key] if the quota allows it. */
    fun acquire(key: String): RateLimitDecision
}

/**
 * Small in-memory fixed-window limiter. Windows are aligned to epoch multiples of
 * [windowMillis]. The default deployed policy is 20 requests per 60 s window.
 *
 * The limiter is intentionally per-process: behind several replicas each instance keeps its own
 * counters. That is documented as a known limitation; the MVP runs one instance.
 */
class FixedWindowRateLimiter(
    private val limit: Int,
    private val windowMillis: Long,
    private val clock: Clock,
) : RateLimiter {
    init {
        require(limit >= 1) { "rate limit must be >= 1" }
        require(windowMillis >= 1) { "rate limit window must be >= 1 ms" }
    }

    private data class WindowState(val windowIndex: Long, var count: Int)

    private val states = HashMap<String, WindowState>()
    private val lock = Any()
    private var callsSinceCleanup = 0

    override fun acquire(key: String): RateLimitDecision {
        synchronized(lock) {
            val now = clock.millis()
            val index = Math.floorDiv(now, windowMillis)
            val windowEnd = Math.multiplyExact(index + 1, windowMillis)
            val retryAfterMillis = (windowEnd - now).coerceAtLeast(1L)
            val retryAfterSeconds = (retryAfterMillis + 999L) / 1_000L
            val resetAtEpochSeconds = (windowEnd + 999L) / 1_000L

            val existing = states[key]
            val state = if (existing == null || existing.windowIndex != index) {
                WindowState(index, 0).also { states[key] = it }
            } else {
                existing
            }

            if (state.count >= limit) {
                return RateLimitDecision(
                    allowed = false,
                    limit = limit,
                    remaining = 0,
                    retryAfterSeconds = retryAfterSeconds,
                    resetAtEpochSeconds = resetAtEpochSeconds,
                )
            }

            state.count += 1
            maybeCleanup(index)
            return RateLimitDecision(
                allowed = true,
                limit = limit,
                remaining = limit - state.count,
                retryAfterSeconds = retryAfterSeconds,
                resetAtEpochSeconds = resetAtEpochSeconds,
            )
        }
    }

    private fun maybeCleanup(currentIndex: Long) {
        callsSinceCleanup += 1
        if (callsSinceCleanup < CLEANUP_INTERVAL || states.size <= CLEANUP_THRESHOLD) return
        states.values.removeIf { it.windowIndex != currentIndex }
        callsSinceCleanup = 0
    }

    private companion object {
        const val CLEANUP_INTERVAL = 2_048
        const val CLEANUP_THRESHOLD = 4_096
    }
}
