package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.transport.HermesHeartbeatPolicy
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesNetworkPath
import com.uzairansar.hermex.transport.HermesProbePolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * The socket's keep-alive (#158): one `gateway.ping` per interval while the host is talking, a
 * probe once it has been silent past the limit, and a probe the moment a handover publishes a
 * new network path instead of waiting out the heartbeat.
 *
 * The loop's clock, sleep and probe are all seams, so the test drives one iteration at a time
 * with a gate channel rather than waiting 15 real seconds.
 */
class ChatHostLivenessTest {

    private val transport = FakeChatHostTransport()
    private val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
    private val gate = Channel<Unit>(Channel.UNLIMITED)

    /** Probes the driver asked for; the transport's own counter covers the direct ones. */
    private var probesAsked = 0

    private val liveness = ChatHostLiveness(
        transport = transport,
        scope = scope,
        intervalMillis = HermesHeartbeatPolicy.INTERVAL_MILLIS,
        now = { System.currentTimeMillis() },
        sleep = { gate.receive() },
        probe = {
            probesAsked += 1
            transport.probeOutcome
        },
    )

    @After
    fun tearDown() {
        liveness.stop()
        scope.cancel()
    }

    /** One iteration of the loop: the sleep returns, the body runs, the loop sleeps again. */
    private fun oneBeat() {
        gate.trySend(Unit).getOrThrow()
    }

    @Test
    fun aTalkingHostGetsOnePingPerInterval() {
        transport.ready()
        liveness.start()

        oneBeat()

        assertEquals(1, liveness.pingsSent)
        assertEquals(0, liveness.probesStarted)
        assertEquals(listOf(HermesMethod.GatewayPing), transport.methods())
    }

    @Test
    fun aSilentHostIsProbedInsteadOfPinged() {
        transport.ready()
        transport.goSilentFor(HermesHeartbeatPolicy.SILENCE_LIMIT_MILLIS)
        liveness.start()

        oneBeat()

        assertEquals(0, liveness.pingsSent)
        assertEquals(1, liveness.probesStarted)
        assertEquals(1, probesAsked)
        assertEquals(emptyList<String>(), transport.methods())
    }

    @Test
    fun nothingIsSentBeforeTheHandshakeFinishes() {
        // The fake starts Disconnected; a ping there would be noise the host cannot read.
        liveness.start()

        oneBeat()

        assertEquals(0, liveness.pingsSent)
        assertEquals(0, liveness.probesStarted)
        assertEquals(emptyList<String>(), transport.methods())
    }

    @Test
    fun aHandoverProbesTheOpenSocketImmediately() {
        transport.ready()
        liveness.onNetworkPath(HermesNetworkPath(satisfied = true, interfaces = listOf("wifi")))
        assertEquals("the first path is the state we start in, not news", 0, liveness.probesStarted)

        liveness.onNetworkPath(HermesNetworkPath(satisfied = true, interfaces = listOf("cellular")))

        assertEquals(1, liveness.probesStarted)
        assertEquals(1, probesAsked)
    }

    @Test
    fun aRepeatedPathIsNotNews() {
        transport.ready()
        liveness.onNetworkPath(HermesNetworkPath(satisfied = true, interfaces = listOf("wifi")))
        liveness.onNetworkPath(HermesNetworkPath(satisfied = true, interfaces = listOf("wifi")))

        assertEquals(0, liveness.probesStarted)
    }

    @Test
    fun losingTheNetworkIsNews() {
        transport.ready()
        liveness.onNetworkPath(HermesNetworkPath(satisfied = true, interfaces = listOf("wifi")))

        liveness.onNetworkPath(HermesNetworkPath(satisfied = false))

        assertEquals(1, liveness.probesStarted)
    }

    /** A path that changes while the socket is still dialling must not start a probe. */
    @Test
    fun aHandoverDuringTheHandshakeIsIgnored() {
        liveness.onNetworkPath(HermesNetworkPath(satisfied = true, interfaces = listOf("wifi")))
        liveness.onNetworkPath(HermesNetworkPath(satisfied = true, interfaces = listOf("cellular")))

        assertEquals(0, liveness.probesStarted)
        assertFalse(HermesProbePolicy.mayProbe(transport.state))
    }
}
