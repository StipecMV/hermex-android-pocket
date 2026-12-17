package com.uzairansar.hermex.core.network

/**
 * The Webapp refused a Profile's socket ticket with a 400 that is not the `Invalid Host header`
 * refusal (iOS `BotFailure.ticketRefused(detail)`, #1906). Hermes 1.0.0 answers `{}` on
 * `/api/webapp/socket-ticket` with `400 Batch ticket needs {sockets: [...]} or {socket, count}`;
 * the host's own words travel in [detail] and the chat shows them through the existing
 * "The server rejected the request: %@" copy.
 */
class HostSocketTicketRefused(val detail: String?) : Exception(
    detail?.takeIf { it.isNotBlank() }?.let { "The server rejected the request: $it" }
        ?: "The server rejected the request.",
) {
    /** True for the host-header refusal, which keeps the address advice instead of this failure. */
    val isInvalidHostHeader: Boolean get() = detail?.startsWith("Invalid Host header") == true
}
