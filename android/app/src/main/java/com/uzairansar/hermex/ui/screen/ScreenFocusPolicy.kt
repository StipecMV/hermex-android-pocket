package com.uzairansar.hermex.ui.screen

/**
 * Whether the picture is the Screen's hardware-key owner. Port of iOS `ScreenKeyField`, which is
 * the first responder by construction and forwards presses to `ScreenHardwareKeys.forward`
 * (`Features/Screen/ScreenCanvas.swift:265-373`).
 *
 * Android delivers key events only to a focused node, so the picture asks for focus while this
 * phone controls the screen. [isTyping] is the typing field's state: it only occurs under control,
 * and the picture keeps ownership through it. Presses the mapper does not know are still left to
 * the system by `onKeyEvent` returning false.
 */
internal object ScreenFocusPolicy {
    fun keyOwnerActive(isControlling: Boolean, isTyping: Boolean): Boolean =
        isControlling || isTyping
}
