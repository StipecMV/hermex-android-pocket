package com.uzairansar.hermex.data.screen

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The production socket against a real WebSocket upgrade: binary frames in, binary frames out,
 * and the host's close code kept for the session. OkHttp's upgrade is the one thing a scripted
 * socket can't prove.
 */
class OkHttpRfbSocketTest {
    @Test
    fun binaryFramesArriveAndACloseCodeEndsTheRead() = runBlocking {
        val opened = CompletableDeferred<WebSocket>()
        val received = CompletableDeferred<ByteArray>()
        val server = MockWebServer()
        server.enqueue(
            MockResponse.Builder()
                .webSocketUpgrade(
                    object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            opened.complete(webSocket)
                            webSocket.send("hello".encodeUtf8())
                        }

                        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                            received.complete(bytes.toByteArray())
                        }
                    },
                )
                .build(),
        )
        server.start()

        val socket = OkHttpRfbSocket(OkHttpClient(), server.url("/stream").toString())
        try {
            assertEquals("hello", withTimeout(TIMEOUT) { socket.receive() }.decodeToString())

            socket.send(byteArrayOf(1, 2, 3))
            assertArrayEquals(byteArrayOf(1, 2, 3), withTimeout(TIMEOUT) { received.await() })

            withTimeout(TIMEOUT) { opened.await() }.close(4401, null)
            val ended = runCatching { withTimeout(TIMEOUT) { socket.receive() } }.exceptionOrNull()

            assertTrue("ended with $ended", ended is RfbStreamEnd.Closed)
            assertEquals(4401, (ended as RfbStreamEnd.Closed).code)
        } finally {
            server.close()
        }
    }

    @Test
    fun aRefusedUpgradeIsNotACloseTheSessionWouldRetry() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse.Builder().code(403).build())
        server.start()

        val socket = OkHttpRfbSocket(OkHttpClient(), server.url("/stream").toString())
        try {
            val ended = runCatching { withTimeout(TIMEOUT) { socket.receive() } }.exceptionOrNull()

            assertTrue("ended with $ended", ended is java.io.IOException)
            assertTrue((ended as java.io.IOException).message?.contains("403") == true)
        } finally {
            server.close()
        }
    }

    private companion object {
        const val TIMEOUT = 5_000L
    }
}
