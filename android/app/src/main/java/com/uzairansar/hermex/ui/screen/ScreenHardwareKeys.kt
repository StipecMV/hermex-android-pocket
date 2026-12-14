package com.uzairansar.hermex.ui.screen

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.utf16CodePoint
import com.uzairansar.hermex.data.screen.ScreenKey

/**
 * Maps a hardware keyboard to the screen. Port of iOS `ScreenHardwareKeys`
 * (`Features/Screen/ScreenCanvas.swift:324-373`).
 *
 * Returns null for a key this build does not forward, so the caller leaves it to the system.
 * Android reads the Compose [KeyEvent] (the `nativeKeyEvent` accessor is not public in
 * Compose BOM 2026); shift still picks the character because `utf16CodePoint` follows the
 * native event's meta state, and a control/alt/meta chord reports no code point, which
 * `ScreenKey.typing` rejects — the same not-forwarded outcome iOS gets for chords it
 * cannot type.
 */
internal fun screenHardwareKey(event: KeyEvent): ScreenKey? =
    screenHardwareKey(
        key = event.key,
        chorded = event.isCtrlPressed || event.isAltPressed || event.isMetaPressed,
        codePoint = event.utf16CodePoint,
    )

/** The pure mapper behind [screenHardwareKey]: the key table, testable without a native event. */
internal fun screenHardwareKey(key: Key, chorded: Boolean, codePoint: Int): ScreenKey? = when (key) {
    Key.Escape -> ScreenKey.Escape
    Key.Tab -> ScreenKey.Tab
    Key.Enter, Key.NumPadEnter -> ScreenKey.Enter
    Key.Backspace -> ScreenKey.Backspace
    Key.Delete -> ScreenKey.Delete
    Key.DirectionLeft -> ScreenKey.Left
    Key.DirectionRight -> ScreenKey.Right
    Key.DirectionUp -> ScreenKey.Up
    Key.DirectionDown -> ScreenKey.Down
    Key.MoveHome -> ScreenKey.Home
    Key.MoveEnd -> ScreenKey.End
    Key.PageUp -> ScreenKey.PageUp
    Key.PageDown -> ScreenKey.PageDown
    Key.ShiftLeft, Key.ShiftRight -> ScreenKey.Shift
    Key.CtrlLeft, Key.CtrlRight -> ScreenKey.Control
    Key.AltLeft, Key.AltRight -> ScreenKey.Option
    Key.MetaLeft, Key.MetaRight -> ScreenKey.Command
    Key.F1 -> ScreenKey.function(1)
    Key.F2 -> ScreenKey.function(2)
    Key.F3 -> ScreenKey.function(3)
    Key.F4 -> ScreenKey.function(4)
    Key.F5 -> ScreenKey.function(5)
    Key.F6 -> ScreenKey.function(6)
    Key.F7 -> ScreenKey.function(7)
    Key.F8 -> ScreenKey.function(8)
    Key.F9 -> ScreenKey.function(9)
    Key.F10 -> ScreenKey.function(10)
    Key.F11 -> ScreenKey.function(11)
    Key.F12 -> ScreenKey.function(12)
    else -> if (chorded && codePoint == 0) {
        null
    } else {
        ScreenKey.typing(codePoint)
    }
}
