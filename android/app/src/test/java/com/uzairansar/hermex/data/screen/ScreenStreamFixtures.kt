package com.uzairansar.hermex.data.screen

import kotlinx.coroutines.channels.Channel

/**
 * A server's bytes, in the order a real one sends them: version, security, ServerInit and then
 * one whole framebuffer update. The same frames `RfbDecoderTest` records, shared by the stream
 * and session tests.
 */
internal fun rfbHandshake(width: Int, height: Int, nameLength: Int = 4): ByteArray = RfbBytes()
    .text("RFB 003.008\n")
    .u8(1)
    .u8(1)
    .u32(0)
    .u16(width)
    .u16(height)
    .u8s(ByteArray(16))
    .u32(nameLength)
    .u8s(ByteArray(nameLength))
    .build()

/** One Raw framebuffer update of [width]x[height] ARGB pixels. */
internal fun rfbRawUpdate(width: Int, height: Int, pixels: IntArray): ByteArray {
    val bytes = RfbBytes()
        .u8(0) // FramebufferUpdate
        .u8(0)
        .u16(1) // one rectangle
        .u16(0)
        .u16(0)
        .u16(width)
        .u16(height)
        .u32(0) // Raw
    for (pixel in pixels) {
        bytes.u8(pixel and 0xFF)
            .u8((pixel shr 8) and 0xFF)
            .u8((pixel shr 16) and 0xFF)
            .u8((pixel ushr 24) and 0xFF)
    }
    return bytes.build()
}

/** An RFB byte builder, so every fixture reads like the protocol it records. */
internal class RfbBytes {
    private val bytes = mutableListOf<Byte>()

    fun u8(value: Int): RfbBytes = apply { bytes += value.toByte() }

    fun u16(value: Int): RfbBytes = apply {
        bytes += (value shr 8).toByte()
        bytes += value.toByte()
    }

    fun u32(value: Int): RfbBytes = apply {
        bytes += (value ushr 24).toByte()
        bytes += (value ushr 16).toByte()
        bytes += (value ushr 8).toByte()
        bytes += value.toByte()
    }

    fun text(value: String): RfbBytes = apply { bytes += value.toByteArray(Charsets.UTF_8).toList() }

    fun u8s(value: ByteArray): RfbBytes = apply { bytes += value.toList() }

    fun build(): ByteArray = bytes.toByteArray()
}

/**
 * A scripted stream socket: the test feeds server bytes and reads back everything the client
 * sent. A close code ends the read the way a host's WebSocket close does.
 *
 * [onEnd] hears that code first, so a scripted host can settle what its own close settles — the
 * lease a `4002` hand-back leaves behind (`ScreenSession.swift:1166`).
 */
internal class ScriptedRfbSocket(
    val url: String = "",
    private val onEnd: (Int) -> Unit = {},
) : RfbSocket {
    private val incoming = Channel<ByteArray>(Channel.UNLIMITED)

    val sent = mutableListOf<ByteArray>()
    var closeCount = 0
        private set

    override suspend fun receive(): ByteArray {
        val result = incoming.receiveCatching()
        result.exceptionOrNull()?.let { throw it }
        return result.getOrThrow()
    }

    override suspend fun send(bytes: ByteArray) {
        sent += bytes
    }

    override fun close() {
        closeCount += 1
        incoming.close()
    }

    fun feed(bytes: ByteArray) {
        incoming.trySend(bytes)
    }

    fun end(code: Int) {
        onEnd(code)
        incoming.close(RfbStreamEnd.Closed(code))
    }
}
