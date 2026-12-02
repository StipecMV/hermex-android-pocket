package com.uzairansar.hermex.ui.sessions

import com.uzairansar.hermex.core.model.SessionSummary

/**
 * Unread rules for session rows, pure so the caller decides when to persist
 * (iOS `SessionListViewModel.isUnread` / `toggleUnread` / `markSeen` /
 * `reconcileUnread`, `SessionListViewModel.swift:705,748,758`).
 *
 * The state is the session id → epoch-second watermark map the app keeps per server:
 * the newest server timestamp this device has shown. A settled row is unread only when
 * its own `last_message_at` moved past that mark, so no phone clock enters the
 * comparison. A row this device has never shown carries no mark and reads as read —
 * the first list load seeds the map instead of announcing every chat as unread.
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

    /** Whether this row can carry a read/unread mark at all. */
    fun canToggle(session: SessionSummary): Boolean =
        session.sessionId?.takeIf { it.isNotBlank() } != null &&
            messageTime(session) != null &&
            !session.isActiveStreaming

    /**
     * Flips the mark: a read row is stamped one step below its own timestamp so the same
     * version still counts as unread; an unread row is stamped with it (iOS
     * `timestamp.nextDown`).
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
        if ((watermarks[sessionId] ?: Double.NEGATIVE_INFINITY) >= timestamp) return watermarks
        return watermarks + (sessionId to timestamp)
    }

    /**
     * Seeds a mark for rows the device has never shown and drops the marks of rows the
     * server no longer lists (iOS `reconcileUnread`), so a first load is quiet and a
     * deleted chat never leaves a stale watermark behind.
     */
    fun reconcile(visible: List<SessionSummary>, watermarks: Map<String, Double>): Map<String, Double> {
        val presentIds = visible.mapNotNullTo(mutableSetOf()) { it.sessionId?.takeIf(String::isNotBlank) }
        var updated = watermarks.filterKeys(presentIds::contains)
        for (session in visible) {
            val sessionId = session.sessionId?.takeIf { it.isNotBlank() }?.trim() ?: continue
            val timestamp = messageTime(session) ?: continue
            if (updated[sessionId] == null) updated = updated + (sessionId to timestamp)
        }
        return updated
    }
}
