package com.uzairansar.hermex.transport

/**
 * Backoff for re-opening the host socket.
 *
 * The gateway closes the socket on purpose (background, profile switch) and by accident
 * (network), so the transport needs one deterministic rule it can test: double the delay,
 * cap it, give up after a bounded number of attempts and start over when the app returns
 * to the foreground.
 */
object HermesReconnectPolicy {
    const val BASE_DELAY_MILLIS = 500L
    const val MAX_DELAY_MILLIS = 30_000L
    const val MAX_ATTEMPTS = 8

    fun shouldRetry(attempt: Int, maxAttempts: Int = MAX_ATTEMPTS): Boolean = attempt in 1..maxAttempts

    fun delayMillis(
        attempt: Int,
        baseMillis: Long = BASE_DELAY_MILLIS,
        maxMillis: Long = MAX_DELAY_MILLIS,
    ): Long {
        if (attempt <= 1) return baseMillis
        var delay = baseMillis
        repeat(attempt - 1) {
            delay = if (delay >= maxMillis / 2) maxMillis else delay * 2
        }
        return delay.coerceAtMost(maxMillis)
    }

    /** A foreground return always starts a fresh budget. */
    fun attemptAfterForeground(): Int = 1
}
