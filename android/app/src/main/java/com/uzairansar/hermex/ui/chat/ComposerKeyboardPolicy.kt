package com.uzairansar.hermex.ui.chat

/**
 * The Return key's meaning in the composer, as Settings → Composer's "Send with Return" sets it
 * (iOS `SessionChatPreferences.returnSendsKey`, #1655).
 *
 * iOS registers the Return command even while Send is unavailable, so Return on an empty or
 * blocked draft does nothing rather than typing a newline; Shift-Return and Option-Return stay
 * new lines. [consumesReturn] mirrors that: the key is always taken when the preference is on,
 * and [shouldSend] only decides whether taking it sends.
 */
object ComposerKeyboardPolicy {
    /** The keys the composer distinguishes; anything else is left to the text field. */
    enum class ReturnKey { Enter, Other }

    /** True when the composer takes Return for itself instead of inserting a newline. */
    fun consumesReturn(
        returnSends: Boolean,
        key: ReturnKey,
        shiftPressed: Boolean,
        altPressed: Boolean,
    ): Boolean = returnSends && key == ReturnKey.Enter && !shiftPressed && !altPressed

    /** True when a consumed Return should send: the same gate the Send button uses. */
    fun shouldSend(
        returnSends: Boolean,
        key: ReturnKey,
        shiftPressed: Boolean,
        altPressed: Boolean,
        canSend: Boolean,
    ): Boolean = canSend && consumesReturn(returnSends, key, shiftPressed, altPressed)
}
