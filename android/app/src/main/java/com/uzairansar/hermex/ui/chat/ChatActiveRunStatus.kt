package com.uzairansar.hermex.ui.chat

import kotlin.math.max

/**
 * The run-status pill above the composer, shown while the transcript is scrolled away from its
 * bottom, ported from iOS `ChatActiveRunStatusView.swift` / `ChatActiveRunStatusPolicy` /
 * `ChatActiveRunStatusPresentation` / `ChatWorkingElapsedFormatter` (`fcafd000`, #904).
 *
 * It never animates: a static dot marks it, and an active run's elapsed time ticks once a second
 * in the composable that draws the label, so the tick re-renders nothing else and stops when the
 * pill hides. Only an active run keeps its start: every other kind drops it, so only an active run
 * counts.
 */

/** What the pill says, one label and one spoken label per kind (the iOS `ChatActiveRunStatusKind`). */
internal enum class ChatActiveRunStatusKind(val labelKey: String, val accessibilityKey: String) {
    Starting("Starting response", "Hermes is starting a response"),
    Active("Hermes is working", "Hermes is working on the response"),
    Checking("Checking stream", "Hermes is checking the response stream"),
    Reconnecting("Reconnecting stream", "Hermes is reconnecting the response stream"),
    WaitingForNetwork("Waiting for network", "Hermes is waiting for the network to return"),
    Stopping("Stopping response", "Hermes is stopping the response"),
    WaitingForUser("Waiting for you", "Waiting for your answer"),
}

/**
 * The label key of the status pill for [kind] at [elapsed] (#647): an active run reads the
 * transcript working row's own copy ("Working for %@" / "Compacting context · %@"), every other
 * kind its single label. The pill is the only working indicator since #647.
 */
internal fun chatActiveRunStatusLabelKey(
    kind: ChatActiveRunStatusKind,
    hasElapsed: Boolean,
    isCompacting: Boolean,
): String = when {
    kind == ChatActiveRunStatusKind.Active && hasElapsed && isCompacting -> ChatWorkingRowLabel.compactingKey
    kind == ChatActiveRunStatusKind.Active && hasElapsed -> ChatWorkingRowLabel.workingKey
    else -> kind.labelKey
}

/**
 * The pill's state. [startedAtMillis] is the start of the active run, or null when the pill shows
 * no time: only [ChatActiveRunStatusKind.Active] keeps it, so only an active run ticks.
 */
internal data class ChatActiveRunStatusPresentation(
    val kind: ChatActiveRunStatusKind,
    val startedAtMillis: Long? = null,
    /** The host is compacting the session's context (#1734); only an active run keeps it. */
    val isCompacting: Boolean = false,
)

internal object ChatActiveRunStatusPolicy {
    /**
     * The pill's state while the transcript is scrolled away from its bottom, or null when it
     * hides. [activeRunStartedAtMillis] is the stream coordinator's start, so the pill counts from
     * the same instant the transcript's "Working for" row does (iOS `ChatWorkingRowPolicy`).
     * [isWaitingForUser] is a Hermes session parked on a host request.
     *
     * Android's [ActiveStreamRecoveryState] has no `waitingForNetwork`: its offline handling lives
     * in the stream recovery service instead, so [ChatActiveRunStatusKind.WaitingForNetwork] is
     * kept for label parity but never produced (android-notes row 27).
     */
    fun presentation(
        isStartingChat: Boolean,
        hasActiveStream: Boolean,
        activeStreamRecoveryState: ActiveStreamRecoveryState,
        isCancellingStream: Boolean,
        isScrolledNearBottom: Boolean,
        activeRunStartedAtMillis: Long?,
        isWaitingForUser: Boolean = false,
        isCompacting: Boolean = false,
    ): ChatActiveRunStatusPresentation? {
        if (isScrolledNearBottom) return null
        return persistentPresentation(
            isStartingChat = isStartingChat,
            hasActiveStream = hasActiveStream,
            activeStreamRecoveryState = activeStreamRecoveryState,
            isCancellingStream = isCancellingStream,
            activeRunStartedAtMillis = activeRunStartedAtMillis,
            isWaitingForUser = isWaitingForUser,
            isCompacting = isCompacting,
        )
    }

    /**
     * The compact status above the composer that stays visible even when the transcript is at its
     * bottom (#622): the same states and priority as [presentation], without the scroll-away
     * guard. Only [ChatActiveRunStatusKind.Active] keeps its start so only it ticks.
     */
    fun persistentPresentation(
        isStartingChat: Boolean,
        hasActiveStream: Boolean,
        activeStreamRecoveryState: ActiveStreamRecoveryState,
        isCancellingStream: Boolean,
        activeRunStartedAtMillis: Long?,
        isWaitingForUser: Boolean = false,
        isCompacting: Boolean = false,
    ): ChatActiveRunStatusPresentation? {
        if (isCancellingStream) {
            return ChatActiveRunStatusPresentation(ChatActiveRunStatusKind.Stopping)
        }

        if (isStartingChat) {
            return ChatActiveRunStatusPresentation(ChatActiveRunStatusKind.Starting)
        }

        when (activeStreamRecoveryState) {
            ActiveStreamRecoveryState.Checking ->
                return ChatActiveRunStatusPresentation(ChatActiveRunStatusKind.Checking)
            ActiveStreamRecoveryState.Reconnecting ->
                return ChatActiveRunStatusPresentation(ChatActiveRunStatusKind.Reconnecting)
            ActiveStreamRecoveryState.Idle -> Unit
        }

        if (isWaitingForUser) {
            return ChatActiveRunStatusPresentation(ChatActiveRunStatusKind.WaitingForUser)
        }

        if (!hasActiveStream) return null
        return ChatActiveRunStatusPresentation(
            ChatActiveRunStatusKind.Active,
            activeRunStartedAtMillis,
            isCompacting = isCompacting,
        )
    }
}

/**
 * Elapsed time for the run pill and the transcript's counter: `12s`, `1m 4s`, `1h 2m 3s` in its
 * compact form and `1 minute, 4 seconds` spoken (iOS `ChatWorkingElapsedFormatter`, which formats a
 * Foundation `Duration`). Android formats the units in code; see android-notes row 27.
 */
internal object ChatWorkingElapsedFormatter {
    /** Compact elapsed time between two instants, in millis. */
    fun label(startedAtMillis: Long, nowMillis: Long): String =
        label(((nowMillis - startedAtMillis) / 1_000.0).coerceAtLeast(0.0))

    /** Compact elapsed time for a span in seconds: `12s`, `1m 4s`, `1h 2m 3s`. */
    fun label(seconds: Double): String {
        val whole = wholeSeconds(seconds)
        val hours = whole / 3_600
        val minutes = (whole % 3_600) / 60
        val secs = whole % 60
        return when {
            hours > 0 -> "${hours}h ${minutes}m ${secs}s"
            minutes > 0 -> "${minutes}m ${secs}s"
            else -> "${secs}s"
        }
    }

    /** Spelled-out elapsed time between two instants, in millis, for TalkBack. */
    fun spokenLabel(startedAtMillis: Long, nowMillis: Long): String =
        spokenLabel(((nowMillis - startedAtMillis) / 1_000.0).coerceAtLeast(0.0))

    /** Spelled-out elapsed time for a span in seconds: `1 minute, 4 seconds`. */
    fun spokenLabel(seconds: Double): String {
        val whole = wholeSeconds(seconds)
        val hours = whole / 3_600
        val minutes = (whole % 3_600) / 60
        val secs = whole % 60
        val parts = buildList {
            if (hours > 0) add(units(hours, "hour"))
            if (minutes > 0) add(units(minutes, "minute"))
            if (secs > 0 || isEmpty()) add(units(secs, "second"))
        }
        return parts.joinToString(", ")
    }

    private fun units(value: Int, singular: String): String =
        if (value == 1) "1 $singular" else "$value ${singular}s"

    private fun wholeSeconds(seconds: Double): Int {
        if (seconds.isNaN() || seconds.isInfinite()) return 0
        return max(0, kotlin.math.floor(seconds).toInt())
    }
}
