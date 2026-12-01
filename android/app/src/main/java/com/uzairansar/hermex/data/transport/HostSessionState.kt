package com.uzairansar.hermex.data.transport

/**
 * What the chat's host session is doing, for whichever screen shows it.
 *
 * `Attached` carries the session the host actually reached: a canonical `session.resume` may
 * answer a newer compression tip than the one asked for (iOS `HermesCanonicalSubscriptions`
 * `didAnswer`), so the id here is the one a later detach must name.
 */
sealed interface HostSessionState {
    /** No session open: the flag is off, it was never opened, or it was closed. */
    data object Idle : HostSessionState

    /** The socket is opening or the resume is out; nothing may be sent yet. */
    data class Opening(val profile: String, val sessionId: String) : HostSessionState

    /** The host accepted the resume. */
    data class Attached(
        val profile: String,
        val sessionId: String,
        val canonical: Boolean,
    ) : HostSessionState

    /** The socket ended under the session; `retrying` says whether a reconnect is on its way. */
    data class Lost(val reason: String, val retrying: Boolean) : HostSessionState
}

/** The answer to one `open`: the host attached, or why it did not. */
sealed interface HostSessionOpenResult {
    data object Attached : HostSessionOpenResult

    data class Failed(val reason: String) : HostSessionOpenResult
}
