package com.uzairansar.hermex.core.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Socket

/** The loopback listener ported from iOS `HermesLoopbackListener` (#708). */
class LoopbackListenerTest {
    @Test
    fun itKeepsTheFirstMatchingCallbackAndBouncesEveryCallback() {
        val listener = HermesLoopbackListener(bounce = "hermexsignin://done", state = "state-1")
        val port = listener.start()
        try {
            val wrongState = request(port, "/callback?state=wrong&code=ignored")
            assertTrue(wrongState.startsWith("HTTP/1.1 302 Found"))
            assertNull(listener.code)

            val callback = request(port, "/callback?state=state-1&code=loopback-code")
            assertTrue(callback.startsWith("HTTP/1.1 302 Found"))
            assertTrue(callback.contains("Location: hermexsignin://done"))
            assertTrue(callback.contains("Cache-Control: no-store"))
            assertEquals("loopback-code", listener.code)

            request(port, "/callback?state=state-1&code=later-code")
            assertEquals("loopback-code", listener.code)

            val missingPath = request(port, "/other?state=state-1&code=ignored")
            assertTrue(missingPath.startsWith("HTTP/1.1 404 Not Found"))
        } finally {
            listener.stop()
        }
    }

    @Test
    fun theRequestLineTargetIsReadOnlyOnceItsLineEnds() {
        assertNull(HermesLoopbackListener.requestTarget("GET /callback?code=a".toByteArray()))
        assertEquals(
            "/callback?code=a",
            HermesLoopbackListener.requestTarget("GET /callback?code=a HTTP/1.1\r\nHost: 127.0.0.1\r\n".toByteArray()),
        )
        assertEquals("/", HermesLoopbackListener.requestTarget("GET\r\n".toByteArray()))
    }

    private fun request(port: Int, target: String): String {
        Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 2_000
            val output = socket.getOutputStream()
            output.write("GET $target HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n".toByteArray(Charsets.UTF_8))
            output.flush()
            return socket.getInputStream().readBytes().decodeToString()
        }
    }
}
