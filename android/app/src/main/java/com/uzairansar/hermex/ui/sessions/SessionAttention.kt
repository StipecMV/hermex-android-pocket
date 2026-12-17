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

/** How often the sessions screen re-probes a running row (iOS `ActiveSessionMonitorTaskID.pollInterval`). */
internal const val AttentionPollIntervalMillis: Long = 3_000L

/** How often a chat covering the list re-reads `session.active_list` (iOS `hermes.statusPollInterval`). */
internal const val CoverPollIntervalMillis: Long = 5_000L

/** True when this row is one of the chats currently covering the list. */
internal fun SessionSummary.isChatIn(keys: Set<String>): Boolean =
    keys.contains(stableId) ||
        sessionId?.let(keys::contains) == true ||
        hermes?.lineageRoot?.let(keys::contains) == true

/**
 * Another listed chat waiting for the user (approval or input), for the cross-chat
 * "<chat> needs you" banner (iOS `SessionListViewModel.sessionNeedingYou(excluding:)`, #1874).
 * Stale attention states show nothing, and the open chat's own keys are excluded.
 */
internal fun needsYouSession(
    sessions: List<SessionSummary>,
    attentionStates: Map<String, SessionRowAttentionState>,
    excluding: Set<String>,
): SessionSummary? = sessions.firstOrNull { session ->
    val id = session.sessionId?.takeIf { it.isNotBlank() } ?: return@firstOrNull false
    val state = attentionStates[id] ?: return@firstOrNull false
    state != SessionRowAttentionState.Working && !session.isChatIn(excluding) && session.archived != true
}

/**
 * One streaming row's two pending probes. `null` is a failed probe — not evidence that nothing
 * is pending — so the merge keeps what the last successful tick knew.
 */
internal data class AttentionProbeResult(
    val sessionId: String,
    val hasPendingApproval: Boolean?,
    val hasPendingClarification: Boolean?,
)

/**
 * The states one probe pass yields for the list (iOS `refreshAttentionStates`,
 * `SessionListViewModel.swift:803`).
 *
 * Only a row the server still reports streaming is asked, so the result carries exactly those
 * rows: a reload that ends a stream drops the entry. A failed approval probe keeps a previous
 * `Approval`; a failed clarification probe keeps a previous `Input`. The previous map is
 * returned unchanged when nothing moved, so rows and the "Needs you" split don't churn.
 */
internal fun mergeAttentionStates(
    streaming: List<SessionSummary>,
    previous: Map<String, SessionRowAttentionState>,
    probes: List<AttentionProbeResult>,
): Map<String, SessionRowAttentionState> {
    val probeById = probes.associateBy { it.sessionId }
    val merged = LinkedHashMap<String, SessionRowAttentionState>()
    for (session in streaming) {
        val sessionId = session.sessionId?.takeIf { it.isNotBlank() } ?: continue
        val probe = probeById[sessionId] ?: continue
        val prior = previous[sessionId]
        val hasPendingApproval = probe.hasPendingApproval ?: (prior == SessionRowAttentionState.Approval)
        val hasPendingClarification = probe.hasPendingClarification ?: (prior == SessionRowAttentionState.Input)
        val state = resolveAttentionState(
            isStreaming = session.isActiveStreaming,
            hasPendingApproval = hasPendingApproval,
            hasPendingClarification = hasPendingClarification,
        ) ?: continue
        merged[sessionId] = state
    }
    return if (merged == previous) previous else merged
}
