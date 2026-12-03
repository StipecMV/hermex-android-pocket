package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.move.MoveHostCalls
import com.uzairansar.hermex.move.MoveHostReply
import com.uzairansar.hermex.transport.HermesHostRequest
import com.uzairansar.hermex.transport.HermesServerFrame
import com.uzairansar.hermex.transport.HermesTransportState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * [MoveHostCalls] over a host socket that is opened on the first call and awaited until
 * `gateway.ready` before anything is sent.
 *
 * `session.workspace.move` is a socket RPC (#144), and a socket that is still minting its ticket
 * answers `null` from [ChatHostTransport.send] — which [HermesSocketMoveCalls] reports as
 * [MoveHostReply.Unsent], and the reconcile then settles as an unconfirmed write. Opening the
 * transport when the move screen starts and awaiting readiness once removes that race for the
 * whole pass: every folder write either goes out on a ready socket or reports Unsent honestly.
 *
 * A socket that fails to open, or is not ready within [readyTimeoutMillis], is Unsent too: nothing
 * was written, and the next pass tries again.
 */
class OpeningMoveHostCalls(
    private val transport: ChatHostTransport,
    private val readyTimeoutMillis: Long = 8_000,
) : MoveHostCalls {

    private val socketCalls = HermesSocketMoveCalls(transport)
    private val ready = CompletableDeferred<Unit>()
    private val openLock = Mutex()
    private var opened = false

    override suspend fun call(request: HermesHostRequest): MoveHostReply {
        if (!awaitReady()) return MoveHostReply.Unsent
        return socketCalls.call(request)
    }

    /** Closes the socket this object opened; callers do this when the move screen goes away. */
    fun close() {
        transport.close("move finished")
    }

    private suspend fun awaitReady(): Boolean {
        open()
        val settled = withTimeoutOrNull(readyTimeoutMillis) {
            runCatching { ready.await() }.isSuccess
        }
        return settled == true
    }

    private suspend fun open() = openLock.withLock {
        if (opened) return@withLock
        opened = true
        transport.open(object : ChatHostTransport.Listener {
            override fun onState(state: HermesTransportState) {
                when (state) {
                    is HermesTransportState.Ready, is HermesTransportState.Attached -> ready.complete(Unit)
                    else -> Unit
                }
            }

            override fun onFrame(frame: HermesServerFrame) = Unit

            override fun onFailure(message: String) {
                // Nothing can be sent on this socket: answer the wait now, as Unsent.
                ready.completeExceptionally(IllegalStateException(message))
            }
        })
    }
}
