package com.uzairansar.hermex.data.screen

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * iOS `ScreenSessionTests.swift` input cases (#306): the queue coalescing, the keysym mapping and
 * the picture-to-framebuffer pixel are ported as they are in `ScreenInput.swift`; the input slice
 * landed in PR #294 with no test of its own.
 */
class ScreenInputTest {

    /** iOS `testPointerMovesCoalesceButClicksKeepTheirPlace`: a fast finger falls behind by one position. */
    @Test
    fun `pointer moves coalesce but clicks keep their place`() {
        val queue = ScreenInputQueue()
        queue.movePointer(1, 1, 0)
        queue.movePointer(2, 2, 0)
        queue.append(RfbInputMessage.pointer(2, 2, RfbButton.Left))
        queue.movePointer(3, 3, 0)

        assertArrayEquals(
            RfbInputMessage.pointer(2, 2, 0) +
                RfbInputMessage.pointer(2, 2, RfbButton.Left) +
                RfbInputMessage.pointer(3, 3, 0),
            queue.drain(),
        )
        assertTrue(queue.isEmpty)
    }

    /** iOS `testTypedScalarsBecomeKeysyms`. */
    @Test
    fun `typed scalars become keysyms`() {
        assertEquals(ScreenKey(0x61), ScreenKey.typing(0x61))
        assertEquals(ScreenKey(0xE9), ScreenKey.typing(0xE9))
        assertEquals(ScreenKey(0x0100_20AC), ScreenKey.typing(0x20AC))
        assertEquals(ScreenKey.Enter, ScreenKey.typing('\n'.code))
        assertEquals(ScreenKey.Tab, ScreenKey.typing('\t'.code))
        assertNull(ScreenKey.typing(0x07))
    }

    @Test
    fun `the first scalar of typed text is the key`() {
        assertEquals(ScreenKey(0x61), ScreenKey.typingFirst("abc"))
        assertEquals(ScreenKey(0x0100_20AC), ScreenKey.typingFirst("\u20AC"))
        assertNull(ScreenKey.typingFirst(""))
    }

    /** iOS `testAPicturePointMapsToAFramebufferPixelKeptOnThePicture`. */
    @Test
    fun `a picture point maps to a framebuffer pixel kept on the picture`() {
        assertEquals(
            720 to 225,
            screenPixel(x = 195f, y = 61f, viewWidth = 390f, viewHeight = 244f, width = 1440, height = 900),
        )
        // A point outside the picture stays on its edge.
        assertEquals(
            1439 to 0,
            screenPixel(x = 500f, y = -5f, viewWidth = 390f, viewHeight = 244f, width = 1440, height = 900),
        )
        assertNull(screenPixel(x = 1f, y = 1f, viewWidth = 0f, viewHeight = 244f, width = 1440, height = 900))
    }

    @Test
    fun `wheel clicks are whole steps of travel`() {
        val buttons = mutableListOf<Int>()
        val remaining = ScreenWheel.spend(ScreenWheel.POINTS_PER_CLICK * 2.5f) { buttons += it }

        assertEquals(listOf(RfbButton.WheelUp, RfbButton.WheelUp), buttons)
        assertEquals(ScreenWheel.POINTS_PER_CLICK * 0.5f, remaining, 0.0001f)
    }
}
