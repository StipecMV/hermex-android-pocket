package com.uzairansar.hermex.ui.chat

/**
 * Settings' Send with Return (iOS `ComposerChipTextView`, #1655): with the preference on,
 * Return sends the draft instead of typing a newline, on a hardware keyboard and on the
 * on-screen keyboard (iOS `returnKeyType = .send` + `insertText` override, #1799).
 *
 * On Android the hardware keyboard's Return reaches [action] through `onPreviewKeyEvent`, while
 * the on-screen keyboard's Return is the IME action [imeAction] names: `Send` makes the soft
 * keyboard show its send key and dispatch `onSend`, `Default` keeps it a newline key. Shift-Return
 * and Alt-Return stay newline keys on a hardware keyboard, as the settings note promises.
 */
enum class ComposerReturnKeyAction {
    /** Send the draft. */
    Send,

    /** Take Return for ourselves and do nothing: an empty or blocked draft must not gain a line. */
    Swallow,

    /** Leave the key to the text field. */
    PassThrough,
}

/** The on-screen keyboard's Return key for the composer (iOS `returnKeyType`.send / .default). */
enum class ComposerImeAction {
    Default,
    Send,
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

    /** What to ask the on-screen keyboard's Return key to do (iOS `returnKeyType`, #1799). */
    fun imeAction(returnSends: Boolean): ComposerImeAction =
        if (returnSends) ComposerImeAction.Send else ComposerImeAction.Default
}
