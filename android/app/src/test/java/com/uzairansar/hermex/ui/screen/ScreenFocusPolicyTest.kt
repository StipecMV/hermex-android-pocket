package com.uzairansar.hermex.ui.screen

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The picture asks for focus so hardware keys reach `onKeyEvent` (`ScreenCanvas.swift:265-373`,
 * where iOS's `ScreenKeyField` is the first responder by construction). Without a focus owner the
 * key handler at the ScreenRoute seam is dead; this pins the active states and, as importantly,
 * the inactive one so a screen this phone does not control never collects keystrokes.
 */
class ScreenFocusPolicyTest {

    @Test
    fun `the picture owns hardware keys while this phone controls the screen`() {
        assertTrue(ScreenFocusPolicy.keyOwnerActive(isControlling = true, isTyping = false))
        assertTrue(ScreenFocusPolicy.keyOwnerActive(isControlling = true, isTyping = true))
    }

    @Test
    fun `an open typing field keeps the key owner active`() {
        assertTrue(ScreenFocusPolicy.keyOwnerActive(isControlling = false, isTyping = true))
    }

    @Test
    fun `a screen this phone does not control holds no key owner`() {
        assertFalse(ScreenFocusPolicy.keyOwnerActive(isControlling = false, isTyping = false))
    }
}
