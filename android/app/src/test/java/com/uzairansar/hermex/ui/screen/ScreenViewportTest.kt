package com.uzairansar.hermex.ui.screen

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Screen viewport (#305): iOS `ScreenCanvas.swift`'s UIScrollView zoom/pan behaviour, pinned
 * without Compose — fit, clamp, pinch focus, typing zoom to the last tap and the pixel a tap
 * lands on once zoomed.
 */
class ScreenViewportTest {

    private val fit = ScreenViewportPolicy.fitRect(400f, 300f, 800, 600)

    @Test
    fun `the picture is fitted inside the view and letterboxed`() {
        assertEquals(Rect(0f, 0f, 400f, 300f), fit)
        assertEquals(
            Rect(0f, 100f, 400f, 400f),
            ScreenViewportPolicy.fitRect(400f, 500f, 800, 600),
        )
        assertEquals(
            Rect(100f, 0f, 500f, 300f),
            ScreenViewportPolicy.fitRect(600f, 300f, 800, 600),
        )
        assertEquals(Rect.Zero, ScreenViewportPolicy.fitRect(0f, 300f, 800, 600))
    }

    @Test
    fun `scale stays in one to eight and pan never pulls an edge inside the picture`() {
        assertEquals(1f, ScreenViewportPolicy.clamp(ScreenViewport(0.5f), fit).scale)
        assertEquals(8f, ScreenViewportPolicy.clamp(ScreenViewport(20f), fit).scale)

        val zoomed = ScreenViewport(scale = 2f, panX = -300f, panY = -150f)
        assertEquals(zoomed, ScreenViewportPolicy.clamp(zoomed, fit))
        // 2x scale: the scaled picture is 800x600, the pan ranges are -400..0 and -300..0.
        assertEquals(
            ScreenViewport(2f, -400f, -300f),
            ScreenViewportPolicy.clamp(ScreenViewport(2f, -999f, -999f), fit),
        )
        assertEquals(ScreenViewport(2f, 0f, 0f), ScreenViewportPolicy.clamp(ScreenViewport(2f, 50f, 50f), fit))
        assertEquals(ScreenViewport(1f, 0f, 0f), ScreenViewportPolicy.clamp(ScreenViewport(1f, -40f, -40f), fit))
    }

    @Test
    fun `a pinch keeps the picture point under the fingers`() {
        val zoomed = ScreenViewportPolicy.zoomAround(ScreenViewport(), Offset(300f, 150f), 2f, fit)

        assertEquals(2f, zoomed.scale)
        assertEquals(-300f, zoomed.panX)
        assertEquals(-150f, zoomed.panY)
        // The point under the focus is the same picture point before and after.
        assertEquals(
            ScreenViewportPolicy.fractionAt(Offset(300f, 150f), ScreenViewport(), fit),
            ScreenViewportPolicy.fractionAt(Offset(300f, 150f), zoomed, fit),
        )
        // Pinching back to 1x fits the picture again.
        assertEquals(ScreenViewport(), ScreenViewportPolicy.zoomAround(zoomed, Offset(300f, 150f), 0.5f, fit))
    }

    @Test
    fun `one finger pan moves the zoomed picture and clamps at its edges`() {
        val zoomed = ScreenViewport(2f, -100f, -100f)
        val moved = ScreenViewportPolicy.panBy(zoomed, -50f, 30f, fit)
        assertEquals(ScreenViewport(2f, -150f, -70f), moved)
        assertEquals(ScreenViewport(2f, -400f, -300f), ScreenViewportPolicy.panBy(zoomed, -900f, -900f, fit))
    }

    /** Acceptance of #305: a tap on a zoomed picture lands on the framebuffer pixel under it. */
    @Test
    fun `a tap on the zoomed picture lands on its framebuffer pixel`() {
        val fraction = Offset(0.75f, 0.25f)
        val zoomed = ScreenViewportPolicy.zoomTo(fraction, ScreenViewportPolicy.TYPING_SCALE, fit)

        assertEquals(ScreenViewportPolicy.TYPING_SCALE, zoomed.scale)
        // The tapped field sits at the centre of the view.
        assertEquals(fraction, ScreenViewportPolicy.fractionAt(Offset(200f, 150f), zoomed, fit))
        // An 800x600 picture: the fraction (0.75, 0.25) is framebuffer pixel (600, 150).
        assertEquals(
            600 to 150,
            ScreenViewportPolicy.screenPixelAt(Offset(200f, 150f), zoomed, fit, 800, 600),
        )
        // Zoomed in, a few view pixels are a small step of the framebuffer: 205 → (205 + 550) / 2.5 = 302 → 604.
        assertEquals(
            604 to 150,
            ScreenViewportPolicy.screenPixelAt(Offset(205f, 150f), zoomed, fit, 800, 600),
        )
        assertNull(ScreenViewportPolicy.screenPixelAt(Offset(200f, 150f), zoomed, Rect.Zero, 800, 600))
    }

    @Test
    fun `only a zoom past one and a half percent shows the inset`() {
        assertFalse(ScreenViewport().isZoomed)
        assertFalse(ScreenViewport(1.01f).isZoomed)
        assertTrue(ScreenViewport(1.02f).isZoomed)
    }

    @Test
    fun `the inset shows where the view sits on the picture`() {
        val zoomed = ScreenViewport(scale = 2f, panX = -300f, panY = -150f)

        assertEquals(
            Rect(0.375f, 0.25f, 0.875f, 0.75f),
            ScreenViewportPolicy.visibleFraction(zoomed, fit, 400f, 300f),
        )
        assertEquals(Rect(0f, 0f, 1f, 1f), ScreenViewportPolicy.visibleFraction(ScreenViewport(), fit, 400f, 300f))
        assertEquals(Rect.Zero, ScreenViewportPolicy.visibleFraction(zoomed, Rect.Zero, 400f, 300f))
    }
}
