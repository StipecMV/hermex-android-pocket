package com.uzairansar.hermex.transport

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * What a probe of the open host socket found (iOS `HermesGateway.probe()`, #1372).
 *
 * A Wi-Fi ↔ cellular handover can leave a socket open but dead: the tunnel accepted the
 * connection, nothing will ever arrive on it, and the transport would sit on it until the
 * 45 s heartbeat silence limit. The probe gives the transport a fast, deliberate answer.
 */
enum class HermesProbeOutcome {
    /** A frame from this socket arrived within the deadline; it stays open. */
    ALIVE,

    /** No frame within the deadline; the socket was closed as lost and the listener was told. */
    LOST,

    /** No socket was open, or it had not finished its handshake: nothing was sent. */
    NOT_OPEN,
}

/**
 * The one frame a network-change probe writes and how long it waits.
 *
 * iOS `HermesGateway.Options.probeDeadline` is 8 s, one deadline for every route (slow
 * tunnels' false positives are recorded before any per-route policy), and the probe's id is
 * the literal string `"probe"` rather than a numbered call. That id is deliberate: the reply
 * is proof of life only, and it must never settle a screen's pending call. The deadline runs
 * beside the send, so a send that never returns still meets it.
 */
object HermesProbePolicy {
    /** iOS `probeDeadline`: a socket that says nothing for this long is lost. */
    const val DEADLINE_MILLIS = 8_000L

    /** The literal id the probe frame carries; a string, so it cannot collide with call ids. */
    const val PROBE_ID = "probe"

    /** True only for a socket that finished its handshake; probing a connecting one is noise. */
    fun mayProbe(state: HermesTransportState): Boolean = when (state) {
        is HermesTransportState.Ready, is HermesTransportState.Attached -> true
        HermesTransportState.Connecting, HermesTransportState.Disconnected -> false
    }

    /** `{"jsonrpc":"2.0","id":"probe","method":"gateway.ping","params":{}}`, as iOS sends it. */
    fun probeFrame(): String = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", PROBE_ID)
        put("method", HermesMethod.GatewayPing)
        put("params", JsonObject(emptyMap()))
    }.toString()
}
