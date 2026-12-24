package com.uzairansar.hermex.ui.screen

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The touch panel's gestures (#613): a one-finger drag on the unzoomed picture moves the host
 * pointer to the pixel under the finger instead of scrolling, the zoomed picture still pans, and
 * two fingers keep scrolling the desktop or pinching the picture.
 */
class ScreenTouchPolicyTest {

    @Test
    fun `a one-finger drag on the unzoomed picture moves the pointer to the pixel under the finger`() {
        assertEquals(
            ScreenTouchPolicy.OneFinger.MovePointer(720, 225),
            ScreenTouchPolicy.oneFinger(zoomed = false, delta = Offset(12f, -8f), pixel = 720 to 225),
        )
    }

    @Test
    fun `a drag across the picture maps every position to its framebuffer pixel`() {
        val fit = ScreenViewportPolicy.fitRect(400f, 300f, 800, 600)
        val viewport = ScreenViewport()
        val pixels = listOf(Offset(100f, 75f), Offset(150f, 90f), Offset(200f, 150f)).map { point ->
            val pixel = ScreenViewportPolicy.screenPixelAt(point, viewport, fit, 800, 600)
            ScreenTouchPolicy.oneFinger(zoomed = false, delta = Offset(10f, 10f), pixel = pixel)
        }

        assertEquals(
            listOf(
                ScreenTouchPolicy.OneFinger.MovePointer(200, 150),
                ScreenTouchPolicy.OneFinger.MovePointer(300, 180),
                ScreenTouchPolicy.OneFinger.MovePointer(400, 300),
            ),
            pixels,
        )
    }

    @Test
    fun `a finger outside the picture or standing still sends nothing`() {
        assertEquals(
            ScreenTouchPolicy.OneFinger.None,
            ScreenTouchPolicy.oneFinger(zoomed = false, delta = Offset(3f, 0f), pixel = null),
        )
        assertEquals(
            ScreenTouchPolicy.OneFinger.None,
            ScreenTouchPolicy.oneFinger(zoomed = false, delta = Offset.Zero, pixel = 720 to 225),
        )
    }

    @Test
    fun `one finger pans the zoomed picture instead of moving the pointer`() {
        assertEquals(
            ScreenTouchPolicy.OneFinger.Pan(5f, -4f),
            ScreenTouchPolicy.oneFinger(zoomed = true, delta = Offset(5f, -4f), pixel = 10 to 20),
        )
    }

    @Test
    fun `two fingers scroll the unzoomed desktop and pinch or pan the picture`() {
        assertEquals(
            ScreenTouchPolicy.TwoFinger.Scroll(-30f),
            ScreenTouchPolicy.twoFinger(
                zoomed = false,
                zoom = 1f,
                pan = Offset(2f, -30f),
                focus = Offset(100f, 80f),
            ),
        )
        assertEquals(
            ScreenTouchPolicy.TwoFinger.Picture(focus = Offset(100f, 80f), zoom = 1.5f, pan = Offset.Zero),
            ScreenTouchPolicy.twoFinger(
                zoomed = false,
                zoom = 1.5f,
                pan = Offset.Zero,
                focus = Offset(100f, 80f),
            ),
        )
        assertEquals(
            ScreenTouchPolicy.TwoFinger.Picture(focus = Offset(120f, 90f), zoom = 1f, pan = Offset(4f, 5f)),
            ScreenTouchPolicy.twoFinger(
                zoomed = true,
                zoom = 1f,
                pan = Offset(4f, 5f),
                focus = Offset(120f, 90f),
            ),
        )
        assertEquals(
            ScreenTouchPolicy.TwoFinger.None,
            ScreenTouchPolicy.twoFinger(
                zoomed = false,
                zoom = 1f,
                pan = Offset(10f, 0f),
                focus = Offset(100f, 80f),
            ),
        )
    }
}
