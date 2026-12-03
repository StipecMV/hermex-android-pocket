package com.uzairansar.hermex.data.screen

import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration

/**
 * The RFB client's contract, ported from iOS `RFBClient.swift`: one decoder over one socket, a
 * frame handed over before the next update is asked for, and the close code kept for its owner.
 */
class ScreenStreamTest {
    @Test
    fun aFrameReachesTheOwnerAndTheNextUpdateIsRequested() = runTest {
        val socket = ScriptedRfbSocket()
        val frames = mutableListOf<RfbFrame>()
        val stream = ScreenStream(
            socket = socket,
            jpegDecoder = RfbJpegDecoder { null },
            options = ScreenStream.Options(minimumFrameInterval = Duration.ZERO),
        ) { frames += it }

        val job = backgroundScope.launch { stream.run() }
        runCurrent()
        socket.feed(rfbHandshake(width = 2, height = 1))
        socket.feed(rfbRawUpdate(width = 2, height = 1, pixels = intArrayOf(RED, GREEN)))

        // The scripted socket's bytes are consumed at the current instant, so the read's whole
        // chain — frame, then the next update's request — drains there; `advanceUntilIdle` alone
        // leaves the socket unread.
        runCurrent()

        assertEquals(1, frames.size)
        assertEquals(2, frames[0].width)
        assertEquals(1, frames[0].height)
        assertArrayEquals(intArrayOf(RED, GREEN), frames[0].pixels)
        // The handshake's own sends come first; the last one is the next update's request.
        assertTrue(socket.sent.size >= 7)
        assertArrayEquals(
            RfbMessage.updateRequest(incremental = true, width = 2, height = 1),
            socket.sent.last(),
        )
    }

    @Test
    fun aFrameSplitAcrossWebSocketFramesStillArrivesWhole() = runTest {
        val socket = ScriptedRfbSocket()
        val frames = mutableListOf<RfbFrame>()
        val stream = ScreenStream(
            socket = socket,
            jpegDecoder = RfbJpegDecoder { null },
            options = ScreenStream.Options(minimumFrameInterval = Duration.ZERO),
        ) { frames += it }

        backgroundScope.launch { stream.run() }
        socket.feed(rfbHandshake(width = 1, height = 1))
        val update = rfbRawUpdate(width = 1, height = 1, pixels = intArrayOf(RED))
        // WebSocket frames don't align with RFB messages: three chunks, one message.
        socket.feed(update.copyOfRange(0, 3))
        socket.feed(update.copyOfRange(3, 9))
        socket.feed(update.copyOfRange(9, update.size))

        runCurrent()

        assertEquals(1, frames.size)
        assertArrayEquals(intArrayOf(RED), frames[0].pixels)
    }

    @Test
    fun aCloseCodeEndsTheStreamWithThatCodeAndTheSocketIsClosed() = runTest {
        val socket = ScriptedRfbSocket()
        val stream = ScreenStream(socket, RfbJpegDecoder { null }) { }
        var ended: Throwable? = null

        val job = backgroundScope.launch {
            try {
                stream.run()
            } catch (error: Throwable) {
                ended = error
            }
        }
        runCurrent()
        socket.end(4401)
        runCurrent()

        val close = ended as? RfbStreamEnd.Closed
        assertEquals(4401, close?.code)
        assertEquals(1, socket.closeCount)
        assertTrue(job.isCompleted)
    }

    @Test
    fun aBadHandshakeEndsTheStreamAsAFailureRatherThanClosing() = runTest {
        val socket = ScriptedRfbSocket()
        val stream = ScreenStream(socket, RfbJpegDecoder { null }) { }
        var ended: Throwable? = null

        backgroundScope.launch {
            try {
                stream.run()
            } catch (error: Throwable) {
                ended = error
            }
        }
        socket.feed("HTTP/1.1 400 Bad Request".toByteArray(Charsets.UTF_8))
        runCurrent()

        assertTrue(ended is RfbFailure)
        assertEquals(1, socket.closeCount)
    }

    private companion object {
        const val RED = 0xFFFF0000.toInt()
        const val GREEN = 0xFF00FF00.toInt()
    }
}
