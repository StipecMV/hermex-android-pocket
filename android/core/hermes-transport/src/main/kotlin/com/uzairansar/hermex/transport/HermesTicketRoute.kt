package com.uzairansar.hermex.transport

/**
 * Where a host socket's single-use ticket is minted (iOS `HermesConnection.gatewayUpgrade`):
 * the plain `/api/auth/ws-ticket` for a shared or relayed socket, or the Webapp's
 * `/api/webapp/socket-ticket?socket=gateway&profile=` that binds the ticket to one Profile.
 */
sealed interface HermesTicketRoute {
    /** `POST /api/auth/ws-ticket` with `{}` (iOS `.ticket`). */
    data object WsTicket : HermesTicketRoute

    /** `POST /api/webapp/socket-ticket?socket=gateway&profile=<profile>` with no body (iOS `.profileTicket`). */
    data class WebappTicket(val profile: String) : HermesTicketRoute
}
