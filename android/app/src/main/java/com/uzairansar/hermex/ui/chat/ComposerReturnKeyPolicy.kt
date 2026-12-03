package com.uzairansar.hermex.ui.chat

/**
 * Settings' Send with Return (iOS `ComposerChipTextView.keyCommands`, #1655): with the
 * preference on, a hardware keyboard's Return does what ⌘↩ does and Shift-Return or
 * Option-Return types a newline. UIKit only routes key commands from a hardware keyboard,
 * so the on-screen keyboard's Return keeps typing newlines; Android's IME actions do not
 * reach this policy either.
 */
enum class ComposerReturnKeyAction {
    /** Send the draft. */
    Send,

    /** Take Return for ourselves and do nothing: an empty or blocked draft must not gain a line. */
    Swallow,

    /** Leave the key to the text field. */
    PassThrough,
}

object ComposerReturnKeyPolicy {
    fun action(
        returnSends: Boolean,
        isReturnKey: Boolean,
        shiftPressed: Boolean,
        altPressed: Boolean,
        canSend: Boolean,
    ): ComposerReturnKeyAction = when {
        !returnSends || !isReturnKey -> ComposerReturnKeyAction.PassThrough
        // ⇧↩ and ⌥↩ stay newline keys, as the settings note promises.
        shiftPressed || altPressed -> ComposerReturnKeyAction.PassThrough
        canSend -> ComposerReturnKeyAction.Send
        else -> ComposerReturnKeyAction.Swallow
    }
}
