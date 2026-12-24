package com.uzairansar.hermex.ui.chat

/**
 * Whether the transcript area draws the full-page load failure ("Could Not Load Messages") or a
 * composer error stays a banner (#612).
 *
 * Only a transcript load that failed with nothing to show takes over the screen. An action error
 * on an empty chat — a refused Fast switch, a model pick the host declined — leaves the
 * transcript alone and reads as the composer's notice line instead.
 */
internal object ChatTranscriptErrorPolicy {
    fun shows(state: ChatUiState): Boolean =
        !state.isLoading &&
            state.messages.isEmpty() &&
            state.pendingClarification == null &&
            state.transcriptLoadFailed &&
            !state.error.isNullOrBlank()
}
