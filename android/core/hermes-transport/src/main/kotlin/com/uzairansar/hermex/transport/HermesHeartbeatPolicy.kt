package com.uzairansar.hermex.transport

/**
 * How often the socket proves it is alive.
 *
 * iOS defaults `heartbeatInterval` to 15 s and sends `gateway.ping`; a host that answers
 * nothing for long enough is treated as gone, which is what keeps a half-open socket from
 * swallowing a turn.
 */
object HermesHeartbeatPolicy {
    const val INTERVAL_MILLIS = 15_000L

    /** Three missed intervals is the point where the transport reconnects. */
    const val SILENCE_LIMIT_MILLIS = INTERVAL_MILLIS * 3

    fun isSilent(lastActivityMillis: Long, nowMillis: Long): Boolean =
        nowMillis - lastActivityMillis >= SILENCE_LIMIT_MILLIS

    fun shouldPing(lastPingMillis: Long, nowMillis: Long): Boolean =
        nowMillis - lastPingMillis >= INTERVAL_MILLIS
}
