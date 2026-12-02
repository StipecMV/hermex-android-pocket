package com.uzairansar.hermex.ui.kanban

import com.uzairansar.hermex.core.model.KanbanBoardSummary

/** A Board slug remembered for one server, carrying the server it was browsed on. */
internal data class SavedKanbanBoard(
    val serverId: String,
    val slug: String,
)

/**
 * The Board a cold Kanban load should reopen, plus whether the remembered value has to be
 * dropped because the Board is gone.
 */
internal data class KanbanBoardRestore(
    val slug: String?,
    val clearsSavedBoard: Boolean,
)

/**
 * Decides which remembered Board a fresh Board list can restore (iOS
 * `KanbanFeatureState.restoredBoard(from:)`, upstream `c9b70dc2`).
 *
 * A saved slug is only honoured for the server that saved it and only while the fresh
 * `GET /api/kanban/boards` list still contains it; anything else falls back to the server's
 * current Board and the stale value is dropped so it never reaches the wire.
 */
internal object KanbanBoardRestorePolicy {
    fun resolve(
        boards: List<KanbanBoardSummary>,
        savedBoard: SavedKanbanBoard?,
        serverId: String?,
    ): KanbanBoardRestore {
        val scope = serverId?.trim()?.takeIf(String::isNotEmpty)
        if (savedBoard == null || scope == null || savedBoard.serverId != scope) {
            return KanbanBoardRestore(slug = null, clearsSavedBoard = false)
        }
        val slug = savedBoard.slug.trim().takeIf(String::isNotEmpty)
            ?: return KanbanBoardRestore(slug = null, clearsSavedBoard = true)
        val exists = boards.any { it.slug?.trim() == slug }
        return if (exists) {
            KanbanBoardRestore(slug = slug, clearsSavedBoard = false)
        } else {
            KanbanBoardRestore(slug = null, clearsSavedBoard = true)
        }
    }
}
