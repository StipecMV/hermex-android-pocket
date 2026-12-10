package com.uzairansar.hermex.data.screen

/**
 * A key the screen understands, as an X keysym: what RFB's KeyEvent carries whatever the host is.
 *
 * Port of iOS `ScreenKey` (`Features/Screen/ScreenInput.swift:4-41`).
 */
internal data class ScreenKey(val keysym: Int) {

    /** One typed scalar: Latin-1 as itself, anything else in the Unicode keysym range. Line
     * breaks and tabs are the keys that make them. A control character has no key: null. */
    companion object {
        val Escape = ScreenKey(0xFF1B)
        val Tab = ScreenKey(0xFF09)
        val Enter = ScreenKey(0xFF0D)
        val Backspace = ScreenKey(0xFF08)
        val Delete = ScreenKey(0xFFFF)
        val Left = ScreenKey(0xFF51)
        val Up = ScreenKey(0xFF52)
        val Right = ScreenKey(0xFF53)
        val Down = ScreenKey(0xFF54)
        val Home = ScreenKey(0xFF50)
        val End = ScreenKey(0xFF57)
        val PageUp = ScreenKey(0xFF55)
        val PageDown = ScreenKey(0xFF56)
        val Shift = ScreenKey(0xFFE1)
        val Control = ScreenKey(0xFFE3)
        val Option = ScreenKey(0xFFE9)
        val Command = ScreenKey(0xFFEB)

        fun function(number: Int): ScreenKey = ScreenKey(0xFFBE + number - 1)

        fun typing(codePoint: Int): ScreenKey? = when (codePoint) {
            0x0A, 0x0D -> Enter
            0x09 -> Tab
            in 0x20..0x7E, in 0xA0..0xFF -> ScreenKey(codePoint)
            else -> if (codePoint >= 0x100) ScreenKey(0x0100_0000 or codePoint) else null
        }

        /** The first scalar of [text] typed, as `ScreenKey.init(typing:)` would (`ScreenInput.swift:25-38`). */
        fun typingFirst(text: String): ScreenKey? {
            if (text.isEmpty()) return null
            val codePoint = Character.codePointAt(text, 0)
            return typing(codePoint)
        }
    }
}

/** The bit each button has in a PointerEvent's mask (`ScreenInput.swift:44-53`). */
internal object RfbButton {
    const val Left: Int = 1
    const val Right: Int = 1 shl 2
    const val WheelUp: Int = 1 shl 3
    const val WheelDown: Int = 1 shl 4
}

/**
 * RFB's input messages, in the bytes the server's filter frames
 * (`ScreenInput.swift:55-66`).
 */
internal object RfbInputMessage {
    fun pointer(x: Int, y: Int, buttons: Int): ByteArray = byteArrayOf(
        5,
        buttons.toByte(),
        (x shr 8 and 0xFF).toByte(),
        (x and 0xFF).toByte(),
        (y shr 8 and 0xFF).toByte(),
        (y and 0xFF).toByte(),
    )

    fun key(key: ScreenKey, down: Boolean): ByteArray = byteArrayOf(
        4,
        if (down) 1 else 0,
        0,
        0,
        (key.keysym shr 24).toByte(),
        (key.keysym shr 16 and 0xFF).toByte(),
        (key.keysym shr 8 and 0xFF).toByte(),
        (key.keysym and 0xFF).toByte(),
    )
}

/**
 * Input waiting for the socket, in order. A pointer move replaces a move still waiting with the
 * same buttons, and whatever piled up during a send goes out as one frame, so a fast finger on a
 * slow link falls behind by one position rather than by a queue. Keys and clicks are never dropped.
 *
 * Port of iOS `ScreenInputQueue` (`ScreenInput.swift:68-105`).
 */
internal class ScreenInputQueue {
    private sealed interface Item {
        data class Pointer(val x: Int, val y: Int, val buttons: Int) : Item
        data class Other(val message: ByteArray) : Item
    }

    private val items = mutableListOf<Item>()

    val isEmpty: Boolean get() = items.isEmpty()

    fun movePointer(x: Int, y: Int, buttons: Int) {
        val last = items.lastOrNull()
        if (last is Item.Pointer && last.buttons == buttons) items.removeAt(items.lastIndex)
        items += Item.Pointer(x, y, buttons)
    }

    /** A click or key, which must keep its place after the moves before it. */
    fun append(message: ByteArray) {
        items += Item.Other(message)
    }

    fun drain(): ByteArray {
        val out = mutableListOf<Byte>()
        for (item in items) {
            when (item) {
                is Item.Pointer -> out += RfbInputMessage.pointer(item.x, item.y, item.buttons).toList()
                is Item.Other -> out += item.message.toList()
            }
        }
        items.clear()
        return out.toByteArray()
    }
}

/**
 * What a picture point means on the screen: `point` in a view `viewSize` big showing all of a
 * `width` by `height` framebuffer, as a framebuffer pixel, kept on the picture
 * (`ScreenInput.swift:107-116`).
 */
internal fun screenPixel(x: Float, y: Float, viewWidth: Float, viewHeight: Float, width: Int, height: Int): Pair<Int, Int>? {
    if (viewWidth <= 0f || viewHeight <= 0f || width <= 0 || height <= 0) return null
    val px = (x / viewWidth * width).toInt().coerceIn(0, width - 1)
    val py = (y / viewHeight * height).toInt().coerceIn(0, height - 1)
    return px to py
}

/**
 * Turns vertical finger travel into wheel clicks. Fingers moving up push the content up, which
 * is the wheel going down, as on a trackpad (`ScreenCanvas.swift:250-263`, `pointsPerClick = 24`).
 */
internal object ScreenWheel {
    const val POINTS_PER_CLICK = 24f

    /** Spends whole clicks out of [travel]; returns the remaining travel. */
    fun spend(travel: Float, click: (Int) -> Unit): Float {
        var remaining = travel
        while (kotlin.math.abs(remaining) >= POINTS_PER_CLICK) {
            if (remaining < 0) {
                click(RfbButton.WheelDown)
                remaining += POINTS_PER_CLICK
            } else {
                click(RfbButton.WheelUp)
                remaining -= POINTS_PER_CLICK
            }
        }
        return remaining
    }
}
