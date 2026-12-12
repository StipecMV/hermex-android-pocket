package com.uzairansar.hermex.ui.kanban

import com.uzairansar.hermex.core.model.ServerKind

/**
 * The Kanban host kind, mirroring iOS `KanbanBackend` (`Models/Kanban.swift:1200`). The app
 * already records [ServerKind] when a server is added: [ServerKind.Dashboard] is iOS
 * `.hermes` and [ServerKind.Webui] (or an unclassified record) is `.webui`.
 */
internal enum class KanbanBackend {
    Hermes,
    Webui;

    /**
     * Whether a Card in [status] offers Complete. A Hermes host completes a Ready, Running,
     * Blocked or Review Card and refuses the rest; webui completes anything not done or
     * archived (iOS `offersComplete`, `Models/Kanban.swift:1220`).
     */
    fun offersComplete(status: String?): Boolean = when (this) {
        Webui -> status != "done" && status != "archived"
        Hermes -> status == "ready" || status == "running" || status == "blocked" || status == "review"
    }

    /**
     * Whether completing a Card in [status] needs a note of what was done. A Hermes host
     * completes a Card outside Review only with a result; webui never sends one
     * (iOS `completionNeedsResult`, `Models/Kanban.swift:1231`).
     */
    fun completionNeedsResult(status: String?): Boolean =
        this == Hermes && status != "review"

    companion object {
        fun from(kind: ServerKind?): KanbanBackend =
            if (kind == ServerKind.Dashboard) Hermes else Webui
    }
}
