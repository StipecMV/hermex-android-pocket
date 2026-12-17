package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.transport.HermesCapabilities
import com.uzairansar.hermex.transport.HermesProbeOutcome
import com.uzairansar.hermex.transport.HermesServerFrame
import com.uzairansar.hermex.transport.HermesTransportState
import kotlinx.serialization.json.JsonObject

/**
 * A chat's host transport whose Profile is chosen when the session opens (iOS
 * `HermesConnection.gateway(profile:)`, #1907): a Webapp binds a Profile ticket and a relayed
 * host names the Profile in `/api/ws?profile=`, so one socket can never carry another
 * Profile's sessions on a launch-Profile socket.
 *
 * The transport for a Profile is built on the first [bind] (nothing dials until [open]); a
 * different Profile closes the old delegate and builds its own. Every other call forwards to
 * the bound delegate, so the socket's state, heartbeats and probes all speak to the Profile's
 * socket.
 */
class ProfileScopedChatHostTransport(
    private val transports: (String) -> ChatHostTransport,
) : ChatHostTransport {

    private val lock = Any()
    private var profile: String? = null
    private var delegate: ChatHostTransport? = null

    override fun bind(profile: String) {
        val previous: ChatHostTransport?
        synchronized(lock) {
            if (this.profile == profile) return
            previous = delegate
            this.profile = profile
            delegate = transports(profile)
        }
        previous?.close("profile changed")
    }

    private fun current(): ChatHostTransport? = synchronized(lock) { delegate }

    override val state: HermesTransportState
        get() = current()?.state ?: HermesTransportState.Disconnected

    override val capabilities: HermesCapabilities
        get() = current()?.capabilities ?: HermesCapabilities.Unknown

    override fun open(listener: ChatHostTransport.Listener) = current()?.open(listener) ?: Unit

    override fun send(
        method: String,
        params: JsonObject,
        onResponse: ((HermesServerFrame) -> Unit)?,
    ): Long? = current()?.send(method, params, onResponse)

    override fun ping(onResponse: ((HermesServerFrame) -> Unit)?): Long? =
        current()?.ping(onResponse)

    override fun respond(requestId: String, result: JsonObject): Boolean =
        current()?.respond(requestId, result) ?: false

    override fun probe(deadlineMillis: Long): HermesProbeOutcome =
        current()?.probe(deadlineMillis) ?: HermesProbeOutcome.NOT_OPEN

    override val lastFrameAtMillis: Long
        get() = current()?.lastFrameAtMillis ?: 0L

    override fun close(reason: String) {
        current()?.close(reason)
    }
}
