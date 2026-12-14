package com.uzairansar.hermex.ui.screen

import androidx.compose.ui.input.key.Key
import com.uzairansar.hermex.data.screen.ScreenKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The hardware-key table of `ScreenHardwareKeys.kt` (#306), ported from iOS `ScreenCanvas.swift`
 * 324-373. iOS has no direct test for its table either; this pins the mapper through its pure
 * half (a Compose `KeyEvent` needs a native Android event).
 */
class ScreenHardwareKeysTest {

    @Test
    fun `special keys map to their X keysyms`() {
        assertEquals(ScreenKey.Escape, screenHardwareKey(Key.Escape, chorded = false, codePoint = 0))
        assertEquals(ScreenKey.Tab, screenHardwareKey(Key.Tab, chorded = false, codePoint = 0))
        assertEquals(ScreenKey.Enter, screenHardwareKey(Key.NumPadEnter, chorded = false, codePoint = 0))
        assertEquals(ScreenKey.Backspace, screenHardwareKey(Key.Backspace, chorded = false, codePoint = 0))
        assertEquals(ScreenKey.Delete, screenHardwareKey(Key.Delete, chorded = false, codePoint = 0))
        assertEquals(ScreenKey.Left, screenHardwareKey(Key.DirectionLeft, chorded = false, codePoint = 0))
        assertEquals(ScreenKey.PageDown, screenHardwareKey(Key.PageDown, chorded = false, codePoint = 0))
        assertEquals(ScreenKey.Shift, screenHardwareKey(Key.ShiftRight, chorded = false, codePoint = 0))
        assertEquals(ScreenKey.Control, screenHardwareKey(Key.CtrlLeft, chorded = false, codePoint = 0))
        assertEquals(ScreenKey.Option, screenHardwareKey(Key.AltRight, chorded = false, codePoint = 0))
        assertEquals(ScreenKey.Command, screenHardwareKey(Key.MetaRight, chorded = false, codePoint = 0))
        assertEquals(ScreenKey.function(1), screenHardwareKey(Key.F1, chorded = false, codePoint = 0))
        assertEquals(ScreenKey.function(12), screenHardwareKey(Key.F12, chorded = false, codePoint = 0))
    }

    @Test
    fun `a printable key types its code point`() {
        assertEquals(ScreenKey(0x61), screenHardwareKey(Key.A, chorded = false, codePoint = 0x61))
        // Shift picks the character in the code point, not in the table.
        assertEquals(ScreenKey(0x41), screenHardwareKey(Key.A, chorded = false, codePoint = 0x41))
        assertEquals(ScreenKey.Enter, screenHardwareKey(Key.A, chorded = false, codePoint = 0x0A))
    }

    @Test
    fun `a chord that reports no code point is not forwarded`() {
        assertNull(screenHardwareKey(Key.A, chorded = true, codePoint = 0))
    }
}
