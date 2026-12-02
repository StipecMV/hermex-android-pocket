package com.uzairansar.hermex.ui.sessions

import com.uzairansar.hermex.core.model.SessionDetail
import com.uzairansar.hermex.core.model.SessionSummary

/**
 * External sessions — CLI/TUI/ACP and messaging providers such as Telegram — live outside the
 * WebUI session store until hermes-webui imports them. Opening one therefore requires the same
 * `POST /api/session/import_cli` step the web dashboard performs before navigating.
 */
internal val SessionSummary.requiresExternalImport: Boolean
    get() {
        val normalizedSessionSource = sessionSource.normalizedSourceMarker()
        if (normalizedSessionSource == "webui") return false
        if (normalizedSessionSource == "messaging") return true

        val markers = listOf(rawSource, sourceTag, sourceLabel).mapNotNull { it.normalizedSourceMarker() }
        return isCliSession == true ||
            markers.any { it in MessagingSourceMarkers } ||
            markers.any { it in CliSourceMarkers }
    }

/**
 * The source chip the web UI shows: the server's own label when it has one, otherwise stable
 * brand/acronym casing for older servers that only send a raw source marker.
 */
internal val SessionSummary.sourceDisplayLabel: String?
    get() {
        if (!requiresExternalImport) return null

        val label = sourceLabel.nonEmptyOrNull()
        if (label != null && !label.equals("webui", ignoreCase = true)) return label

        val marker = listOf(rawSource, sourceTag, sessionSource)
            .mapNotNull { it.normalizedSourceMarker() }
            .firstOrNull { it != "messaging" && it != "webui" }
            ?: return if (isCliSession == true) "CLI" else "Messaging"

        return when (marker) {
            "cli" -> "CLI"
            "tui" -> "TUI"
            "acp" -> "ACP"
            "telegram" -> "Telegram"
            "discord" -> "Discord"
            "slack" -> "Slack"
            "email" -> "Email"
            "matrix" -> "Matrix"
            "weixin" -> "WeChat"
            "wecom" -> "WeCom"
            "wecom_callback" -> "WeCom Callback"
            "desktop" -> "Desktop"
            else -> marker
                .replace('_', ' ')
                .replace('-', ' ')
                .split(' ')
                .filter { it.isNotEmpty() }
                .joinToString(" ") { word -> word.replaceFirstChar { char -> char.uppercase() } }
        }
    }

/**
 * Applies the import response without dropping list metadata the detail endpoint does not
 * consistently return.
 */
internal fun SessionSummary.mergingImportedDetail(detail: SessionDetail): SessionSummary {
    val imported = detail.toSummary()
    return copy(
        sessionId = imported.sessionId ?: sessionId,
        title = imported.title ?: title,
        workspace = imported.workspace ?: workspace,
        model = imported.model ?: model,
        modelProvider = imported.modelProvider ?: modelProvider,
        messageCount = imported.messageCount ?: messageCount,
        createdAt = imported.createdAt ?: createdAt,
        updatedAt = imported.updatedAt ?: updatedAt,
        lastMessageAt = imported.lastMessageAt ?: lastMessageAt,
        pinned = imported.pinned ?: pinned,
        archived = imported.archived ?: archived,
        projectId = imported.projectId ?: projectId,
        profile = imported.profile ?: profile,
        inputTokens = imported.inputTokens ?: inputTokens,
        outputTokens = imported.outputTokens ?: outputTokens,
        estimatedCost = imported.estimatedCost ?: estimatedCost,
        tokensPerSecond = imported.tokensPerSecond ?: tokensPerSecond,
        activeStreamId = imported.activeStreamId ?: activeStreamId,
        isStreaming = imported.isStreaming ?: isStreaming,
        isCliSession = imported.isCliSession ?: isCliSession,
        sourceTag = imported.sourceTag ?: sourceTag,
        rawSource = imported.rawSource ?: rawSource,
        sessionSource = imported.sessionSource ?: sessionSource,
        sourceLabel = imported.sourceLabel ?: sourceLabel,
        parentSessionId = imported.parentSessionId ?: parentSessionId,
        relationshipType = imported.relationshipType ?: relationshipType,
        readOnly = imported.readOnly ?: readOnly,
        isReadOnly = imported.isReadOnly ?: isReadOnly,
        matchType = imported.matchType ?: matchType,
    )
}

/** Mirrors the iOS `SessionDetail` → `SessionSummary` projection used for imports. */
internal fun SessionDetail.toSummary(): SessionSummary = SessionSummary(
    sessionId = sessionId,
    title = title,
    workspace = workspace,
    model = model,
    modelProvider = modelProvider,
    messageCount = messageCount ?: messages?.size,
    createdAt = createdAt,
    updatedAt = updatedAt,
    lastMessageAt = lastMessageAt,
    pinned = pinned,
    archived = archived,
    projectId = projectId,
    profile = profile,
    inputTokens = inputTokens,
    outputTokens = outputTokens,
    estimatedCost = estimatedCost,
    tokensPerSecond = tokensPerSecond,
    activeStreamId = activeStreamId,
    isStreaming = isStreaming,
    isCliSession = isCliSession,
    sourceTag = sourceTag,
    rawSource = rawSource,
    sessionSource = sessionSource,
    sourceLabel = sourceLabel,
    parentSessionId = parentSessionId,
    relationshipType = relationshipType,
    readOnly = readOnly,
    isReadOnly = isReadOnly,
)

internal fun String?.normalizedSourceMarker(): String? =
    this?.trim()?.lowercase()?.takeIf(String::isNotEmpty)

internal fun String?.nonEmptyOrNull(): String? = this?.trim()?.takeIf(String::isNotEmpty)

private val MessagingSourceMarkers = setOf(
    "discord", "email", "matrix", "slack", "telegram", "wecom", "wecom_callback", "weixin",
)

private val CliSourceMarkers = setOf("acp", "cli", "desktop", "tui")
