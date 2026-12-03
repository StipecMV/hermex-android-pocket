package com.uzairansar.hermex.data.preferences

/**
 * Device-local composer choices iOS keeps in `SessionChatPreferences`
 * (`SettingsAppPages.swift:8-9`). Both are off by default, like iOS.
 */
data class ComposerPreferences(
    /** Settings' "Dismiss keyboard after sending". */
    val dismissKeyboardAfterSend: Boolean = false,
    /** Settings' "Send with Return" for a hardware keyboard. */
    val returnSends: Boolean = false,
)
