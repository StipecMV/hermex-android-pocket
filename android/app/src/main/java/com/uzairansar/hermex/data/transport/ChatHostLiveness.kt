package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.transport.HermesHeartbeatPolicy
import com.uzairansar.hermex.transport.HermesNetworkPath
import com.uzairansar.hermex.transport.HermesProbeOutcome
import com.uzairansar.hermex.transport.HermesProbePolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Keeps an open host socket honest: the heartbeat, the silence deadline and the
 * network-change probe, with the policy left in `:core:hermes-transport` (iOS
 * `HermesGateway.startHeartbeat` + `receive(_:label:)` + `probe()`).
 *
 * iOS writes `gateway.ping` every 15 s (`heartbeatInterval`) because the host sends no JSON
 * heartbeat of its own, and reads every frame with a 45 s watchdog that closes a quiet socket.
 * Both halves are the same loop here:
 *
 *  - a socket that heard anything within [HermesHeartbeatPolicy.SILENCE_LIMIT_MILLIS] gets one
 *    `gateway.ping`, which is enough traffic to keep it;
 *  - a socket that heard nothing for that long gets one **probe** — the same frame, but with the
 *    probe's 8 s deadline — and a probe that finds nothing closes the socket as lost, so
 *    [HostChatSession] reconnects from a fresh socket instead of waiting out the silence;
 *  - a network-path change that [HermesNetworkPath.publishesChangeFrom] calls news (a Wi-Fi ↔
 *    cellular handover) probes immediately instead of waiting for the next interval, which is
 *    iOS #1372.
 *
 * Nothing is sent while the socket is closed or still handshaking ([HermesProbePolicy.mayProbe]),
 * and a failed ping is not a failure of its own: the next silence check decides.
 *
 * [now], [sleep] and [probe] are seams, so the loop can be driven by a test clock instead of
 * real time.
 */
class ChatHostLiveness(
    private val transport: ChatHostTransport,
    private val scope: CoroutineScope,
    private val intervalMillis: Long = HermesHeartbeatPolicy.INTERVAL_MILLIS,
    private val now: () -> Long = System::currentTimeMillis,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
    private val probe: suspend (Long) -> HermesProbeOutcome = { deadline ->
        withContext(Dispatchers.IO) { transport.probe(deadline) }
    },
) {
    private val lock = Any()
    private var job: Job? = null
    private var lastPath: HermesNetworkPath? = null

    /** Heartbeats this driver wrote; a test asserts the loop ran instead of waiting. */
    var pingsSent: Int = 0
        private set

    /** Probes this driver started (a silent socket or a network-path change). */
    var probesStarted: Int = 0
        private set

    /** Starts the loop; a second call while it runs does nothing. */
    fun start() {
        synchronized(lock) {
            if (job?.isActive == true) return
            job = scope.launch { run() }
        }
    }

    fun stop() {
        val running = synchronized(lock) { job.also { job = null } }
        running?.cancel()
    }

    /**
     * One network-path update: a satisfied path new to us, a flip, or a carrier change while
     * satisfied probes the socket now. Repeats of the same path are ignored, so the platform's
     * chatty callback does not turn into a stream of pings.
     */
    fun onNetworkPath(path: HermesNetworkPath) {
        val previous = synchronized(lock) {
            val before = lastPath
            lastPath = path
            before
        }
        if (!path.publishesChangeFrom(previous)) return
        if (!HermesProbePolicy.mayProbe(transport.state)) return
        synchronized(lock) { probesStarted += 1 }
        scope.launch { probe(HermesProbePolicy.DEADLINE_MILLIS) }
    }

    private suspend fun run() {
        while (scope.isActive) {
            sleep(intervalMillis)
            if (!HermesProbePolicy.mayProbe(transport.state)) continue
            if (HermesHeartbeatPolicy.isSilent(transport.lastFrameAtMillis, now())) {
                // Silent past the limit: the probe is the last word, and it closes a dead socket.
                synchronized(lock) { probesStarted += 1 }
                probe(HermesProbePolicy.DEADLINE_MILLIS)
            } else {
                synchronized(lock) { pingsSent += 1 }
                transport.ping()
            }
        }
    }
}
