package com.uzairansar.hermex.ui.chat

/**
 * A refused steer must never end the run (iOS 74d220df / #906).
 *
 * Steer is the default Send While Responding action, so a mid-run send that the server
 * refuses used to be reported as an error while the message was silently dropped. The
 * message is queued for the next turn instead, and the notice says so.
 */
object SteerFallbackPolicy {
    const val DEFAULT_REASON = "The active response could not be steered."

    fun notice(reason: String?): String {
        val detail = reason?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_REASON
        return "$detail Queued for the next turn; the run keeps going."
    }
}
