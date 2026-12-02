package com.uzairansar.hermex.ui.sessions

import com.uzairansar.hermex.core.model.SessionSummary

/**
 * What a row's agent run is doing right now, or `null` while nothing is pending.
 *
 * iOS `SessionRowAttentionState` (`SessionRowView.swift:459`): the screen that polls the
 * server supplies the resolved value; a screen that does not poll still shows [Working]
 * for a streaming row through [resolve].
 */
enum class SessionRowAttentionState {
    Approval,
    Input,
    Working,
    ;

    /** The badge the row shows in its trailing slot. */
    val title: String
        get() = when (this) {
            Approval -> "Approval"
            Input -> "Input"
            Working -> "Working"
        }

    /** What a screen reader announces (iOS `accessibilityLabel`). */
    val accessibilityLabel: String
        get() = when (this) {
            Approval -> "Waiting for approval"
            Input -> "Needs input"
            Working -> "Working"
        }
}

/**
 * Precedence: approval → input → working → nothing. Pure by design — the caller decides
 * which sessions are worth asking the server about, so a pending flag on a session that
 * the list does not call streaming still resolves here (iOS `SessionRowAttentionState.resolve`).
 */
fun resolveAttentionState(
    isStreaming: Boolean,
    hasPendingApproval: Boolean,
    hasPendingClarification: Boolean,
): SessionRowAttentionState? = when {
    hasPendingApproval -> SessionRowAttentionState.Approval
    hasPendingClarification -> SessionRowAttentionState.Input
    isStreaming -> SessionRowAttentionState.Working
    else -> null
}

/** Whether a row's run is still live (iOS `SessionRowView.isActiveStreaming`). */
internal val SessionSummary.isActiveStreaming: Boolean
    get() = isStreaming == true || !activeStreamId.isNullOrBlank()

/**
 * The state the session alone can report, for screens that do not poll the server.
 * Cached rows keep whatever stream flag they were captured with, so the caller passes
 * [isViewingCachedData] and gets nothing back rather than a stale "working" row.
 */
internal fun SessionSummary.selfResolvedAttentionState(isViewingCachedData: Boolean): SessionRowAttentionState? {
    if (isViewingCachedData) return null
    return resolveAttentionState(
        isStreaming = isActiveStreaming,
        hasPendingApproval = false,
        hasPendingClarification = false,
    )
}
