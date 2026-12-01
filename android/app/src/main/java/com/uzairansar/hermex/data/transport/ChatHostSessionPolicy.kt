package com.uzairansar.hermex.data.transport

/**
 * The switch that keeps the host socket out of every build that has not opted in.
 *
 * The SSE path is what the chat uses today, so the socket may only open from a repository
 * that was built with the flag on. Off is the default: nothing is opened, and
 * `ChatRepository.openHostSession` answers with [DISABLED_REASON] instead of guessing.
 */
object ChatHostSessionPolicy {
    /** Off until the chat screen consumes the socket's deltas (F4). */
    const val ENABLED_BY_DEFAULT = false

    const val DISABLED_REASON = "The host socket is not enabled for this server."

    /** Both the switch and a transport are needed; a missing one fails closed. */
    fun mayOpen(enabled: Boolean, transport: ChatHostTransport?): Boolean = enabled && transport != null
}
