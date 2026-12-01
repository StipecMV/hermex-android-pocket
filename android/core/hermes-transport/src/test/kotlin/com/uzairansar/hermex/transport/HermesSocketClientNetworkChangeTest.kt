package com.uzairansar.hermex.transport

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * A network change as the transport sees it (#1372): one probe, never a second dial, and a
 * joined change sharing the probe that is already in flight.
 *
 * iOS calls a handshaked socket "attached"; on Android only `HermesTransportState.Ready` is
 * reachable until F4 wires `ConnectivityManager` into the app, and `HermesProbePolicy` already
 * accepts both (`HermesProbePolicyTest`). The socket is driven through a local fake host
 * (`MockWebServer`) with explicit deadlines, so nothing here touches a real network.
 */
class HermesSocketClientNetworkChangeTest {
    private lateinit var server: MockWebServer
    private val client = OkHttpClient.Builder().readTimeout(0, TimeUnit.MILLISECONDS).build()
    private val sockets = CopyOnWriteArrayList<HermesSocketClient>()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        // Close our sockets before the server: a client left open keeps MockWebServer's peer
        // from finishing the close handshake (5 s queue-idle race in its teardown).
        sockets.forEach { runCatching { it.close() } }
        runCatching { server.close() }
    }

    private class Recorder : HermesSocketClient.Listener {
        val states = CopyOnWriteArrayList<HermesTransportState>()
        val failures = CopyOnWriteArrayList<String>()
        val opened = CountDownLatch(1)
        val ready = CountDownLatch(1)

        override fun onState(state: HermesTransportState) {
            states += state
            if (state is HermesTransportState.Ready) ready.countDown()
        }

        override fun onFrame(frame: HermesServerFrame) {
            if (frame is HermesServerFrame.Event && frame.type == "socket.open") opened.countDown()
        }

        override fun onFailure(message: String) {
            failures += message
        }
    }

    private companion object {
        const val READY_FRAME =
            """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{"replay_epoch":"e-1"}}}"""
        const val PROBE_ANSWER = """{"jsonrpc":"2.0","id":"probe","result":{}}"""
        const val PING_MARKER = "\"method\":\"gateway.ping\""
    }

    private fun socketUrl(): String = server.url("/api/ws").toString().replace("http://", "ws://")

    /** One fake host connection: sends `gateway.ready` on open, then reports client frames. */
    private fun enqueueHost(onText: (WebSocket, String) -> Unit) {
        server.enqueue(
            MockResponse.Builder()
                .webSocketUpgrade(
                    object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            webSocket.send(READY_FRAME)
                        }

                        override fun onMessage(webSocket: WebSocket, text: String) = onText(webSocket, text)
                    },
                )
                .build(),
        )
    }

    private fun readySocket(
        recorder: Recorder,
        onText: (WebSocket, String) -> Unit,
    ): HermesSocketClient {
        enqueueHost(onText)
        val socket = HermesSocketClient(client, socketUrl(), listener = recorder)
        sockets += socket
        socket.connect()
        assertTrue("gateway.ready never arrived", recorder.ready.await(5, TimeUnit.SECONDS))
        return socket
    }

    /** Runs [block] off the test thread; probe blocks its caller by design. */
    private fun probeAsync(socket: HermesSocketClient, deadlineMillis: Long): Pair<Thread, AtomicReference<HermesProbeOutcome?>> {
        val outcome = AtomicReference<HermesProbeOutcome?>(null)
        val thread = Thread({ outcome.set(socket.probe(deadlineMillis)) }, "probe-caller").apply { isDaemon = true }
        thread.start()
        return thread to outcome
    }

    @Test
    fun aNetworkChangeOnALiveSocketWritesExactlyOneProbeWithinTheDeadline() {
        val outbound = CopyOnWriteArrayList<String>()
        val recorder = Recorder()
        val socket = readySocket(recorder) { webSocket, text ->
            outbound += text
            if (text.contains(PING_MARKER)) webSocket.send(PROBE_ANSWER)
        }

        val startedAt = System.nanoTime()
        val outcome = socket.probe(deadlineMillis = 2_000)
        val elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)

        assertEquals(HermesProbeOutcome.ALIVE, outcome)
        val pings = outbound.filter { it.contains(PING_MARKER) }
        assertEquals("a network change must write one probe, not a stream of them", 1, pings.size)
        assertEquals("the probe frame is the literal-id ping, not a numbered call", HermesProbePolicy.probeFrame(), pings.single())
        assertTrue("an answered probe must not outlive its deadline ($elapsedMillis ms)", elapsedMillis < 2_000)
        assertEquals("one network change must not dial a second socket", 1, server.requestCount)
        assertTrue(socket.state is HermesTransportState.Ready)
        assertTrue("a live socket must not report a failure", recorder.failures.isEmpty())
    }

    @Test
    fun aNetworkChangeWhileIdleDialsNothing() {
        val recorder = Recorder()
        val socket = HermesSocketClient(client, socketUrl(), listener = recorder)

        assertEquals(HermesProbeOutcome.NOT_OPEN, socket.probe(deadlineMillis = 50))
        assertEquals("an idle transport must not dial on a network change", 0, server.requestCount)
        assertTrue("an idle probe must not change state", recorder.states.isEmpty())
        assertTrue(recorder.failures.isEmpty())

        // Closed is idle too: the probe must not reopen the socket it lost.
        enqueueHost { _, _ -> }
        socket.connect()
        assertTrue("socket never opened", recorder.opened.await(5, TimeUnit.SECONDS))
        socket.close()
        assertEquals(HermesProbeOutcome.NOT_OPEN, socket.probe(deadlineMillis = 50))
        assertEquals("a closed transport must not redial on a network change", 1, server.requestCount)
    }

    @Test
    fun aSecondNetworkChangeJoinsTheProbeInFlightAndTheNextStartsFresh() {
        val pings = AtomicInteger(0)
        val pingSeen = CountDownLatch(1)
        val answerNow = AtomicBoolean(false)
        val peer = AtomicReference<WebSocket>()
        val recorder = Recorder()
        val socket = readySocket(recorder) { webSocket, text ->
            if (!text.contains(PING_MARKER)) return@readySocket
            pings.incrementAndGet()
            peer.set(webSocket)
            if (answerNow.get()) {
                webSocket.send(PROBE_ANSWER)
            } else {
                pingSeen.countDown()
            }
        }

        val (owner, ownerOutcome) = probeAsync(socket, 2_000)
        assertTrue("the probe never wrote its ping", pingSeen.await(5, TimeUnit.SECONDS))
        val (joiner, joinerOutcome) = probeAsync(socket, 2_000)
        // Give the joiner time to reach the in-flight probe before the answer arrives.
        Thread.sleep(100)

        answerNow.set(true)
        peer.get().send(PROBE_ANSWER)
        owner.join(5_000)
        joiner.join(5_000)

        assertEquals(HermesProbeOutcome.ALIVE, ownerOutcome.get())
        assertEquals("a second change must share the in-flight probe's answer", HermesProbeOutcome.ALIVE, joinerOutcome.get())
        assertEquals("two changes during one probe must write one ping", 1, pings.get())
        assertTrue(recorder.failures.isEmpty())

        // The in-flight slot is clear afterwards: the next change probes on its own.
        val (next, nextOutcome) = probeAsync(socket, 2_000)
        next.join(3_000)
        assertNotNull("a probe after the shared one must settle, not block", nextOutcome.get())
        assertEquals(HermesProbeOutcome.ALIVE, nextOutcome.get())
        assertEquals("the next change must write its own ping", 2, pings.get())
    }

    @Test
    fun aJoinedProbeSettlesBothCallersAsLostWhenTheSocketIsSilent() {
        val pings = AtomicInteger(0)
        val pingSeen = CountDownLatch(1)
        val recorder = Recorder()
        val socket = readySocket(recorder) { _, text ->
            if (text.contains(PING_MARKER)) {
                pings.incrementAndGet()
                pingSeen.countDown()
            }
        }

        val startedAt = System.nanoTime()
        val (owner, ownerOutcome) = probeAsync(socket, 300)
        assertTrue("the probe never wrote its ping", pingSeen.await(5, TimeUnit.SECONDS))
        val (joiner, joinerOutcome) = probeAsync(socket, 5_000)
        Thread.sleep(100)
        owner.join(5_000)
        joiner.join(5_000)
        val elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)

        assertEquals("a silent socket must be reported lost", HermesProbeOutcome.LOST, ownerOutcome.get())
        assertEquals("a change that joined the lost probe must be told the same", HermesProbeOutcome.LOST, joinerOutcome.get())
        assertEquals("the owner's deadline is the one that runs", 1, pings.get())
        assertTrue("the probe must wait its deadline ($elapsedMillis ms)", elapsedMillis >= 250)
        assertTrue("the probe must not wait far past its deadline ($elapsedMillis ms)", elapsedMillis < 5_000)
        assertEquals(HermesTransportState.Disconnected, socket.state)
        assertEquals("a lost socket must be reported exactly once", 1, recorder.failures.size)
        assertEquals(
            "a change after the socket was lost must not probe again",
            HermesProbeOutcome.NOT_OPEN,
            socket.probe(deadlineMillis = 50),
        )
        assertEquals(1, pings.get())
    }
}
