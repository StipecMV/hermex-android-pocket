package com.uzairansar.hermex.ui.screen

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.uzairansar.hermex.data.screen.screenPixel
import kotlin.math.max
import kotlin.math.min

/**
 * Where the Screen picture is zoomed and panned: the Compose twin of iOS `ScreenCanvas.swift`'s
 * `UIScrollView` (`minimumZoomScale = 1`, `maximumZoomScale = 8`, one finger pans, the last tap
 * is remembered as a fraction and zoomed to while typing). #305.
 */
internal data class ScreenViewport(
    val scale: Float = 1f,
    /** Top-left of the scaled picture from the fitted picture's top-left, in view px. */
    val panX: Float = 0f,
    val panY: Float = 0f,
) {
    /** iOS shows the inset only past `scroll.zoomScale > 1.01` (`ScreenCanvas.swift:199`). */
    val isZoomed: Boolean get() = scale > ZOOMED_SCALE

    companion object {
        const val ZOOMED_SCALE = 1.01f
    }
}

internal object ScreenViewportPolicy {
    const val MIN_SCALE = 1f
    const val MAX_SCALE = 8f

    /**
     * iOS `focusOnLastTap` zooms to a rect of `fitted / 2.5` around the tap
     * (`ScreenCanvas.swift:187-193`), which is a 2.5× scale.
     */
    const val TYPING_SCALE = 2.5f

    /** The fitted picture rect inside the view (letterboxed, the way `ContentScale.Fit` draws). */
    fun fitRect(viewWidth: Float, viewHeight: Float, imageWidth: Int, imageHeight: Int): Rect {
        if (viewWidth <= 0f || viewHeight <= 0f || imageWidth <= 0 || imageHeight <= 0) return Rect.Zero
        val ratio = min(viewWidth / imageWidth, viewHeight / imageHeight)
        val width = imageWidth * ratio
        val height = imageHeight * ratio
        return Rect(
            left = (viewWidth - width) / 2f,
            top = (viewHeight - height) / 2f,
            right = (viewWidth + width) / 2f,
            bottom = (viewHeight + height) / 2f,
        )
    }

    /**
     * Keeps the picture covering the view: a scale in 1..8 and a pan that cannot pull a scaled
     * edge inside the fitted picture (`UIScrollView`'s content offset, `centerPicture`).
     */
    fun clamp(viewport: ScreenViewport, fit: Rect): ScreenViewport {
        val scale = viewport.scale.coerceIn(MIN_SCALE, MAX_SCALE)
        val scaledWidth = fit.width * scale
        val scaledHeight = fit.height * scale
        val panX = if (scaledWidth <= fit.width) {
            0f
        } else {
            viewport.panX.coerceIn(min(fit.width - scaledWidth, 0f), 0f)
        }
        val panY = if (scaledHeight <= fit.height) {
            0f
        } else {
            viewport.panY.coerceIn(min(fit.height - scaledHeight, 0f), 0f)
        }
        return ScreenViewport(scale = scale, panX = panX, panY = panY)
    }

    /** A pinch around [focus] (view px) keeps the picture point under the fingers. */
    fun zoomAround(viewport: ScreenViewport, focus: Offset, factor: Float, fit: Rect): ScreenViewport {
        val scale = (viewport.scale * factor).coerceIn(MIN_SCALE, MAX_SCALE)
        val pointX = (focus.x - fit.left - viewport.panX) / viewport.scale
        val pointY = (focus.y - fit.top - viewport.panY) / viewport.scale
        return clamp(
            ScreenViewport(
                scale = scale,
                panX = focus.x - fit.left - pointX * scale,
                panY = focus.y - fit.top - pointY * scale,
            ),
            fit,
        )
    }

    /** One finger pans the zoomed picture (`scroll.panGestureRecognizer`). */
    fun panBy(viewport: ScreenViewport, dx: Float, dy: Float, fit: Rect): ScreenViewport =
        clamp(viewport.copy(panX = viewport.panX + dx, panY = viewport.panY + dy), fit)

    /**
     * While typing the view stays on the field that was tapped: the picture [fraction] where the
     * last tap landed is put at the centre of the fitted rect at [scale], as iOS
     * `focusOnLastTap` zooms to a `fitted / 2.5` rect around it (`ScreenCanvas.swift:186-194`).
     */
    fun zoomTo(fraction: Offset, scale: Float, fit: Rect): ScreenViewport {
        val zoom = scale.coerceIn(MIN_SCALE, MAX_SCALE)
        val pointX = fraction.x * fit.width
        val pointY = fraction.y * fit.height
        return clamp(
            ScreenViewport(
                scale = zoom,
                panX = fit.width / 2f - pointX * zoom,
                panY = fit.height / 2f - pointY * zoom,
            ),
            fit,
        )
    }

    /** Where a view point lands on the picture as a 0..1 fraction, the twin of `lastTap`. */
    fun fractionAt(point: Offset, viewport: ScreenViewport, fit: Rect): Offset? {
        if (fit.width <= 0f || fit.height <= 0f) return null
        return Offset(
            (point.x - fit.left - viewport.panX) / viewport.scale / fit.width,
            (point.y - fit.top - viewport.panY) / viewport.scale / fit.height,
        )
    }

    /** The framebuffer pixel under a view point, mapped through the zoom and pan (#305). */
    fun screenPixelAt(
        point: Offset,
        viewport: ScreenViewport,
        fit: Rect,
        imageWidth: Int,
        imageHeight: Int,
    ): Pair<Int, Int>? {
        if (fit.width <= 0f || fit.height <= 0f) return null
        return screenPixel(
            x = (point.x - fit.left - viewport.panX) / viewport.scale,
            y = (point.y - fit.top - viewport.panY) / viewport.scale,
            viewWidth = fit.width,
            viewHeight = fit.height,
            width = imageWidth,
            height = imageHeight,
        )
    }

    /** Where the view sits on the picture, as a 0..1 rect, for the zoom inset (`updateInset`). */
    fun visibleFraction(viewport: ScreenViewport, fit: Rect, viewWidth: Float, viewHeight: Float): Rect {
        if (fit.width <= 0f || fit.height <= 0f) return Rect.Zero
        val left = ((0f - fit.left - viewport.panX) / viewport.scale / fit.width).coerceIn(0f, 1f)
        val top = ((0f - fit.top - viewport.panY) / viewport.scale / fit.height).coerceIn(0f, 1f)
        val right = ((viewWidth - fit.left - viewport.panX) / viewport.scale / fit.width).coerceIn(0f, 1f)
        val bottom = ((viewHeight - fit.top - viewport.panY) / viewport.scale / fit.height).coerceIn(0f, 1f)
        return Rect(left, top, max(left, right), max(top, bottom))
    }
}
