package com.uzairansar.hermex.transport

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Device-level smoke for `:core:hermes-transport` (#10).
 *
 * The module's 59 JVM tests already cover the handshake against `MockWebServer`, but always on a
 * desktop JVM. This test makes the same claim on an Android runtime: a real loopback WebSocket,
 * OkHttp's Android socket stack, and per-API WebSocket behaviour — then requires
 * [HermesTransportState.Ready] once `gateway.ready` arrives.
 *
 * It runs unconditionally in CI (the managed-device tasks pass no extra arguments). Locally it
 * can be skipped without touching the code:
 * `./gradlew :app:connectedDebugAndroidTest \
 *    -Pandroid.testInstrumentationRunnerArguments.skipTransportSmoke=true`
 */
@RunWith(AndroidJUnit4::class)
class HermesTransportSocketInstrumentedTest {
    private lateinit var server: MockWebServer
    private val client = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    @Before
    fun setUp() {
        assumeFalse(
            "transport smoke skipped by the skipTransportSmoke instrumentation argument",
            InstrumentationRegistry.getArguments().getString(SKIP_ARGUMENT) == "true",
        )
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        // The assumption above can fire before the server exists; JUnit still runs @After.
        if (::server.isInitialized) server.close()
    }

    @Test
    fun gatewayReadyDrivesTheTransportToReadyOnDevice() {
        server.enqueue(
            MockResponse.Builder()
                .webSocketUpgrade(
                    object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            webSocket.send(READY_FRAME)
                        }
                    },
                )
                .build(),
        )

        val recorder = Recorder()
        val socket = HermesSocketClient(
            client = client,
            url = server.url("/api/ws").toString().replace("http://", "ws://"),
            listener = recorder,
        )
        socket.connect()
        try {
            assertTrue(
                "gateway.ready never reached the device-side listener",
                recorder.ready.await(HANDSHAKE_TIMEOUT_SECONDS, TimeUnit.SECONDS),
            )
            assertEquals(
                HermesTransportState.Ready(replayEpoch = "e-smoke", canonicalSessions = true),
                socket.state,
            )
            assertNotNull(
                "a Ready transport must accept calls on device",
                socket.send(HermesMethod.GatewayPing),
            )
            assertTrue("unexpected socket failure: ${recorder.failures}", recorder.failures.isEmpty())
        } finally {
            socket.close()
        }
    }

    private class Recorder : HermesSocketClient.Listener {
        val states = CopyOnWriteArrayList<HermesTransportState>()
        val failures = CopyOnWriteArrayList<String>()
        val ready = CountDownLatch(1)

        override fun onState(state: HermesTransportState) {
            states += state
            if (state is HermesTransportState.Ready) ready.countDown()
        }

        override fun onFrame(frame: HermesServerFrame) = Unit

        override fun onFailure(message: String) {
            failures += message
        }
    }

    private companion object {
        const val SKIP_ARGUMENT = "skipTransportSmoke"
        const val HANDSHAKE_TIMEOUT_SECONDS = 10L

        /** Same shape the host sends on a real `gateway.ready`; see `HermesHandshake.ready`. */
        const val READY_FRAME =
            """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{"replay_epoch":"e-smoke","session_authority":true}}}"""
    }
}
