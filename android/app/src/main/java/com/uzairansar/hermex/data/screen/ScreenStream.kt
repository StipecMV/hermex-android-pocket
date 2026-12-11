package com.uzairansar.hermex.data.screen

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * One screen stream: a socket and the decoder reading it. Frames reach [onFrame] before the next
 * update is asked for, so one frame is ever in flight and a slow phone slows the server rather
 * than filling a buffer. [run] returns only by throwing.
 *
 * Port of iOS `RFBClient` (`Networking/Screen/RFBClient.swift:25-116`). It knows nothing about
 * Hermes: `ScreenSession` hands it a socket opened with a fresh ticket.
 *
 * Deliberate platform difference: iOS also runs a 25 s protocol-ping loop and throws
 * `RFBStreamEnd.silent` when a ping goes unanswered (`:98-111`). OkHttp's public `WebSocket` has
 * no ping frame, so the client is built with `pingInterval` instead (see [OkHttpRfbSocket]); a
 * silent peer is closed by that pinger and surfaces as [RfbStreamEnd.Closed] or a failed read.
 */
internal class ScreenStream(
    private val socket: RfbSocket,
    /**
     * Tight's JPEG rectangles are Core Graphics' job on iOS (`RFBDecoder.swift:534-541`); this
     * build's decoder takes the platform's (`BitmapFactory` in the app, a fake in tests).
     */
    jpegDecoder: RfbJpegDecoder,
    private val options: Options = Options(),
    private val onFrame: suspend (RfbFrame) -> Unit,
) {
    internal class Options(
        /**
         * At most this often an update is requested: enough for a desktop, and it bounds the
         * decoding a busy screen can cause (`RFBClient.swift:32-34`).
         */
        val minimumFrameInterval: Duration = 66.milliseconds,
        /** Testable in place of iOS's `ContinuousClock`. */
        val timeSource: TimeSource = TimeSource.Monotonic,
    )

    private val decoder = RfbDecoder(jpegDecoder)

    /** When the last update was requested, or null before the first whole one. */
    private var lastRequest: TimeMark? = null

    /**
     * Reads until the stream ends, then throws why. Cancelling it ends the stream too. Either way
     * the socket closes, which is also what wakes a read in flight.
     */
    suspend fun run() {
        try {
            read()
        } finally {
            socket.close()
        }
    }

    /** Sends input the session has batched (`RFBClient.swift:66-69`'s `send`). */
    suspend fun send(bytes: ByteArray) = socket.send(bytes)

    private suspend fun read() {
        while (true) {
            currentCoroutineContext().ensureActive()
            val chunk = socket.receive()
            for (output in decoder.feed(chunk)) {
                when (output) {
                    is RfbOutput.Send -> socket.send(output.bytes)
                    RfbOutput.UpdateComplete -> finishUpdate()
                }
            }
        }
    }

    /** Hands the picture over, waits out the frame interval, then asks for the next update. */
    private suspend fun finishUpdate() {
        decoder.snapshot()?.let { frame -> onFrame(frame) }
        lastRequest?.let { mark ->
            val wait = options.minimumFrameInterval - mark.elapsedNow()
            if (wait > Duration.ZERO) delay(wait)
        }
        lastRequest = options.timeSource.markNow()
        socket.send(decoder.updateRequest())
    }
}
