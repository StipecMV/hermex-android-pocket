package com.uzairansar.hermex.data.preferences

/**
 * The locally browsed Kanban Board, remembered per server (iOS `KanbanBoardPreference`,
 * upstream `c9b70dc2`). The value is only a hint: the caller validates the slug against the
 * server's fresh Board list before it reaches the wire, so a Board archived while the app was
 * closed silently falls back to the server's current Board.
 */
interface KanbanBoardSelectionStore {
    suspend fun savedKanbanBoard(serverId: String): String?

    suspend fun saveKanbanBoard(serverId: String, slug: String?)
}
