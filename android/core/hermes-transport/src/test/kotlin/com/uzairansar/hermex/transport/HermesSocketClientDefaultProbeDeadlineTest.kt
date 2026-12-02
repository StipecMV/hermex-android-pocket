package com.uzairansar.hermex.transport

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The probe a network change starts with no explicit deadline (#1372): it must run on
 * `HermesProbePolicy.DEADLINE_MILLIS` itself, not on a caller's override. The constant test pins
 * the number; this one pins that `probe()` actually uses it.
 */
class HermesSocketClientDefaultProbeDeadlineTest {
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
        // from finishing the close handshake in its own teardown.
        sockets.forEach { runCatching { it.close() } }
        runCatching { server.close() }
    }

    private class Recorder : HermesSocketClient.Listener {
        val failures = CopyOnWriteArrayList<String>()
        val ready = CountDownLatch(1)
        val ping = CountDownLatch(1)

        override fun onState(state: HermesTransportState) {
            if (state is HermesTransportState.Ready) ready.countDown()
        }

        override fun onFrame(frame: HermesServerFrame) = Unit

        override fun onFailure(message: String) {
            failures += message
        }
    }

    /** The host handshakes, then stays silent: the ping is recorded and never answered. */
    private fun silentHost(ping: CountDownLatch): WebSocketListener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            webSocket.send(
                """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{"replay_epoch":"e-1"}}}""",
            )
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (text.contains("\"method\":\"gateway.ping\"")) ping.countDown()
        }
    }

    @Test
    fun aProbeWithoutADeadlineWaitsThePolicyEightSeconds() {
        val recorder = Recorder()
        server.enqueue(
            MockResponse.Builder().webSocketUpgrade(silentHost(recorder.ping)).build(),
        )
        val socket = HermesSocketClient(
            client,
            server.url("/api/ws").toString().replace("http://", "ws://"),
            listener = recorder,
        )
        sockets += socket
        socket.connect()
        assertTrue("gateway.ready never arrived", recorder.ready.await(5, TimeUnit.SECONDS))

        val startedAt = System.nanoTime()
        val outcome = socket.probe()
        val elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)

        assertTrue("the probe never wrote its ping", recorder.ping.await(1, TimeUnit.SECONDS))
        assertEquals("a silent socket must be lost at the default deadline", HermesProbeOutcome.LOST, outcome)
        assertTrue(
            "the default probe deadline is the policy's 8 s, waited $elapsedMillis ms",
            elapsedMillis >= 7_500,
        )
        assertTrue(
            "the probe must not outlive the 8 s deadline by much, waited $elapsedMillis ms",
            elapsedMillis < 12_000,
        )
        assertEquals(HermesTransportState.Disconnected, socket.state)
        assertEquals("a lost socket must be reported once", 1, recorder.failures.size)
    }
}
