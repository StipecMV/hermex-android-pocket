package com.uzairansar.hermex.ui.screen

import android.view.KeyEvent
import com.uzairansar.hermex.data.screen.ScreenKey

/**
 * Maps a hardware keyboard to the screen. Port of iOS `ScreenHardwareKeys`
 * (`Features/Screen/ScreenCanvas.swift:324-373`).
 *
 * Returns null for a key this build does not forward, so the caller leaves it to the system.
 */
internal fun screenHardwareKey(event: KeyEvent): ScreenKey? = when (event.keyCode) {
    KeyEvent.KEYCODE_ESCAPE -> ScreenKey.Escape
    KeyEvent.KEYCODE_TAB -> ScreenKey.Tab
    KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> ScreenKey.Enter
    KeyEvent.KEYCODE_DEL -> ScreenKey.Backspace
    KeyEvent.KEYCODE_FORWARD_DEL -> ScreenKey.Delete
    KeyEvent.KEYCODE_DPAD_LEFT -> ScreenKey.Left
    KeyEvent.KEYCODE_DPAD_RIGHT -> ScreenKey.Right
    KeyEvent.KEYCODE_DPAD_UP -> ScreenKey.Up
    KeyEvent.KEYCODE_DPAD_DOWN -> ScreenKey.Down
    KeyEvent.KEYCODE_MOVE_HOME -> ScreenKey.Home
    KeyEvent.KEYCODE_MOVE_END -> ScreenKey.End
    KeyEvent.KEYCODE_PAGE_UP -> ScreenKey.PageUp
    KeyEvent.KEYCODE_PAGE_DOWN -> ScreenKey.PageDown
    KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT -> ScreenKey.Shift
    KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_CTRL_RIGHT -> ScreenKey.Control
    KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_ALT_RIGHT -> ScreenKey.Option
    KeyEvent.KEYCODE_META_LEFT, KeyEvent.KEYCODE_META_RIGHT -> ScreenKey.Command
    KeyEvent.KEYCODE_F1 -> ScreenKey.function(1)
    KeyEvent.KEYCODE_F2 -> ScreenKey.function(2)
    KeyEvent.KEYCODE_F3 -> ScreenKey.function(3)
    KeyEvent.KEYCODE_F4 -> ScreenKey.function(4)
    KeyEvent.KEYCODE_F5 -> ScreenKey.function(5)
    KeyEvent.KEYCODE_F6 -> ScreenKey.function(6)
    KeyEvent.KEYCODE_F7 -> ScreenKey.function(7)
    KeyEvent.KEYCODE_F8 -> ScreenKey.function(8)
    KeyEvent.KEYCODE_F9 -> ScreenKey.function(9)
    KeyEvent.KEYCODE_F10 -> ScreenKey.function(10)
    KeyEvent.KEYCODE_F11 -> ScreenKey.function(11)
    KeyEvent.KEYCODE_F12 -> ScreenKey.function(12)
    else -> {
        // Shift picks the character itself; with Control, Option or Command the key is what counts.
        val meta = event.metaState
        val chorded = meta and (KeyEvent.META_CTRL_MASK or KeyEvent.META_ALT_MASK or KeyEvent.META_META_MASK) != 0
        val text = if (chorded) event.displayLabel?.toString() else event.characters
        screenKeyFromCharacters(text)
    }
}
