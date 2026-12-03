package com.uzairansar.hermex.ui.sessions

import com.uzairansar.hermex.core.model.SessionSummary

/**
 * Unread rules for session rows, pure so the caller decides when to persist
 * (iOS `SessionListViewModel.isUnread` / `canToggleUnread` / `toggleUnread` / `markSeen` /
 * `reconcileUnread`, `SessionListViewModel.swift:705,720,748,758,767`).
 *
 * The state is the session id → epoch-second watermark map the app keeps per server:
 * the newest server timestamp this device has shown. A settled row is unread only when
 * its own `last_message_at` moved past that mark, so no phone clock enters the
 * comparison. A row this device has never shown carries no mark and reads as read — the
 * first list load seeds the map instead of announcing every chat as unread.
 *
 * iOS also branches on a Hermes-native row (`session.hermes`), whose unread flag the host
 * owns, and on a locally pending outbox message. Neither model exists on Android: every
 * row is a server row and there is no outbox, so both guards collapse away.
 */
internal object SessionSeen {
    /** The server timestamp a row is compared against; null when the row has none. */
    fun messageTime(session: SessionSummary): Double? =
        session.lastMessageAt?.takeIf { it.isFinite() && it > 0.0 }

    /** True when the chat moved past what this device last showed. */
    fun isUnread(session: SessionSummary, watermarks: Map<String, Double>): Boolean {
        if (session.isActiveStreaming) return false
        val sessionId = session.sessionId?.takeIf { it.isNotBlank() } ?: return false
        val timestamp = messageTime(session) ?: return false
        val seen = watermarks[sessionId] ?: return false
        return timestamp > seen
    }

    /**
     * Whether this row can carry a read/unread mark at all (iOS `canToggleUnread`). The
     * cached-list exclusion lives on the caller, which knows the list's mode.
     */
    fun canToggle(session: SessionSummary): Boolean =
        session.sessionId?.takeIf { it.isNotBlank() } != null &&
            messageTime(session) != null &&
            !session.isActiveStreaming

    /**
     * Flips the mark: an unread row is stamped with its own timestamp (read), a read row
     * one step below it (iOS `timestamp.nextDown`) so the same version still counts as
     * unread.
     */
    fun toggle(session: SessionSummary, watermarks: Map<String, Double>): Map<String, Double> {
        if (!canToggle(session)) return watermarks
        val sessionId = session.sessionId!!.trim()
        val timestamp = messageTime(session) ?: return watermarks
        val mark = if (isUnread(session, watermarks)) timestamp else Math.nextDown(timestamp)
        return watermarks + (sessionId to mark)
    }

    /** The user is looking at this chat: everything it shows is now read. */
    fun markSeen(session: SessionSummary, watermarks: Map<String, Double>): Map<String, Double> {
        val sessionId = session.sessionId?.takeIf { it.isNotBlank() }?.trim() ?: return watermarks
        val timestamp = messageTime(session) ?: return watermarks
        if ((watermarks[sessionId] ?: 0.0) >= timestamp) return watermarks
        return watermarks + (sessionId to timestamp)
    }

    /**
     * Reconciles the marks after a successful server load (iOS `reconcileUnread`): drops
     * the marks of rows the server no longer lists, seeds a mark for every row the device
     * has never shown, and lifts the mark of a row the user just came back from, or is
     * looking at, to its freshest timestamp — a reply that completed during the visit
     * included. [visible] is every row the list would show; [all] is everything the reply
     * carried, archived rows included, so their marks survive a filtered load.
     */
    fun reconcile(
        visible: List<SessionSummary>,
        all: List<SessionSummary>,
        watermarks: Map<String, Double>,
        returnedFromIds: Set<String>,
        viewingSessionId: String?,
    ): Map<String, Double> {
        val presentIds = all.mapNotNullTo(mutableSetOf()) { it.sessionId?.takeIf(String::isNotBlank) }
        var updated = watermarks.filterKeys(presentIds::contains)
        for (session in visible) {
            val sessionId = session.sessionId?.takeIf { it.isNotBlank() }?.trim() ?: continue
            val timestamp = messageTime(session) ?: continue
            if (updated[sessionId] == null || sessionId in returnedFromIds || viewingSessionId == sessionId) {
                updated = updated + (sessionId to maxOf(updated[sessionId] ?: timestamp, timestamp))
            }
        }
        return if (updated == watermarks) watermarks else updated
    }
}
