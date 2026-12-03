package com.uzairansar.hermex.data.transport

import kotlinx.serialization.json.JsonObject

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

/**
 * The `result` object of one `session.resume` reply, as the host sent it — the chat's only
 * live-state snapshot on the socket (iOS `HermesConversation`'s `lastResume`, which the turn
 * coordinator reads with `readSnapshot`).
 *
 * [sessionId] is the session **asked for**, not the one the host reached: a canonical reply may
 * resolve to a newer compression tip, and the chat that opened it is the one that must read the
 * snapshot. Everything else is left as JSON so each reader takes only the fields it understands.
 */
data class HostSessionSnapshot(val sessionId: String, val result: JsonObject)
