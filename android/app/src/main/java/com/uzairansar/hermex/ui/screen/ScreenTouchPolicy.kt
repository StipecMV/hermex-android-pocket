package com.uzairansar.hermex.ui.screen

import androidx.compose.ui.geometry.Offset

/**
 * What fingers do on the picture, the Compose twin of iOS's canvas recognisers
 * (`ScreenCanvas.swift:215-246`): one finger pans the zoomed picture and otherwise is the
 * touch panel's pointer, moving the host's pointer to the pixel under the finger (#613); two
 * fingers scroll the desktop when not zoomed and pinch to zoom the picture.
 */
internal object ScreenTouchPolicy {

    sealed interface OneFinger {
        /** A finger on the unzoomed picture moves the host pointer to this framebuffer pixel. */
        data class MovePointer(val x: Int, val y: Int) : OneFinger

        /** A finger on the zoomed picture pans the view by this view-pixel delta. */
        data class Pan(val dx: Float, val dy: Float) : OneFinger

        data object None : OneFinger
    }

    /**
     * What one moving finger does. [pixel] is the framebuffer pixel under the finger, mapped
     * through the zoom and pan; null when the finger is outside the picture.
     */
    fun oneFinger(zoomed: Boolean, delta: Offset, pixel: Pair<Int, Int>?): OneFinger = when {
        delta == Offset.Zero -> OneFinger.None
        zoomed -> OneFinger.Pan(delta.x, delta.y)
        pixel != null -> OneFinger.MovePointer(pixel.first, pixel.second)
        else -> OneFinger.None
    }

    sealed interface TwoFinger {
        /** A pinch zooms around [focus] by [zoom] and/or pans the zoomed picture by [pan]. */
        data class Picture(val focus: Offset, val zoom: Float, val pan: Offset) : TwoFinger

        /** Two fingers on the unzoomed picture scroll the desktop by [dy] view px. */
        data class Scroll(val dy: Float) : TwoFinger

        data object None : TwoFinger
    }

    fun twoFinger(zoomed: Boolean, zoom: Float, pan: Offset, focus: Offset): TwoFinger = when {
        zoomed || zoom != 1f -> TwoFinger.Picture(focus, zoom, pan)
        pan.y != 0f -> TwoFinger.Scroll(pan.y)
        else -> TwoFinger.None
    }
}
