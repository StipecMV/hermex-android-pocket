package com.uzairansar.hermex.data.screen

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.zip.Deflater

/**
 * The decoder's contract, ported from iOS `RFBDecoder.swift` (RFB 3.8, security None, Tight,
 * CopyRect, Raw and DesktopSize). Bytes are framed the way a server's zlib stream frames them,
 * so every case is a recorded stream rather than a mock.
 */
class RfbDecoderTest {
    @Test
    fun theHandshakeAnswersRfbThreeEightSecurityNoneAndClientInitThenAsksForTheWholeScreen() {
        val decoder = RfbDecoder { null }

        val output = decoder.feed(handshake(width = 640, height = 480))

        assertEquals(
            listOf(
                RfbOutput.Send("RFB 003.008\n".toByteArray()),
                RfbOutput.Send(byteArrayOf(1)),
                RfbOutput.Send(byteArrayOf(1)),
                RfbOutput.Send(RfbMessage.pixelFormat),
                RfbOutput.Send(RfbMessage.encodings),
                RfbOutput.Send(
                    byteArrayOf(3, 0, 0, 0, 0, 0, 2, 128.toByte(), 1, 224.toByte()),
                ),
            ),
            output,
        )
        assertEquals(640, decoder.width)
        assertEquals(480, decoder.height)
    }

    @Test
    fun theClientFormatAndEncodingsAreTheBytesTheServersFilterFrames() {
        assertArrayEquals(
            byteArrayOf(
                0, 0, 0, 0,
                32, 24, 0, 1,
                0, -1, 0, -1, 0, -1,
                16, 8, 0, 0, 0, 0,
            ),
            RfbMessage.pixelFormat,
        )
        assertArrayEquals(
            byteArrayOf(
                2, 0,
                0, 6,
                0, 0, 0, 7,
                0, 0, 0, 1,
                0, 0, 0, 0,
                -1, -1, -1, 33,
                -1, -1, -1, -25,
                -1, -1, -1, 2,
            ),
            RfbMessage.encodings,
        )
    }

    @Test
    fun aVersionBelowThreeSevenIsUnsupported() {
        val decoder = RfbDecoder { null }

        assertFailure(RfbFailure.Reason.UnsupportedVersion) {
            decoder.feed(Out().text("RFB 003.006\n").build())
        }
    }

    @Test
    fun aStreamThatIsNotRfbIsUnsupported() {
        val decoder = RfbDecoder { null }

        assertFailure(RfbFailure.Reason.UnsupportedVersion) {
            decoder.feed(Out().text("HTTP/1.1 400").build())
        }
    }

    @Test
    fun aVersionWhoseMinorIsNotANumberIsUnsupported() {
        val decoder = RfbDecoder { null }

        assertFailure(RfbFailure.Reason.UnsupportedVersion) {
            decoder.feed(Out().text("RFB 003.0X8\n").build())
        }
    }

    @Test
    fun noSecurityTypeThisClientSpeaksIsRefused() {
        val decoder = RfbDecoder { null }

        assertFailure(RfbFailure.Reason.Refused) {
            decoder.feed(Out().text("RFB 003.008\n").u8(2).u8(2).u8(19).build())
        }
    }

    @Test
    fun aSecurityResultTheServerRefusesIsRefused() {
        val decoder = RfbDecoder { null }

        assertFailure(RfbFailure.Reason.Refused) {
            decoder.feed(Out().text("RFB 003.008\n").u8(1).u8(1).u32(1).build())
        }
    }

    @Test
    fun bytesThatArriveOneAtATimeAreHeldUntilTheirMessageIsWhole() {
        val decoder = RfbDecoder { null }
        val stream = handshake(width = 4, height = 3)

        val output = mutableListOf<RfbOutput>()
        for (index in 0 until 11) output += decoder.feed(byteArrayOf(stream[index]))
        assertEquals("the version is not whole yet", emptyList<RfbOutput>(), output)

        for (index in 11 until stream.size) output += decoder.feed(byteArrayOf(stream[index]))
        assertEquals(6, output.size)
        assertEquals(RfbOutput.Send("RFB 003.008\n".toByteArray()), output[0])
        assertEquals(4, decoder.width)
    }

    @Test
    fun aFramebufferUpdateWithNoRectanglesCompletesTheUpdate() {
        val decoder = started(width = 4, height = 3)

        assertEquals(
            listOf(RfbOutput.UpdateComplete),
            decoder.feed(Out().u8(0).u8(0).u16(0).build()),
        )
    }

    @Test
    fun aRawRectangleWritesBgrxPixelsWithOpaqueAlpha() {
        val decoder = started(width = 2, height = 1)

        val output = decoder.feed(
            Out().u8(0).u8(0).u16(1)
                .u16(0).u16(0).u16(2).u16(1).u32(0)
                .raw(10, 20, 30, 0, 40, 50, 60, 0)
                .build(),
        )

        assertEquals(listOf(RfbOutput.UpdateComplete), output)
        assertArrayEquals(intArrayOf(0xFF1E140A.toInt(), 0xFF3C3228.toInt()), frame(decoder).pixels)
        assertNull("the snapshot clears the dirty flag", decoder.snapshot())
    }

    @Test
    fun aRawRectanglePastTheFramebufferIsMalformed() {
        val decoder = started(width = 2, height = 1)

        assertFailure(RfbFailure.Reason.Malformed) {
            decoder.feed(
                Out().u8(0).u8(0).u16(1)
                    .u16(1).u16(0).u16(2).u16(1).u32(0)
                    .raw(10, 20, 30, 0, 40, 50, 60, 0)
                    .build(),
            )
        }
    }

    @Test
    fun aRectangleWhoseBytesArriveInPiecesWaitsForTheLastOfThem() {
        val decoder = started(width = 2, height = 1)
        val stream = Out().u8(0).u8(0).u16(1)
            .u16(0).u16(0).u16(2).u16(1).u32(0)
            .raw(10, 20, 30, 0, 40, 50, 60, 0)
            .build()

        val output = mutableListOf<RfbOutput>()
        for (index in 0 until stream.size - 1) output += decoder.feed(byteArrayOf(stream[index]))
        assertEquals(emptyList<RfbOutput>(), output)
        assertNull(decoder.snapshot())

        output += decoder.feed(byteArrayOf(stream[stream.size - 1]))
        assertEquals(listOf(RfbOutput.UpdateComplete), output)
        assertArrayEquals(intArrayOf(0xFF1E140A.toInt(), 0xFF3C3228.toInt()), frame(decoder).pixels)
    }

    @Test
    fun aCopyRectangleOverlappingItselfMovesTheRowsInTheSafeDirection() {
        val decoder = started(width = 2, height = 3)
        decoder.feed(
            Out().u8(0).u8(0).u16(1)
                .u16(0).u16(0).u16(2).u16(3).u32(0)
                .raw(
                    0, 0, 1, 0, 0, 0, 2, 0,
                    0, 0, 3, 0, 0, 0, 4, 0,
                    0, 0, 5, 0, 0, 0, 6, 0,
                )
                .build(),
        )
        assertArrayEquals(
            intArrayOf(
                0xFF010000.toInt(), 0xFF020000.toInt(),
                0xFF030000.toInt(), 0xFF040000.toInt(),
                0xFF050000.toInt(), 0xFF060000.toInt(),
            ),
            frame(decoder).pixels,
        )

        decoder.feed(
            Out().u8(0).u8(0).u16(1)
                .u16(0).u16(1).u16(2).u16(2).u32(1)
                .u16(0).u16(0)
                .build(),
        )

        assertArrayEquals(
            intArrayOf(
                0xFF010000.toInt(), 0xFF020000.toInt(),
                0xFF010000.toInt(), 0xFF020000.toInt(),
                0xFF030000.toInt(), 0xFF040000.toInt(),
            ),
            frame(decoder).pixels,
        )
    }

    @Test
    fun aCopyRectangleSourcedPastTheFramebufferIsMalformed() {
        val decoder = started(width = 2, height = 1)

        assertFailure(RfbFailure.Reason.Malformed) {
            decoder.feed(
                Out().u8(0).u8(0).u16(1)
                    .u16(0).u16(0).u16(1).u16(1).u32(1)
                    .u16(2).u16(0)
                    .build(),
            )
        }
    }

    @Test
    fun aDesktopSizeRectangleReplacesTheFramebufferAndAsksForEverythingNextTime() {
        val decoder = started(width = 4, height = 3)
        decoder.feed(
            Out().u8(0).u8(0).u16(1)
                .u16(0).u16(0).u16(4).u16(3).u32(0)
                .raw(ByteArray(4 * 3 * 4))
                .build(),
        )

        val output = decoder.feed(
            Out().u8(0).u8(0).u16(1)
                .u16(0).u16(0).u16(8).u16(6).u32(-223)
                .build(),
        )

        assertEquals(listOf(RfbOutput.UpdateComplete), output)
        assertEquals(8, decoder.width)
        assertEquals(6, decoder.height)
        assertTrue("a replaced framebuffer is a change", decoder.snapshot() != null)
        assertArrayEquals(
            Out().u8(3).u8(0).u16(0).u16(0).u16(8).u16(6).build(),
            decoder.updateRequest(),
        )
        assertArrayEquals(
            Out().u8(3).u8(1).u16(0).u16(0).u16(8).u16(6).build(),
            decoder.updateRequest(),
        )
    }

    @Test
    fun aBellIsIgnoredAndAHostCutTextIsReadAndDropped() {
        val decoder = started(width = 4, height = 3)

        assertEquals(emptyList<RfbOutput>(), decoder.feed(Out().u8(2).build()))
        assertEquals(
            emptyList<RfbOutput>(),
            decoder.feed(Out().u8(3).u8(0).u8(0).u8(0).u32(5).text("hello").build()),
        )
    }

    @Test
    fun aServerMessageThisClientCannotFrameIsMalformed() {
        val decoder = started(width = 4, height = 3)

        assertFailure(RfbFailure.Reason.Malformed) {
            decoder.feed(Out().u8(1).build())
        }
    }

    @Test
    fun aCutTextPastTheCapIsMalformed() {
        val decoder = started(width = 4, height = 3)

        assertFailure(RfbFailure.Reason.Malformed) {
            decoder.feed(Out().u8(3).u8(0).u8(0).u8(0).u32((1 shl 20) + 1).build())
        }
    }

    @Test
    fun aDesktopPastTheLargestSideIsMalformed() {
        val decoder = RfbDecoder { null }

        assertFailure(RfbFailure.Reason.Malformed) {
            decoder.feed(handshake(width = 8193, height = 1))
        }
    }

    @Test
    fun aServerNamePastTheCapIsMalformed() {
        val decoder = RfbDecoder { null }

        assertFailure(RfbFailure.Reason.Malformed) {
            decoder.feed(handshake(width = 4, height = 3, nameLength = 4097))
        }
    }

    @Test
    fun aTightFillPaintsTheRectangleWithTheRgbThatFollowsIt() {
        val decoder = started(width = 2, height = 1)

        decoder.feed(
            Out().u8(0).u8(0).u16(1)
                .u16(0).u16(0).u16(2).u16(1).u32(7)
                .u8(0x80).u8(255).u8(0).u8(0)
                .build(),
        )

        assertArrayEquals(intArrayOf(0xFFFF0000.toInt(), 0xFFFF0000.toInt()), frame(decoder).pixels)
    }

    @Test
    fun aTightRectangleUnderTwelveBytesCarriesItsPixelsUncompressed() {
        val decoder = started(width = 2, height = 1)

        decoder.feed(
            Out().u8(0).u8(0).u16(1)
                .u16(0).u16(0).u16(2).u16(1).u32(7)
                .u8(0x00).raw(1, 2, 3, 4, 5, 6)
                .build(),
        )

        assertArrayEquals(intArrayOf(0xFF010203.toInt(), 0xFF040506.toInt()), frame(decoder).pixels)
    }

    @Test
    fun aCompressedTightRectangleStaysOnItsZlibStreamForTheNextOne() {
        val deflater = Deflater()
        val decoder = started(width = 2, height = 2)

        decoder.feed(
            tightUpdate(
                width = 2,
                height = 2,
                data = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12),
                deflater = deflater,
            ),
        )
        assertArrayEquals(
            intArrayOf(
                0xFF010203.toInt(), 0xFF040506.toInt(),
                0xFF070809.toInt(), 0xFF0A0B0C.toInt(),
            ),
            frame(decoder).pixels,
        )

        decoder.feed(
            tightUpdate(
                width = 2,
                height = 2,
                data = byteArrayOf(13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24),
                deflater = deflater,
            ),
        )
        assertArrayEquals(
            intArrayOf(
                0xFF0D0E0F.toInt(), 0xFF101112.toInt(),
                0xFF131415.toInt(), 0xFF161718.toInt(),
            ),
            frame(decoder).pixels,
        )
    }

    @Test
    fun aTightStreamResetStartsThatStreamOver() {
        val decoder = started(width = 2, height = 2)

        decoder.feed(
            tightUpdate(
                width = 2,
                height = 2,
                data = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12),
                deflater = Deflater(),
            ),
        )
        decoder.feed(
            tightUpdate(
                width = 2,
                height = 2,
                data = byteArrayOf(13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24),
                deflater = Deflater(),
                control = 0x01,
            ),
        )

        assertArrayEquals(
            intArrayOf(
                0xFF0D0E0F.toInt(), 0xFF101112.toInt(),
                0xFF131415.toInt(), 0xFF161718.toInt(),
            ),
            frame(decoder).pixels,
        )
    }

    @Test
    fun aTightPaletteOfTwoColoursPacksOneBitAPixelMostSignificantFirst() {
        val decoder = started(width = 8, height = 1)

        decoder.feed(
            Out().u8(0).u8(0).u16(1)
                .u16(0).u16(0).u16(8).u16(1).u32(7)
                .u8(0x40).u8(1)
                .u8(1)
                .raw(255, 0, 0, 0, 0, 255)
                .raw(0b0101_0101)
                .build(),
        )

        assertArrayEquals(
            intArrayOf(
                0xFFFF0000.toInt(), 0xFF0000FF.toInt(), 0xFFFF0000.toInt(), 0xFF0000FF.toInt(),
                0xFFFF0000.toInt(), 0xFF0000FF.toInt(), 0xFFFF0000.toInt(), 0xFF0000FF.toInt(),
            ),
            frame(decoder).pixels,
        )
    }

    @Test
    fun aTightPaletteOfMoreThanTwoColoursUsesAByteAPixel() {
        val decoder = started(width = 2, height = 2)

        decoder.feed(
            Out().u8(0).u8(0).u16(1)
                .u16(0).u16(0).u16(2).u16(2).u32(7)
                .u8(0x40).u8(1)
                .u8(3)
                .raw(1, 0, 0, 2, 0, 0, 3, 0, 0, 4, 0, 0)
                .raw(0, 1, 2, 3)
                .build(),
        )

        assertArrayEquals(
            intArrayOf(
                0xFF010000.toInt(), 0xFF020000.toInt(),
                0xFF030000.toInt(), 0xFF040000.toInt(),
            ),
            frame(decoder).pixels,
        )
    }

    @Test
    fun aTightPaletteIndexPastTheTableIsMalformed() {
        val decoder = started(width = 2, height = 2)

        assertFailure(RfbFailure.Reason.Malformed) {
            decoder.feed(
                Out().u8(0).u8(0).u16(1)
                    .u16(0).u16(0).u16(2).u16(2).u32(7)
                    .u8(0x40).u8(1)
                    .u8(2)
                    .raw(1, 0, 0, 2, 0, 0, 3, 0, 0)
                    .raw(0, 1, 2, 3)
                    .build(),
            )
        }
    }

    @Test
    fun aTightGradientAddsEachByteToItsLeftAndAbovePrediction() {
        val decoder = started(width = 2, height = 1)

        decoder.feed(
            Out().u8(0).u8(0).u16(1)
                .u16(0).u16(0).u16(2).u16(1).u32(7)
                .u8(0x40).u8(2)
                .raw(10, 20, 30, 5, 5, 5)
                .build(),
        )

        assertArrayEquals(intArrayOf(0xFF0A141E.toInt(), 0xFF0F1923.toInt()), frame(decoder).pixels)
    }

    @Test
    fun aTightGradientDifferencePastAByteWrapsRatherThanClamps() {
        val decoder = started(width = 2, height = 1)

        decoder.feed(
            Out().u8(0).u8(0).u16(1)
                .u16(0).u16(0).u16(2).u16(1).u32(7)
                .u8(0x40).u8(2)
                .raw(200, 0, 0, 100, 0, 0)
                .build(),
        )

        assertArrayEquals(intArrayOf(0xFFC80000.toInt(), 0xFF2C0000.toInt()), frame(decoder).pixels)
    }

    @Test
    fun aTightFilterOtherThanBasicPaletteOrGradientIsMalformed() {
        val decoder = started(width = 2, height = 1)

        assertFailure(RfbFailure.Reason.Malformed) {
            decoder.feed(
                Out().u8(0).u8(0).u16(1)
                    .u16(0).u16(0).u16(2).u16(1).u32(7)
                    .u8(0x40).u8(3)
                    .build(),
            )
        }
    }

    @Test
    fun aRectangleEncodingThisClientDidNotAskForIsMalformed() {
        val decoder = started(width = 2, height = 1)

        assertFailure(RfbFailure.Reason.Malformed) {
            decoder.feed(
                Out().u8(0).u8(0).u16(1)
                    .u16(0).u16(0).u16(2).u16(1).u32(5)
                    .build(),
            )
        }
    }

    @Test
    fun aTightJpegIsDecodedAtItsOwnSizeAndPaintedIntoTheRectangle() {
        val jpeg = FakeJpeg(
            RfbImage(
                2,
                2,
                intArrayOf(
                    0xFF000001.toInt(), 0xFF000002.toInt(),
                    0xFF000003.toInt(), 0xFF000004.toInt(),
                ),
            ),
        )
        val decoder = started(width = 2, height = 2, jpeg = jpeg)

        decoder.feed(
            Out().u8(0).u8(0).u16(1)
                .u16(0).u16(0).u16(2).u16(2).u32(7)
                .u8(0x90)
                .compactLength(5)
                .raw(1, 2, 3, 4, 5)
                .build(),
        )

        assertTrue(jpeg.last.contentEquals(byteArrayOf(1, 2, 3, 4, 5)))
        assertArrayEquals(
            intArrayOf(
                0xFF000001.toInt(), 0xFF000002.toInt(),
                0xFF000003.toInt(), 0xFF000004.toInt(),
            ),
            frame(decoder).pixels,
        )
    }

    @Test
    fun aTightJpegOfAnotherSizeIsMalformed() {
        val jpeg = FakeJpeg(RfbImage(1, 1, intArrayOf(0xFF000001.toInt())))
        val decoder = started(width = 2, height = 2, jpeg = jpeg)

        assertFailure(RfbFailure.Reason.Malformed) {
            decoder.feed(
                Out().u8(0).u8(0).u16(1)
                    .u16(0).u16(0).u16(2).u16(2).u32(7)
                    .u8(0x90)
                    .compactLength(5)
                    .raw(1, 2, 3, 4, 5)
                    .build(),
            )
        }
    }

    @Test
    fun aTightJpegThePlatformCannotDecodeIsMalformed() {
        val decoder = started(width = 1, height = 1, jpeg = FakeJpeg(null))

        assertFailure(RfbFailure.Reason.Malformed) {
            decoder.feed(
                Out().u8(0).u8(0).u16(1)
                    .u16(0).u16(0).u16(1).u16(1).u32(7)
                    .u8(0x90)
                    .compactLength(3)
                    .raw(1, 2, 3)
                    .build(),
            )
        }
    }

    @Test
    fun aCompactLengthCarriesSevenBitsAByte() {
        val jpeg = FakeJpeg(RfbImage(1, 1, intArrayOf(0xFF000001.toInt())))
        val decoder = started(width = 1, height = 1, jpeg = jpeg)
        val payload = ByteArray(200) { index -> index.toByte() }

        decoder.feed(
            Out().u8(0).u8(0).u16(1)
                .u16(0).u16(0).u16(1).u16(1).u32(7)
                .u8(0x90)
                .compactLength(payload.size)
                .raw(payload)
                .build(),
        )

        assertEquals(200, jpeg.last.size)
        assertTrue(jpeg.last.contentEquals(payload))
    }

    @Test
    fun aSnapshotKeepsItsOwnPixelsWhenTheNextRectangleWritesOverThem() {
        val decoder = started(width = 1, height = 1)

        decoder.feed(
            Out().u8(0).u8(0).u16(1)
                .u16(0).u16(0).u16(1).u16(1).u32(0)
                .raw(1, 2, 3, 0)
                .build(),
        )
        val first = frame(decoder)

        decoder.feed(
            Out().u8(0).u8(0).u16(1)
                .u16(0).u16(0).u16(1).u16(1).u32(0)
                .raw(9, 9, 9, 0)
                .build(),
        )

        assertArrayEquals(intArrayOf(0xFF030201.toInt()), first.pixels)
        assertArrayEquals(intArrayOf(0xFF090909.toInt()), frame(decoder).pixels)
    }

    private fun tightUpdate(width: Int, height: Int, data: ByteArray, deflater: Deflater, control: Int = 0x00): ByteArray {
        deflater.setInput(data)
        val scratch = ByteArray(4096)
        val count = deflater.deflate(scratch, 0, scratch.size, Deflater.SYNC_FLUSH)
        return Out().u8(0).u8(0).u16(1)
            .u16(0).u16(0).u16(width).u16(height).u32(7)
            .u8(control)
            .compactLength(count)
            .raw(scratch.copyOf(count))
            .build()
    }

    private fun frame(decoder: RfbDecoder): RfbFrame = requireNotNull(decoder.snapshot()) {
        "an update should have produced a frame"
    }

    private fun assertFailure(expected: RfbFailure.Reason, body: () -> Unit) {
        try {
            body()
            fail("expected $expected")
        } catch (failure: RfbFailure) {
            assertEquals(expected, failure.reason)
        }
    }
}

private class FakeJpeg(private val image: RfbImage?) : RfbJpegDecoder {
    var last: ByteArray = ByteArray(0)

    override fun decode(bytes: ByteArray): RfbImage? {
        last = bytes
        return image
    }
}

private class Out {
    private val bytes = mutableListOf<Byte>()

    fun u8(value: Int): Out = apply { bytes += value.toByte() }

    fun u16(value: Int): Out = apply {
        bytes += (value shr 8).toByte()
        bytes += value.toByte()
    }

    fun u32(value: Int): Out = apply {
        bytes += (value ushr 24).toByte()
        bytes += (value ushr 16).toByte()
        bytes += (value ushr 8).toByte()
        bytes += value.toByte()
    }

    fun text(value: String): Out = apply { bytes += value.toByteArray(Charsets.UTF_8).toList() }

    fun raw(vararg values: Int): Out = apply { for (value in values) bytes += value.toByte() }

    fun raw(values: ByteArray): Out = apply { bytes += values.toList() }

    fun compactLength(value: Int): Out = apply {
        var rest = value
        while (rest > 0x7F) {
            u8((rest and 0x7F) or 0x80)
            rest = rest ushr 7
        }
        u8(rest)
    }

    fun build(): ByteArray = bytes.toByteArray()
}

private fun handshake(width: Int, height: Int, nameLength: Int = 4): ByteArray = Out()
    .text("RFB 003.008\n")
    .u8(1)
    .u8(1)
    .u32(0)
    .u16(width)
    .u16(height)
    .raw(ByteArray(16))
    .u32(nameLength)
    .raw(ByteArray(nameLength))
    .build()

private fun started(width: Int, height: Int, jpeg: RfbJpegDecoder = RfbJpegDecoder { null }): RfbDecoder =
    RfbDecoder(jpeg).also { it.feed(handshake(width, height)) }
