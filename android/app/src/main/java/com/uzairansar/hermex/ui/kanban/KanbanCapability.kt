package com.uzairansar.hermex.ui.kanban

import com.uzairansar.hermex.core.model.KanbanCapabilityUnavailable
import com.uzairansar.hermex.core.network.ApiError

internal fun isMissingKanbanCapability(error: Throwable): Boolean {
    if (error is KanbanCapabilityUnavailable) return true
    val http = error as? ApiError.Http ?: return false
    if (http.statusCode == 405) return true
    if (http.statusCode != 404) return false

    val body = http.body?.lowercase().orEmpty()
    return "unknown kanban endpoint" in body ||
        "kanban endpoint not found" in body ||
        "unsupported kanban endpoint" in body
}
