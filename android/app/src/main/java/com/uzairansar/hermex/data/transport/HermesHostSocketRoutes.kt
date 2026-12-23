package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.core.network.ApiError
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.data.repository.AuthRepository
import com.uzairansar.hermex.data.secure.ServerRegistry
import com.uzairansar.hermex.transport.HermesTicketRoute
import com.uzairansar.hermex.transport.HermesUpgrade
import kotlinx.coroutines.CoroutineScope
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Builds a Hermes host's `/api/ws` socket transports, exactly the routing iOS
 * `HermesConnection.gateway(profile:)` / `gatewayUpgrade(profile:)` does (#1907, #1931):
 *
 * - a Webapp binds a Profile ticket (`/api/webapp/socket-ticket`);
 * - a relayed host (`session_relay`) takes the plain `/api/auth/ws-ticket` plus
 *   `/api/ws?profile=<profile>`;
 * - an older dashboard without the Webapp ticket route falls back to the shared plain socket.
 *
 * Every attempt mints a fresh single-use ticket. The relay flag is read through
 * [AuthRepository.hostSocketRelays] on each attempt, so after a socket drop a host restart that
 * changed its socket shape is re-read from public `/api/status` before this attempt dials.
 */
class HermesHostSocketRoutes(
    private val registry: ServerRegistry,
    private val authRepository: AuthRepository,
    private val okHttpClient: OkHttpClient,
    private val scope: CoroutineScope,
) {
    /** One Profile's transport: binds the Profile the chat holds before the socket dials. */
    fun profileScoped(client: HermesApiClient, baseUrl: HttpUrl): ChatHostTransport =
        ProfileScopedChatHostTransport { profile -> transport(client, baseUrl, profile) }

    /**
     * The dashboard's host socket for [profile], or the shared one when null. A Webapp binds a
     * Profile ticket; a relayed host names the Profile in `/api/ws?profile=`.
     */
    fun transport(
        client: HermesApiClient,
        baseUrl: HttpUrl,
        profile: String? = null,
    ): ChatHostTransport {
        val server = registry.snapshot.value.servers
            .firstOrNull { it.id == ServerRegistry.normalizedId(baseUrl) }
        val isOpenDashboard = server?.openDashboard == true
        val relaysForDial = AtomicBoolean(server?.relaysSessions == true)
        return TicketMintingChatHostTransport(
            scope = scope,
            mintTicket = {
                val relays = authRepository.hostSocketRelays(client, baseUrl)
                relaysForDial.set(relays)
                val route = HermesUpgrade.ticketRoute(profile, relays)
                val response = try {
                    client.socketTicket(route)
                } catch (missing: ApiError.Http) {
                    // Android cannot tell a Webapp host from an older dashboard (iOS
                    // `servesWebapp`): a host without the Webapp's Profile-ticket route keeps
                    // its shared `/api/auth/ws-ticket` socket as before.
                    if (route is HermesTicketRoute.WebappTicket && (missing.statusCode == 404 || missing.statusCode == 405)) {
                        client.wsTicket()
                    } else {
                        throw missing
                    }
                }
                response.ticket?.takeIf { ticket -> ticket.isNotBlank() }
            },
            build = { ticket ->
                val relays = relaysForDial.get()
                HermesSocketHostTransport.forTicket(
                    baseUrl = baseUrl.toString(),
                    client = okHttpClient,
                    ticket = ticket,
                    profile = HermesUpgrade.relayedProfile(profile, relays),
                    readyDeadlineMillis = HermesUpgrade.readyDeadlineMillis(relays),
                )
            },
            mintPageToken = if (isOpenDashboard) {
                {
                    relaysForDial.set(authRepository.hostSocketRelays(client, baseUrl))
                    authRepository.gatewayPageToken(baseUrl)
                }
            } else {
                null
            },
            buildPageToken = if (isOpenDashboard) {
                { token ->
                    val relays = relaysForDial.get()
                    HermesSocketHostTransport.forPageToken(
                        baseUrl = baseUrl.toString(),
                        client = okHttpClient,
                        token = token,
                        profile = HermesUpgrade.relayedProfile(profile, relays),
                        readyDeadlineMillis = HermesUpgrade.readyDeadlineMillis(relays),
                    )
                }
            } else {
                null
            },
        )
    }
}
