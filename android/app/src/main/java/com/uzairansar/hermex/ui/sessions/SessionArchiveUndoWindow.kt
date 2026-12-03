package com.uzairansar.hermex.ui.sessions

import com.uzairansar.hermex.core.model.SessionSummary

/**
 * How long the archive toast offers Undo: iOS `ActionToastState.displayDuration`
 * (`.seconds(4)`, `ActionToast.swift:58`), the lifetime of a toast with no detail lines.
 */
internal const val SessionArchiveUndoLifetimeMillis = 4_000L

/**
 * The one archive Undo window the list holds (iOS #865: `showArchiveUndoToast`,
 * `SessionListView.swift:1341`, and the `ActionToastState` clock that dismisses it).
 *
 * A newer archive replaces the toast and restarts its clock, and a window's timer closes only
 * the toast it opened, so an earlier archive's expiry never takes a newer one's Undo away.
 * Closing a window unarchives nothing: the archive reached the server when it was made, and
 * only Undo sends the restore.
 */
internal class SessionArchiveUndoWindow(
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val lifetimeMillis: Long = SessionArchiveUndoLifetimeMillis,
) {
    private var shown: SessionArchiveUndo? = null

    /** The toast on screen, if any. */
    val current: SessionArchiveUndo?
        get() = shown

    /** Opens a window for a session the server just archived, replacing any open one. */
    fun open(session: SessionSummary): SessionArchiveUndo {
        val undo = SessionArchiveUndo(session, nowMillis() + lifetimeMillis)
        shown = undo
        return undo
    }

    /** True when [expired] was still the toast on screen: its clock ran out and it is closed. */
    fun expire(expired: SessionArchiveUndo): Boolean {
        if (shown != expired) return false
        shown = null
        return true
    }

    /**
     * The session Undo restores when [tapped] is the toast on screen, closing it. Null for a
     * stale tap — the toast was replaced or had already gone, which iOS `performAction` ignores.
     */
    fun undo(tapped: SessionArchiveUndo): SessionSummary? {
        if (shown != tapped) return null
        shown = null
        return tapped.session
    }
}
