package com.uzairansar.hermex.transport

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The network-change probe (#1372): one `gateway.ping`, any frame within the deadline keeps the
 * socket, silence closes it as lost and the listener is told once.
 */
class HermesSocketClientProbeTest {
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
        // A client socket left open keeps MockWebServer's peer from finishing its close
        // handshake; close it first, and tolerate the 5 s queue-idle race in teardown.
        sockets.forEach { it.close() }
        runCatching { server.close() }
    }

    private class Recorder : HermesSocketClient.Listener {
        val states = CopyOnWriteArrayList<HermesTransportState>()
        val failures = CopyOnWriteArrayList<String>()
        val ready = CountDownLatch(1)
        val opened = CountDownLatch(1)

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
    }

    /** Opens one socket; `onText` sees every client frame, `holdReady` delays the handshake. */
    private fun enqueueHandshake(
        holdReady: CountDownLatch? = null,
        onText: (WebSocket, String) -> Unit = { _, _ -> },
    ) {
        server.enqueue(
            MockResponse.Builder()
                .webSocketUpgrade(
                    object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            if (holdReady == null) {
                                webSocket.send(READY_FRAME)
                            } else {
                                Thread {
                                    holdReady.await(5, TimeUnit.SECONDS)
                                    webSocket.send(READY_FRAME)
                                }.apply { isDaemon = true }.start()
                            }
                        }

                        override fun onMessage(webSocket: WebSocket, text: String) = onText(webSocket, text)
                    },
                )
                .build(),
        )
    }

    private fun socketUrl(): String = server.url("/api/ws").toString().replace("http://", "ws://")

    private fun readySocket(recorder: Recorder, onText: (WebSocket, String) -> Unit = { _, _ -> }): HermesSocketClient {
        enqueueHandshake(onText = onText)
        val socket = HermesSocketClient(client, socketUrl(), listener = recorder)
        sockets += socket
        socket.connect()
        assertTrue("gateway.ready never arrived", recorder.ready.await(5, TimeUnit.SECONDS))
        return socket
    }

    @Test
    fun aProbeKeepsASocketThatAnswers() {
        val outbound = CopyOnWriteArrayList<String>()
        val recorder = Recorder()
        val socket = readySocket(recorder) { webSocket, text ->
            outbound += text
            if (text.contains("\"method\":\"gateway.ping\"")) {
                webSocket.send("""{"jsonrpc":"2.0","id":"probe","result":{}}""")
            }
        }

        assertEquals(HermesProbeOutcome.ALIVE, socket.probe(deadlineMillis = 2_000))
        // The socket announces client.capabilities right after gateway.ready on its own writer
        // thread, so the probe ping need not be the *last* frame on the wire; compare the pings.
        val pings = outbound.filter { it.contains("\"method\":\"gateway.ping\"") }
        assertEquals(1, pings.size)
        assertEquals(HermesProbePolicy.probeFrame(), pings.single())
        assertTrue(socket.state is HermesTransportState.Ready)
        assertTrue("a live socket must not report a failure", recorder.failures.isEmpty())
    }

    @Test
    fun anyFrameCountsAsProofOfLife() {
        val recorder = Recorder()
        val socket = readySocket(recorder) { webSocket, text ->
            if (text.contains("\"method\":\"gateway.ping\"")) {
                webSocket.send(
                    """{"jsonrpc":"2.0","method":"event","params":{"type":"message.delta","payload":{"text":"hi"}}}""",
                )
            }
        }

        assertEquals(HermesProbeOutcome.ALIVE, socket.probe(deadlineMillis = 2_000))
        assertTrue(recorder.failures.isEmpty())
    }

    @Test
    fun aSilentSocketIsLostAtTheDeadlineAndToldOnce() {
        val outbound = CopyOnWriteArrayList<String>()
        val recorder = Recorder()
        val socket = readySocket(recorder) { _, text -> outbound += text }

        assertEquals(HermesProbeOutcome.LOST, socket.probe(deadlineMillis = 200))

        assertEquals(HermesTransportState.Disconnected, socket.state)
        assertEquals(1, recorder.failures.size)
        assertEquals(1, outbound.count { it.contains("\"method\":\"gateway.ping\"") })
    }

    @Test
    fun concurrentProbesShareOnePingAndOneAnswer() {
        val pings = CountDownLatch(1)
        val pingCount = java.util.concurrent.atomic.AtomicInteger(0)
        val peer = AtomicReference<WebSocket>()
        val recorder = Recorder()
        val socket = readySocket(recorder) { webSocket, text ->
            if (text.contains("\"method\":\"gateway.ping\"")) {
                peer.set(webSocket)
                pingCount.incrementAndGet()
                pings.countDown()
            }
        }

        val first = AtomicReference<HermesProbeOutcome>()
        val thread = Thread { first.set(socket.probe(deadlineMillis = 2_000)) }
        thread.start()
        assertTrue("the probe never wrote its ping", pings.await(5, TimeUnit.SECONDS))

        // The second call lands while the first probe is still waiting for a frame.
        val second = AtomicReference<HermesProbeOutcome>()
        val joiner = Thread { second.set(socket.probe(deadlineMillis = 2_000)) }
        joiner.start()
        Thread.sleep(100)

        // One answer settles both callers.
        peer.get().send("""{"jsonrpc":"2.0","id":"probe","result":{}}""")
        thread.join(5_000)
        joiner.join(5_000)

        assertEquals(HermesProbeOutcome.ALIVE, first.get())
        assertEquals(HermesProbeOutcome.ALIVE, second.get())
        assertEquals("concurrent probes must write one ping", 1, pingCount.get())
        assertTrue("a live socket must not report a failure", recorder.failures.isEmpty())
    }

    @Test
    fun nothingIsProbedWhileNoSocketIsOpen() {
        val recorder = Recorder()
        val socket = HermesSocketClient(client, socketUrl(), listener = recorder)

        assertEquals(HermesProbeOutcome.NOT_OPEN, socket.probe(deadlineMillis = 50))
        assertTrue(recorder.failures.isEmpty())
    }

    @Test
    fun nothingIsProbedBeforeTheHandshakeCompletes() {
        val hold = CountDownLatch(1)
        val outbound = CopyOnWriteArrayList<String>()
        enqueueHandshake(holdReady = hold) { _, text -> outbound += text }
        val recorder = Recorder()
        val socket = HermesSocketClient(client, socketUrl(), listener = recorder)
        sockets += socket
        socket.connect()
        assertTrue("socket never opened", recorder.opened.await(5, TimeUnit.SECONDS))

        assertEquals(HermesProbeOutcome.NOT_OPEN, socket.probe(deadlineMillis = 50))
        assertFalse(outbound.any { it.contains("\"method\":\"gateway.ping\"") })

        hold.countDown()
        assertTrue("gateway.ready never arrived", recorder.ready.await(5, TimeUnit.SECONDS))
    }
}
