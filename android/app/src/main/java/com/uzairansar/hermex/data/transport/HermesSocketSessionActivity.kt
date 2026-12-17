package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.data.repository.HermesActiveListReply
import com.uzairansar.hermex.data.repository.HermesSessionActivity
import com.uzairansar.hermex.data.repository.HermesSessionActivityResult
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesServerFrame
import com.uzairansar.hermex.transport.HermesTransportState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * [HermesSessionActivity] over the host's `/api/ws` gateway: one `session.active_list` call on a
 * fresh socket, the read iOS keeps polling while another chat covers the list (#1874).
 */
class HermesSocketSessionActivity(
    private val openTransport: () -> ChatHostTransport,
    private val timeoutMillis: Long = READ_TIMEOUT_MILLIS,
) : HermesSessionActivity {

    override suspend fun read(): HermesSessionActivityResult = withTimeoutOrNull(timeoutMillis) {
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
            if (!isReady) return@withTimeoutOrNull HermesSessionActivityResult.Failed

            val answer = CompletableDeferred<HermesServerFrame?>()
            val sent = transport.send(HermesMethod.SessionActiveList, JsonObject(emptyMap())) { frame ->
                when (frame) {
                    is HermesServerFrame.Response -> answer.complete(frame)
                    is HermesServerFrame.Failure -> answer.complete(frame)
                    is HermesServerFrame.Event -> Unit
                    is HermesServerFrame.ServerRequest -> Unit
                }
            }
            if (sent == null) return@withTimeoutOrNull HermesSessionActivityResult.Failed
            when (val frame = answer.await()) {
                is HermesServerFrame.Response -> {
                    val result = frame.result as? JsonObject
                        ?: return@withTimeoutOrNull HermesSessionActivityResult.Failed
                    val (states, waiting) = HermesActiveListReply.parse(result)
                    HermesSessionActivityResult.Ready(states, waiting)
                }

                is HermesServerFrame.Failure -> {
                    val code = (frame.error["code"] as? JsonPrimitive)?.let {
                        it.intOrNull ?: it.contentOrNull?.trim()?.toIntOrNull()
                    }
                    if (code == -32601) HermesSessionActivityResult.Unsupported else HermesSessionActivityResult.Failed
                }

                else -> HermesSessionActivityResult.Failed
            }
        } finally {
            transport.close(CLOSE_REASON)
        }
    } ?: HermesSessionActivityResult.Failed

    private companion object {
        const val CLOSE_REASON = "session activity read finished"
        const val READ_TIMEOUT_MILLIS = 10_000L
    }
}
