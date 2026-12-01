package com.uzairansar.hermex.ui.chat

/**
 * `/api/reasoning` answers HTTP 400 without an active session (iOS 3225a890 / #319).
 *
 * Reasoning effort is a session setting, so a change with no session ID must fail
 * locally with the same wording the iOS client shows instead of reaching the server.
 */
object ReasoningSessionPolicy {
    const val MISSING_SESSION_MESSAGE = "The server did not provide a session ID."

    fun normalized(sessionId: String?): String? =
        sessionId?.trim()?.takeIf { it.isNotEmpty() }
}
