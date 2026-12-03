package com.uzairansar.hermex.data.screen

import java.util.zip.DataFormatException
import java.util.zip.Inflater

/**
 * Why a stream can't go on. Each is fatal to the socket: RFB has no way to resynchronise.
 *
 * Port of iOS `RFBDecoder.swift:7-12` (`RFBFailure`).
 */
internal class RfbFailure(val reason: Reason) : Exception(reason.name) {
    enum class Reason {
        UnsupportedVersion,

        /** The server offers no security type this client speaks, or refused the one chosen. */
        Refused,
        Malformed,
    }
}

/**
 * What [RfbDecoder.feed] asks its owner to do, in order.
 *
 * Port of iOS `RFBDecoder.swift:15-20` (`RFBOutput`).
 */
internal sealed interface RfbOutput {
    data class Send(val bytes: ByteArray) : RfbOutput {
        override fun equals(other: Any?): Boolean = other is Send && bytes.contentEquals(other.bytes)

        override fun hashCode(): Int = bytes.contentHashCode()

        override fun toString(): String = "Send(${bytes.size} bytes)"
    }

    /**
     * A whole framebuffer update has been applied. The owner takes [RfbDecoder.snapshot] and asks
     * for the next update with [RfbDecoder.updateRequest].
     */
    data object UpdateComplete : RfbOutput
}

/**
 * The client's messages, in the exact bytes the server's filter frames.
 *
 * Port of iOS `RFBDecoder.swift:24-50` (`RFBMessage`).
 */
internal object RfbMessage {
    /** 32 bits in BGRX memory order, so Raw and the framebuffer share one layout. */
    val pixelFormat: ByteArray = byteArrayOf(
        0, 0, 0, 0, // type 0, padding
        32, 24, 0, 1, // bpp, depth, little endian, true color
        0, 255.toByte(), 0, 255.toByte(), 0, 255.toByte(), // red, green, blue max
        16, 8, 0, 0, 0, 0, // red, green, blue shift, padding
    )

    private val ENCODING_ORDER = intArrayOf(7, 1, 0, -223, -25, -254)

    /**
     * Tight first, then CopyRect and Raw, then the desktop-size, JPEG quality 7 and compression
     * 2 pseudo-encodings. Quality 7 is what Hermes Desktop asks noVNC for. No cursor encoding:
     * the server then draws the pointer into the picture.
     */
    val encodings: ByteArray = buildList {
        add(2)
        add(0)
        addAll(u16(ENCODING_ORDER.size))
        for (encoding in ENCODING_ORDER) addAll(u32(encoding))
    }.toBytes()

    fun updateRequest(incremental: Boolean, width: Int, height: Int): ByteArray = buildList {
        add(3)
        add(if (incremental) 1 else 0)
        for (value in intArrayOf(0, 0, width, height)) addAll(u16(value))
    }.toBytes()
}

/**
 * Parses a server's RFB bytes and keeps the framebuffer they describe. It knows nothing about
 * sockets or Hermes, so recorded bytes can drive it. WebSocket frames don't align with RFB
 * messages, so [feed] takes chunks of any size: each step reads a whole message or rectangle
 * and commits it, and a step that runs out of bytes rolls back to wait for the next chunk.
 *
 * Reads RFB 3.8 with security type None and Tight, CopyRect, Raw and DesktopSize.
 *
 * Port of iOS `RFBDecoder.swift:52-345`.
 */
internal class RfbDecoder(private val jpegDecoder: RfbJpegDecoder) {
    private sealed interface Stage {
        data object Version : Stage
        data object SecurityTypes : Stage
        data object SecurityResult : Stage
        data object ServerInit : Stage
        data object Message : Stage
        data class Rectangles(val remaining: Int) : Stage
    }

    /** Thrown by a read past the bytes held, to roll the step back. */
    private class NeedMoreBytes : Exception()

    private var stage: Stage = Stage.Version
    private var bytes = ByteArray(0)
    private var size = 0

    /** The first byte the committed steps have not consumed. */
    private var head = 0

    /** Where the running step has read to. */
    private var cursor = 0
    private var framebuffer: RfbFramebuffer? = null
    private val inflaters = arrayOfNulls<Inflater>(4)
    private val scratch = ByteArray(1)

    /** The framebuffer was replaced, so the next request must be for all of it. */
    private var needsFullUpdate = false

    /** Something changed since the last [snapshot]. */
    private var isDirty = false

    val width: Int get() = framebuffer?.width ?: 0

    val height: Int get() = framebuffer?.height ?: 0

    /** Reads `chunk` and returns what the owner must do. Throws [RfbFailure]. */
    fun feed(chunk: ByteArray): List<RfbOutput> {
        append(chunk)
        val output = mutableListOf<RfbOutput>()
        while (head < size) {
            cursor = head
            try {
                step(output)
                head = cursor
            } catch (more: NeedMoreBytes) {
                break
            }
        }
        if (head == size) {
            size = 0
            head = 0
        } else if (head > 1 shl 16) {
            System.arraycopy(bytes, head, bytes, 0, size - head)
            size -= head
            head = 0
        }
        return output
    }

    /** The next request: incremental, or all of it after the framebuffer was replaced. */
    fun updateRequest(): ByteArray {
        val request = RfbMessage.updateRequest(incremental = !needsFullUpdate, width = width, height = height)
        needsFullUpdate = false
        return request
    }

    /**
     * The framebuffer as an image, or null when nothing has changed since the last one. The image
     * holds its own copy, because the next update writes to this memory.
     */
    fun snapshot(): RfbFrame? {
        if (!isDirty) return null
        isDirty = false
        return framebuffer?.frame()
    }

    private fun step(output: MutableList<RfbOutput>) {
        when (val current = stage) {
            Stage.Version -> {
                val version = read(12)
                val minor = String(version, 8, 3, Charsets.UTF_8).toIntOrNull()
                if (!version.matchesPrefix(RFB_PREFIX) ||
                    version[11] != NEWLINE ||
                    minor == null ||
                    minor < 7
                ) {
                    throw RfbFailure(RfbFailure.Reason.UnsupportedVersion)
                }
                output += RfbOutput.Send("RFB 003.008\n".toByteArray(Charsets.UTF_8))
                stage = Stage.SecurityTypes
            }

            Stage.SecurityTypes -> {
                val count = readByte()
                val types = read(count)
                if (!types.contains(SECURITY_NONE)) throw RfbFailure(RfbFailure.Reason.Refused)
                output += RfbOutput.Send(byteArrayOf(SECURITY_NONE))
                stage = Stage.SecurityResult
            }

            Stage.SecurityResult -> {
                if (readUInt32() != 0L) throw RfbFailure(RfbFailure.Reason.Refused)
                output += RfbOutput.Send(byteArrayOf(1)) // ClientInit, shared
                stage = Stage.ServerInit
            }

            Stage.ServerInit -> {
                val framebufferWidth = readUInt16()
                val framebufferHeight = readUInt16()
                read(16) // The server's format: SetPixelFormat replaces it.
                val nameLength = readUInt32()
                if (nameLength > MAXIMUM_SERVER_NAME_LENGTH) throw RfbFailure(RfbFailure.Reason.Malformed)
                read(nameLength.toInt())
                framebuffer = makeFramebuffer(framebufferWidth, framebufferHeight)
                output += RfbOutput.Send(RfbMessage.pixelFormat)
                output += RfbOutput.Send(RfbMessage.encodings)
                output += RfbOutput.Send(
                    RfbMessage.updateRequest(
                        incremental = false,
                        width = framebufferWidth,
                        height = framebufferHeight,
                    ),
                )
                stage = Stage.Message
            }

            Stage.Message -> readMessage(output)

            is Stage.Rectangles -> {
                readRectangle()
                if (current.remaining > 1) {
                    stage = Stage.Rectangles(current.remaining - 1)
                } else {
                    stage = Stage.Message
                    output += RfbOutput.UpdateComplete
                }
            }
        }
    }

    private fun readMessage(output: MutableList<RfbOutput>) {
        when (readByte()) {
            0 -> { // FramebufferUpdate
                readByte()
                val count = readUInt16()
                if (count == 0) {
                    output += RfbOutput.UpdateComplete
                } else {
                    stage = Stage.Rectangles(count)
                }
            }

            2 -> Unit // Bell

            3 -> { // ServerCutText
                read(3)
                val length = readUInt32()
                if (length > MAXIMUM_CUT_TEXT) throw RfbFailure(RfbFailure.Reason.Malformed)
                read(length.toInt())
            }

            // It can't be framed, so nothing after it can be read.
            else -> throw RfbFailure(RfbFailure.Reason.Malformed)
        }
    }

    private fun readRectangle() {
        val x = readUInt16()
        val y = readUInt16()
        val width = readUInt16()
        val height = readUInt16()
        val encoding = readUInt32().toInt()
        if (encoding == DESKTOP_SIZE) {
            // DesktopSize: the rectangle's size is the new framebuffer's, and it has no data.
            framebuffer = makeFramebuffer(width, height)
            needsFullUpdate = true
            isDirty = true
            return
        }
        val framebuffer = framebuffer ?: throw RfbFailure(RfbFailure.Reason.Malformed)
        val rect = RfbRect(x, y, width, height)
        if (!framebuffer.contains(rect)) throw RfbFailure(RfbFailure.Reason.Malformed)
        when (encoding) {
            RAW -> framebuffer.writeBgrx(read(rect.width * rect.height * 4), rect)
            COPY_RECT -> {
                val sourceX = readUInt16()
                val sourceY = readUInt16()
                val source = RfbRect(sourceX, sourceY, width, height)
                if (!framebuffer.contains(source)) throw RfbFailure(RfbFailure.Reason.Malformed)
                framebuffer.copy(source, rect)
            }

            TIGHT -> readTight(rect, framebuffer)
            else -> throw RfbFailure(RfbFailure.Reason.Malformed)
        }
        isDirty = true
    }

    private fun readTight(rect: RfbRect, framebuffer: RfbFramebuffer) {
        val control = readByte()
        val kind = control shr 4
        when (kind) {
            FILL_KIND -> {
                val color = read(3)
                resetStreams(control)
                framebuffer.fill(rect, color[0].toInt() and 0xFF, color[1].toInt() and 0xFF, color[2].toInt() and 0xFF)
            }

            JPEG_KIND -> {
                val length = readCompactLength()
                val jpeg = read(length)
                resetStreams(control)
                val image = jpegDecoder.decode(jpeg) ?: throw RfbFailure(RfbFailure.Reason.Malformed)
                if (image.width != rect.width || image.height != rect.height) {
                    throw RfbFailure(RfbFailure.Reason.Malformed)
                }
                framebuffer.writeImage(image, rect)
            }

            else -> {
                if ((kind and 0b1000) != 0) throw RfbFailure(RfbFailure.Reason.Malformed)
                val filter = if ((kind and 0b0100) != 0) readByte() else FILTER_BASIC
                val stream = kind and 0b0011
                when (filter) {
                    FILTER_BASIC -> {
                        val data = readTightData(rect.width * rect.height * 3, stream, control)
                        framebuffer.writeRgb(data, rect)
                    }

                    FILTER_PALETTE -> {
                        val colors = readByte() + 1
                        val palette = read(colors * 3)
                        val rowBytes = if (colors <= 2) (rect.width + 7) / 8 else rect.width
                        val data = readTightData(rowBytes * rect.height, stream, control)
                        framebuffer.writePalette(data, palette, colors, rect)
                    }

                    FILTER_GRADIENT -> {
                        val data = readTightData(rect.width * rect.height * 3, stream, control)
                        framebuffer.writeGradient(data, rect)
                    }

                    else -> throw RfbFailure(RfbFailure.Reason.Malformed)
                }
            }
        }
    }

    /**
     * The rectangle's pixel data: as it is under 12 bytes, else zlib on its persistent stream.
     * Tight's stream-reset bits apply here, once every byte has arrived. Inflating is the
     * last thing the step does, so a stream never sees the same bytes twice.
     */
    private fun readTightData(size: Int, stream: Int, control: Int): ByteArray {
        if (size < 12) {
            val data = read(size)
            resetStreams(control)
            return data
        }
        val length = readCompactLength()
        val compressed = read(length)
        resetStreams(control)
        return inflate(inflater(stream), compressed, size)
    }

    private fun resetStreams(control: Int) {
        for (index in 0 until 4) {
            if ((control and (1 shl index)) != 0) inflaters[index]?.reset()
        }
    }

    private fun inflater(stream: Int): Inflater = inflaters[stream] ?: Inflater().also { inflaters[stream] = it }

    /** Inflates `compressed`, which must produce exactly `size` bytes. */
    private fun inflate(inflater: Inflater, compressed: ByteArray, size: Int): ByteArray {
        val output = ByteArray(size)
        var produced = 0
        try {
            inflater.setInput(compressed)
            while (produced < size) {
                val count = inflater.inflate(output, produced, size - produced)
                if (count == 0) throw RfbFailure(RfbFailure.Reason.Malformed)
                produced += count
            }
            drain(inflater)
        } catch (format: DataFormatException) {
            throw RfbFailure(RfbFailure.Reason.Malformed)
        }
        return output
    }

    /**
     * Reads what follows the pixels in this block: the output can fill before the end of the
     * server's sync flush, and input left here would be missing from the next rectangle's.
     */
    private fun drain(inflater: Inflater) {
        try {
            while (inflater.remaining > 0) {
                val remaining = inflater.remaining
                val count = inflater.inflate(scratch, 0, 1)
                if (count != 0 || inflater.remaining == remaining) {
                    throw RfbFailure(RfbFailure.Reason.Malformed)
                }
            }
        } catch (format: DataFormatException) {
            throw RfbFailure(RfbFailure.Reason.Malformed)
        }
    }

    private fun readCompactLength(): Int {
        var length = 0
        for (shift in intArrayOf(0, 7, 14)) {
            val byte = readByte()
            if (shift == 14) return length or (byte shl shift)
            length = length or ((byte and 0x7F) shl shift)
            if (byte and 0x80 == 0) break
        }
        return length
    }

    private fun read(count: Int): ByteArray {
        val start = readOffset(count)
        return bytes.copyOfRange(start, start + count)
    }

    private fun readByte(): Int {
        if (cursor >= size) throw NeedMoreBytes()
        return bytes[cursor++].toInt() and 0xFF
    }

    private fun readUInt16(): Int = u16(bytes, readOffset(2))

    private fun readUInt32(): Long = u32(bytes, readOffset(4))

    private fun readOffset(count: Int): Int {
        if (size - cursor < count) throw NeedMoreBytes()
        val start = cursor
        cursor += count
        return start
    }

    private fun makeFramebuffer(width: Int, height: Int): RfbFramebuffer {
        if (width !in 1..MAXIMUM_SIDE || height !in 1..MAXIMUM_SIDE) {
            throw RfbFailure(RfbFailure.Reason.Malformed)
        }
        return RfbFramebuffer(width, height)
    }

    private fun append(chunk: ByteArray) {
        val required = size + chunk.size
        if (required > bytes.size) {
            bytes = bytes.copyOf(maxOf(required, maxOf(1024, bytes.size * 2)))
        }
        System.arraycopy(chunk, 0, bytes, size, chunk.size)
        size = required
    }
}

/**
 * The largest side a server may declare, far past any real desktop, so a bad stream can't ask
 * for an unbounded buffer. It also bounds a Raw rectangle, and a Tight length is 22 bits.
 */
private const val MAXIMUM_SIDE = 8192

/** The server never sends this client its clipboard, so a cut text past this is broken. */
private const val MAXIMUM_CUT_TEXT = 1L shl 20

private const val MAXIMUM_SERVER_NAME_LENGTH = 4096L
private const val DESKTOP_SIZE = -223
private const val RAW = 0
private const val COPY_RECT = 1
private const val TIGHT = 7
private const val FILL_KIND = 0b1000
private const val JPEG_KIND = 0b1001
private const val FILTER_BASIC = 0
private const val FILTER_PALETTE = 1
private const val FILTER_GRADIENT = 2
private const val SECURITY_NONE: Byte = 1
private const val NEWLINE: Byte = 0x0A
private const val OPAQUE = 0xFF shl 24

private val RFB_PREFIX = "RFB 003.".toByteArray(Charsets.UTF_8)

private fun u16(value: Int): List<Int> = listOf((value shr 8) and 0xFF, value and 0xFF)

private fun u32(value: Int): List<Int> = listOf(
    (value ushr 24) and 0xFF,
    (value ushr 16) and 0xFF,
    (value ushr 8) and 0xFF,
    value and 0xFF,
)

private fun List<Int>.toBytes(): ByteArray = ByteArray(size) { index -> this[index].toByte() }

private fun ByteArray.matchesPrefix(prefix: ByteArray): Boolean {
    if (size < prefix.size) return false
    for (index in prefix.indices) if (this[index] != prefix[index]) return false
    return true
}

private fun u16(source: ByteArray, offset: Int): Int =
    ((source[offset].toInt() and 0xFF) shl 8) or (source[offset + 1].toInt() and 0xFF)

private fun u32(source: ByteArray, offset: Int): Long =
    ((source[offset].toLong() and 0xFF) shl 24) or
        ((source[offset + 1].toLong() and 0xFF) shl 16) or
        ((source[offset + 2].toLong() and 0xFF) shl 8) or
        (source[offset + 3].toLong() and 0xFF)

/** One rectangle of the framebuffer, in pixels from the top left. */
internal data class RfbRect(val x: Int, val y: Int, val width: Int, val height: Int)

/**
 * The picture, as 32-bit opaque ARGB from the top left, without row padding.
 *
 * iOS hands the owner a `CGImage` (`RFBDecoder.swift:121-125`); this is the same pixels in the
 * layout Compose's `Bitmap` wants.
 */
internal class RfbFrame(val width: Int, val height: Int, val pixels: IntArray)

/**
 * Decodes one Tight JPEG rectangle. Core Graphics does this on iOS
 * (`RFBDecoder.swift:534-541`); pure Kotlin has no JPEG decoder, so the platform supplies one
 * (`BitmapFactory` in the app, a fake in unit tests). It must come back at its own size: the
 * decoder rejects anything but the rectangle's.
 */
internal fun interface RfbJpegDecoder {
    fun decode(bytes: ByteArray): RfbImage?
}

internal class RfbImage(val width: Int, val height: Int, val pixels: IntArray)

/** The picture: 32-bit BGRX from the top left, without row padding. */
private class RfbFramebuffer(val width: Int, val height: Int) {
    private val pixels = IntArray(width * height) { OPAQUE }

    fun contains(rect: RfbRect): Boolean = rect.x + rect.width <= width && rect.y + rect.height <= height

    fun frame(): RfbFrame = RfbFrame(width, height, pixels.copyOf())

    fun fill(rect: RfbRect, red: Int, green: Int, blue: Int) {
        val color = pixel(red, green, blue)
        forEachRow(rect) { start -> java.util.Arrays.fill(pixels, start, start + rect.width, color) }
    }

    fun writeBgrx(source: ByteArray, to: RfbRect) {
        var offset = 0
        forEachRow(to) { start ->
            for (index in 0 until to.width) {
                val at = offset + index * 4
                val value = (source[at].toInt() and 0xFF) or
                    ((source[at + 1].toInt() and 0xFF) shl 8) or
                    ((source[at + 2].toInt() and 0xFF) shl 16) or
                    ((source[at + 3].toInt() and 0xFF) shl 24)
                // Forced opaque: the pad byte is the server's and may be zero.
                pixels[start + index] = value or OPAQUE
            }
            offset += to.width * 4
        }
    }

    fun writeRgb(source: ByteArray, to: RfbRect) {
        var offset = 0
        forEachRow(to) { start ->
            for (index in 0 until to.width) {
                pixels[start + index] = pixel(
                    source[offset].toInt() and 0xFF,
                    source[offset + 1].toInt() and 0xFF,
                    source[offset + 2].toInt() and 0xFF,
                )
                offset += 3
            }
        }
    }

    /**
     * Two colors pack one bit a pixel, most significant first, each row whole bytes; more use
     * one byte a pixel. An index past the palette is a broken stream.
     */
    fun writePalette(indices: ByteArray, palette: ByteArray, colors: Int, to: RfbRect) {
        val table = IntArray(colors) { color ->
            pixel(
                palette[color * 3].toInt() and 0xFF,
                palette[color * 3 + 1].toInt() and 0xFF,
                palette[color * 3 + 2].toInt() and 0xFF,
            )
        }
        var failed = false
        var rowStart = 0
        val rowBytes = if (colors <= 2) (to.width + 7) / 8 else to.width
        forEachRow(to) { start ->
            for (column in 0 until to.width) {
                val index = if (colors <= 2) {
                    ((indices[rowStart + column / 8].toInt() and 0xFF) shr (7 - column % 8)) and 1
                } else {
                    indices[rowStart + column].toInt() and 0xFF
                }
                if (index < colors) pixels[start + column] = table[index] else failed = true
            }
            rowStart += rowBytes
        }
        if (failed) throw RfbFailure(RfbFailure.Reason.Malformed)
    }

    /**
     * Each channel is a difference from `left + above - aboveLeft`, clamped to a byte, with
     * anything off the rectangle's edge read as zero.
     */
    fun writeGradient(source: ByteArray, to: RfbRect) {
        var previous = ByteArray(to.width * 3)
        var current = ByteArray(to.width * 3)
        var offset = 0
        forEachRow(to) { start ->
            for (column in 0 until to.width) {
                for (channel in 0 until 3) {
                    val index = column * 3 + channel
                    val left = if (column > 0) current[index - 3].toInt() and 0xFF else 0
                    val aboveLeft = if (column > 0) previous[index - 3].toInt() and 0xFF else 0
                    val prediction = (left + (previous[index].toInt() and 0xFF) - aboveLeft).coerceIn(0, 255)
                    current[index] = (prediction + (source[offset].toInt() and 0xFF)).toByte()
                    offset += 1
                }
                val pixelStart = column * 3
                pixels[start + column] = pixel(
                    current[pixelStart].toInt() and 0xFF,
                    current[pixelStart + 1].toInt() and 0xFF,
                    current[pixelStart + 2].toInt() and 0xFF,
                )
            }
            val swap = previous
            previous = current
            current = swap
        }
    }

    /** Row by row in whichever direction a source overlapping its destination stays intact. */
    fun copy(source: RfbRect, destination: RfbRect) {
        val rows = if (source.y < destination.y) {
            (destination.height - 1) downTo 0
        } else {
            0 until destination.height
        }
        for (row in rows) {
            System.arraycopy(
                pixels,
                (source.y + row) * width + source.x,
                pixels,
                (destination.y + row) * width + destination.x,
                destination.width,
            )
        }
    }

    /** Draws an image that must be exactly `rect`'s size. */
    fun writeImage(image: RfbImage, rect: RfbRect) {
        for (row in 0 until rect.height) {
            System.arraycopy(
                image.pixels,
                row * rect.width,
                pixels,
                (rect.y + row) * width + rect.x,
                rect.width,
            )
        }
    }

    private inline fun forEachRow(rect: RfbRect, body: (start: Int) -> Unit) {
        for (row in 0 until rect.height) body((rect.y + row) * width + rect.x)
    }

    private fun pixel(red: Int, green: Int, blue: Int): Int = OPAQUE or (red shl 16) or (green shl 8) or blue
}
