package com.uzairansar.hermex.ui.chat

/**
 * Decides whether turn-end git controls belong in the chat transcript.
 *
 * The Settings toggle is combined here with the existing workspace and turn
 * conditions, so every transcript git surface follows the same visibility rule
 * instead of each call site re-deriving it. Mirrors the iOS
 * `ChatGitControlsVisibilityPolicy` from upstream `75211ad0`.
 */
object ChatGitControlsVisibilityPolicy {
    /**
     * The inline Commit control — shown only for git workspaces, once the
     * assistant turn has settled (nothing streaming), and when there is
     * something to commit or a commit is already in flight.
     */
    fun showsInlineCommitButton(
        showsGitControls: Boolean,
        hasRepository: Boolean,
        isStreaming: Boolean,
        latestMessageRole: String?,
        hasCommittableChanges: Boolean,
        isCommitting: Boolean,
    ): Boolean = showsGitControls &&
        hasRepository &&
        !isStreaming &&
        latestMessageRole == ASSISTANT_ROLE &&
        (hasCommittableChanges || isCommitting)

    /**
     * The turn file-changes recap — the same workspace and turn gates as the
     * inline control, without requiring anything left to commit.
     */
    fun showsTurnChangesRecap(
        showsGitControls: Boolean,
        hasRepository: Boolean,
        isStreaming: Boolean,
        latestMessageRole: String?,
    ): Boolean = showsGitControls &&
        hasRepository &&
        !isStreaming &&
        latestMessageRole == ASSISTANT_ROLE

    private const val ASSISTANT_ROLE = "assistant"
}
