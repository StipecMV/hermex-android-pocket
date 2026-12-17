package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.data.repository.HermesChangeFeed
import com.uzairansar.hermex.transport.HermesServerFrame
import com.uzairansar.hermex.transport.HermesTransportState
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeoutOrNull

/**
 * [HermesChangeFeed] over the host's `/api/ws` gateway (#1885, iOS `HermesChangeFeed.swift`).
 *
 * One socket is held for the collection's lifetime; events named in [changes] are coalesced
 * across [quietMillis], and the flow completes when the socket drops or collection is
 * cancelled. A replaced connection or another server is a different feed, so its events can
 * never reach this collector.
 */
class HermesSocketChangeFeed(
    private val openTransport: () -> ChatHostTransport,
    private val quietMillis: Long = 1_000L,
) : HermesChangeFeed {

    override fun changes(events: Set<String>): Flow<String> = flow {
        if (events.isEmpty()) return@flow
        val transport = openTransport()
        val incoming = Channel<String>(Channel.UNLIMITED)
        val announced = java.util.concurrent.atomic.AtomicBoolean(false)
        fun announceAll() {
            if (!announced.compareAndSet(false, true)) return
            events.forEach { incoming.trySend(it) }
        }
        transport.open(
            object : ChatHostTransport.Listener {
                override fun onState(state: HermesTransportState) {
                    if (state is HermesTransportState.Ready) announceAll()
                }

                override fun onFrame(frame: HermesServerFrame) {
                    if (frame is HermesServerFrame.Event && frame.type in events) {
                        incoming.trySend(frame.type)
                    }
                }

                override fun onFailure(message: String) {
                    // iOS refreshes once when the feed cannot connect; the screen then
                    // falls back to its own reads and stops until it reappears.
                    announceAll()
                    incoming.close()
                }
            },
        )
        try {
            while (true) {
                val first = try {
                    incoming.receive()
                } catch (_: ClosedReceiveChannelException) {
                    return@flow
                }
                val batch = LinkedHashSet<String>()
                batch += first
                while (true) {
                    val next = try {
                        withTimeoutOrNull(quietMillis) { incoming.receive() }
                    } catch (_: ClosedReceiveChannelException) {
                        null
                    }
                    if (next == null) break
                    batch += next
                }
                batch.forEach { emit(it) }
            }
        } finally {
            transport.close(CLOSE_REASON)
        }
    }

    private companion object {
        const val CLOSE_REASON = "change feed closed"
    }
}
