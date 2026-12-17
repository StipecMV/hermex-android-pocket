package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.data.repository.HermesRosterReply
import com.uzairansar.hermex.data.repository.HermesRosterResult
import com.uzairansar.hermex.data.repository.HermesSessionRoster
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesServerFrame
import com.uzairansar.hermex.transport.HermesTransportState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/**
 * [HermesSessionRoster] over the host's `/api/ws` gateway: one `subagent.roster {profile}` call
 * per Profile, the read iOS makes beside `session.active_list` (#1766). A fresh socket per read
 * is enough; a host that never becomes ready or refuses the method reports it rather than
 * leaving a stale Working row.
 */
class HermesSocketSessionRoster(
    private val openTransport: () -> ChatHostTransport,
    private val timeoutMillis: Long = READ_TIMEOUT_MILLIS,
) : HermesSessionRoster {

    override suspend fun read(profile: String): HermesRosterResult {
        val params = buildJsonObject { put("profile", profile) }
        return withTimeoutOrNull(timeoutMillis) {
            val transport = openTransport()
            try {
                val ready = CompletableDeferred<Boolean>()
                transport.open(
                    object : ChatHostTransport.Listener {
                        override fun onState(state: HermesTransportState) {
                            if (state is HermesTransportState.Ready) ready.complete(true)
                        }

                        override fun onFrame(frame: HermesServerFrame) = Unit

                        override fun onFailure(message: String) {
                            ready.complete(false)
                        }
                    },
                )
                val isReady = transport.state is HermesTransportState.Ready || ready.await()
                if (!isReady) return@withTimeoutOrNull HermesRosterResult.Failed

                val answer = CompletableDeferred<HermesServerFrame?>()
                val sent = transport.send(HermesMethod.SubagentRoster, params) { frame ->
                    when (frame) {
                        is HermesServerFrame.Response -> answer.complete(frame)
                        is HermesServerFrame.Failure -> answer.complete(frame)
                        is HermesServerFrame.Event -> Unit
                        is HermesServerFrame.ServerRequest -> Unit
                    }
                }
                if (sent == null) return@withTimeoutOrNull HermesRosterResult.Failed
                when (val frame = answer.await()) {
                    is HermesServerFrame.Response -> {
                        val result = frame.result as? JsonObject
                            ?: return@withTimeoutOrNull HermesRosterResult.Failed
                        HermesRosterResult.Ready(HermesRosterReply.workingSessionIds(result))
                    }
                    is HermesServerFrame.Failure -> {
                        val code = (frame.error["code"] as? JsonPrimitive)?.let {
                            it.intOrNull ?: it.contentOrNull?.trim()?.toIntOrNull()
                        }
                        if (code == -32601) HermesRosterResult.Unsupported else HermesRosterResult.Failed
                    }
                    else -> HermesRosterResult.Failed
                }
            } finally {
                transport.close(CLOSE_REASON)
            }
        } ?: HermesRosterResult.Failed
    }

    private companion object {
        const val CLOSE_REASON = "subagent roster read finished"

        /** A gateway that does not answer a read-only roster this soon is not usable. */
        const val READ_TIMEOUT_MILLIS = 10_000L
    }
}
