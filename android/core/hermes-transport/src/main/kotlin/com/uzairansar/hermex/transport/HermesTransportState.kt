package com.uzairansar.hermex.transport

import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Connection lifecycle of the Hermes host socket, matching the iOS gateway's states.
 *
 * `Ready` is reached on `gateway.ready`, which is also where the replay epoch and the
 * canonical-session-authority flag arrive (iOS `HermesGateway.awaitReady`).
 */
sealed interface HermesTransportState {
    data object Disconnected : HermesTransportState
    data object Connecting : HermesTransportState
    data class Ready(val replayEpoch: String, val canonicalSessions: Boolean) : HermesTransportState
    data class Attached(val profile: String, val sessionId: String) : HermesTransportState
}

object HermesHandshake {
    /** Parses `gateway.ready`; null when the event is something else or lacks an epoch. */
    fun ready(event: HermesServerFrame.Event): HermesTransportState.Ready? {
        if (event.type != HermesMethod.GatewayReady) return null
        val epoch = event.payload["replay_epoch"]?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() }
            ?: return null
        val canonical = event.payload["session_authority"]?.jsonPrimitive?.booleanOrNull == true
        return HermesTransportState.Ready(replayEpoch = epoch, canonicalSessions = canonical)
    }
}
