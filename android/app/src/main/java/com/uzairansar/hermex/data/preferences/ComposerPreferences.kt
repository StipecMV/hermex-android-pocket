package com.uzairansar.hermex.data.preferences

/**
 * iOS `SessionChatPreferences.CompletionPosition`: where the transcript sits when a
 * response completes. Device-local, stored under `sessionChat.completionPosition`.
 */
enum class CompletionPosition(val storageValue: String, val title: String) {
    Latest("latest", "Keep at latest content"),
    Beginning("beginning", "Show beginning of completed response"),
    ;

    companion object {
        fun fromStorageValue(value: String?): CompletionPosition =
            entries.firstOrNull { it.storageValue == value } ?: Latest
    }
}

/**
 * Device-local composer choices iOS keeps in `SessionChatPreferences`
 * (`SettingsAppPages.swift:8-9` and `ChatComposerSendGate.swift:235`). Both toggles are
 * off by default, like iOS; the completion position defaults to latest.
 */
data class ComposerPreferences(
    /** Settings' "Dismiss keyboard after sending". */
    val dismissKeyboardAfterSend: Boolean = false,
    /** Settings' "Send with Return" for a hardware keyboard. */
    val returnSends: Boolean = false,
    /** Settings' "Prompt Cache Timer" (iOS `showsPromptCacheTimerKey`, #1919), off by default. */
    val showsPromptCacheTimer: Boolean = false,
    /** Settings' "Position after response completes". */
    val completionPosition: CompletionPosition = CompletionPosition.Latest,
)
