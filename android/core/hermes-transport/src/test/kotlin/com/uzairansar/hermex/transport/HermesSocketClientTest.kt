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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class HermesSocketClientTest {
    private lateinit var server: MockWebServer
    private val client = OkHttpClient.Builder().readTimeout(0, TimeUnit.MILLISECONDS).build()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        // MockWebServer 5.4 waits 5 s for each connection's queue to idle and then throws.
        // A graceful WebSocket close is queued, not flushed, so on a loaded machine the peer's
        // read task can miss that window: a teardown artefact, not a test result.
        runCatching { server.close() }
    }

    private class Recorder : HermesSocketClient.Listener {
        val states = CopyOnWriteArrayList<HermesTransportState>()
        val frames = CopyOnWriteArrayList<HermesServerFrame>()
        val failures = CopyOnWriteArrayList<String>()
        val ready = CountDownLatch(1)
        val opened = CountDownLatch(1)
        val firstRequest = AtomicReference<String>()
        val firstResult = CountDownLatch(1)

        override fun onState(state: HermesTransportState) {
            states += state
            if (state is HermesTransportState.Ready) ready.countDown()
        }

        val delta = CountDownLatch(1)

        override fun onFrame(frame: HermesServerFrame) {
            frames += frame
            if (frame is HermesServerFrame.Event && frame.type == "socket.open") opened.countDown()
            if (frame is HermesServerFrame.Event && frame.type == "message.delta") delta.countDown()
        }

        override fun onFailure(message: String) {
            failures += message
        }
    }

    private companion object {
        const val READY_FRAME =
            """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{"replay_epoch":"e-1","session_authority":true}}}"""
    }

    /**
     * Enqueues the socket. `holdReady` lets a test keep the handshake unfinished, so the
     * pre-ready behaviour is exercised without racing the server. Returns the server's end.
     */
    private fun enqueueHandshake(
        holdReady: CountDownLatch? = null,
        onText: (WebSocket, String) -> Unit = { _, _ -> },
    ): AtomicReference<WebSocket> {
        val peer = AtomicReference<WebSocket>()
        server.enqueue(
            MockResponse.Builder()
                .webSocketUpgrade(
                    object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            peer.set(webSocket)
                            if (holdReady == null) {
                                webSocket.send(READY_FRAME)
                            } else {
                                Thread {
                                    holdReady.await(5, TimeUnit.SECONDS)
                                    webSocket.send(READY_FRAME)
                                }.apply { isDaemon = true }.start()
                            }
                        }

                        override fun onMessage(webSocket: WebSocket, text: String) {
                            onText(webSocket, text)
                        }
                    },
                )
                .build(),
        )
        return peer
    }

    private fun idOf(frame: String): String =
        Regex("\"id\":(\\d+)").find(frame)?.groupValues?.get(1)
            ?: throw AssertionError("no id in $frame")

    private fun awaitCapabilities(
        socket: HermesSocketClient,
        expected: HermesCapabilities,
        timeoutMillis: Long = 5_000,
    ): HermesCapabilities {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            if (socket.capabilities == expected) return expected
            Thread.sleep(20)
        }
        return socket.capabilities
    }

    private fun socketUrl(): String = server.url("/api/ws").toString().replace("http://", "ws://")

    @Test
    fun theReadyEventMakesTheTransportUsable() {
        enqueueHandshake()
        val recorder = Recorder()
        HermesSocketClient(client, socketUrl(), listener = recorder).connect()

        assertTrue("gateway.ready never arrived", recorder.ready.await(5, TimeUnit.SECONDS))
        assertEquals(
            HermesTransportState.Ready("e-1", canonicalSessions = true),
            recorder.states.last { it is HermesTransportState.Ready },
        )
    }

    @Test
    fun aResponseIsRoutedToItsCallerAndAnEventToTheListener() {
        val reply = CountDownLatch(1)
        enqueueHandshake { webSocket, text ->
            if (text.contains("\"method\":\"session.resume\"")) {
                webSocket.send("""{"jsonrpc":"2.0","id":${idOf(text)},"result":{"ok":true}}""")
                webSocket.send("""{"jsonrpc":"2.0","method":"event","params":{"type":"message.delta","payload":{"text":"hi"}}}""")
            }
        }
        val recorder = Recorder()
        val client = HermesSocketClient(client, socketUrl(), listener = recorder)
        client.connect()
        recorder.ready.await(5, TimeUnit.SECONDS)

        val result = AtomicReference<HermesServerFrame>()
        val id = client.send(HermesMethod.SessionResume, HermesCalls.sessionResume("work", "s-1")) {
            result.set(it)
            reply.countDown()
        }

        assertNotNull("send returned null — socket was not open", id)
        assertTrue("no response frame", reply.await(5, TimeUnit.SECONDS))
        assertTrue(result.get() is HermesServerFrame.Response)
        assertTrue("delta event never reached the listener", recorder.delta.await(5, TimeUnit.SECONDS))
    }

    @Test
    fun sendingOnAClosedTransportReportsNoId() {
        val recorder = Recorder()
        val client = HermesSocketClient(client, socketUrl(), listener = recorder)

        assertNull(client.send(HermesMethod.GatewayPing))
    }

    @Test
    fun aClosedSocketReturnsToDisconnected() {
        enqueueHandshake { webSocket, _ -> webSocket.close(1000, "bye") }
        val recorder = Recorder()
        val client = HermesSocketClient(client, socketUrl(), listener = recorder)
        client.connect()
        recorder.ready.await(5, TimeUnit.SECONDS)

        client.close()

        assertEquals(HermesTransportState.Disconnected, client.state)
    }

    @Test
    fun theCapabilityAnnouncementIsTheFirstFrameAfterReady() {
        val firstFrame = AtomicReference<String>()
        val announced = CountDownLatch(1)
        enqueueHandshake { _, text ->
            if (firstFrame.compareAndSet(null, text)) announced.countDown()
        }
        val recorder = Recorder()
        val socket = HermesSocketClient(client, socketUrl(), listener = recorder)
        socket.connect()

        assertTrue("gateway.ready never arrived", recorder.ready.await(5, TimeUnit.SECONDS))
        assertTrue("no outbound frame after the handshake", announced.await(5, TimeUnit.SECONDS))
        val frame = firstFrame.get()
        assertTrue("first outbound frame was $frame", frame.contains("\"method\":\"client.capabilities\""))
        assertTrue("the announcement must ask for server requests: $frame", frame.contains("\"server_requests\":true"))
    }

    @Test
    fun nothingIsSentBeforeTheHandshakeCompletes() {
        val hold = CountDownLatch(1)
        enqueueHandshake(holdReady = hold)
        val recorder = Recorder()
        val socket = HermesSocketClient(client, socketUrl(), listener = recorder)
        socket.connect()

        assertTrue("socket never opened", recorder.opened.await(5, TimeUnit.SECONDS))
        assertNull(
            "a call before gateway.ready must not be written",
            socket.send(HermesMethod.GatewayPing),
        )
        assertEquals(HermesCapabilities.Unknown, socket.capabilities)

        hold.countDown()
        assertTrue("gateway.ready never arrived", recorder.ready.await(5, TimeUnit.SECONDS))
        assertNotNull("a ready socket must accept calls", socket.send(HermesMethod.GatewayPing))
    }

    @Test
    fun aRefusedCapabilityAnnouncementLeavesTheSocketUsable() {
        val answered = CountDownLatch(1)
        enqueueHandshake { webSocket, text ->
            if (text.contains("\"method\":\"client.capabilities\"")) {
                webSocket.send(
                    """{"jsonrpc":"2.0","id":${idOf(text)},"error":{"code":-32601,"message":"method not found"}}""",
                )
                answered.countDown()
            } else if (text.contains("\"method\":\"session.resume\"")) {
                webSocket.send("""{"jsonrpc":"2.0","id":${idOf(text)},"result":{"ok":true}}""")
            }
        }
        val recorder = Recorder()
        val socket = HermesSocketClient(client, socketUrl(), listener = recorder)
        socket.connect()

        assertTrue("gateway.ready never arrived", recorder.ready.await(5, TimeUnit.SECONDS))
        assertTrue("the announcement was never refused", answered.await(5, TimeUnit.SECONDS))
        assertEquals(
            "an older host must read as Unsupported, not as a dead socket",
            HermesCapabilities.Unsupported,
            awaitCapabilities(socket, HermesCapabilities.Unsupported),
        )
        assertTrue(recorder.failures.isEmpty())
        assertTrue(socket.state is HermesTransportState.Ready)

        val replied = CountDownLatch(1)
        val id = socket.send(HermesMethod.SessionResume, HermesCalls.sessionResume("work", "s-1")) { replied.countDown() }
        assertNotNull("a refused capability must not block the chat calls", id)
        assertTrue("the chat call got no reply", replied.await(5, TimeUnit.SECONDS))
    }
}
