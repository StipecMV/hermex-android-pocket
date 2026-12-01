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
        server.close()
    }

    private class Recorder : HermesSocketClient.Listener {
        val states = CopyOnWriteArrayList<HermesTransportState>()
        val frames = CopyOnWriteArrayList<HermesServerFrame>()
        val failures = CopyOnWriteArrayList<String>()
        val ready = CountDownLatch(1)
        val firstRequest = AtomicReference<String>()
        val firstResult = CountDownLatch(1)

        override fun onState(state: HermesTransportState) {
            states += state
            if (state is HermesTransportState.Ready) ready.countDown()
        }

        val delta = CountDownLatch(1)

        override fun onFrame(frame: HermesServerFrame) {
            frames += frame
            if (frame is HermesServerFrame.Event && frame.type == "message.delta") delta.countDown()
        }

        override fun onFailure(message: String) {
            failures += message
        }
    }

    private fun enqueueHandshake(onText: (WebSocket, String) -> Unit = { _, _ -> }) {
        server.enqueue(
            MockResponse.Builder()
                .webSocketUpgrade(
                    object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            webSocket.send(
                                """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{"replay_epoch":"e-1","session_authority":true}}}""",
                            )
                        }

                        override fun onMessage(webSocket: WebSocket, text: String) {
                            onText(webSocket, text)
                        }
                    },
                )
                .build(),
        )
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
                webSocket.send("""{"jsonrpc":"2.0","id":1,"result":{"ok":true}}""")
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
}
