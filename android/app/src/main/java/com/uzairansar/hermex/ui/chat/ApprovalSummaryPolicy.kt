package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.PendingApproval
import com.uzairansar.hermex.ui.bots.ApprovalScope
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.Locale

/**
 * The optional plain-language explanation above an approval's scope line (iOS
 * `ApprovalSummary.swift`): a model call outside the conversation, opt-in, and never tied to
 * the approval controls' enabled state.
 */
sealed interface ApprovalSummaryState {
    data object Loading : ApprovalSummaryState
    data class Ready(val text: String) : ApprovalSummaryState
    data object Unavailable : ApprovalSummaryState
}

object ApprovalSummaryPolicy {
    /** Same preference key as iOS, off until the user opts in: each summary is a model call. */
    const val ENABLED_KEY = "chat.explainApprovalsInPlainWords"
    const val ENABLED_BY_DEFAULT = false

    /**
     * What the model is asked to explain, in the shape iOS sends (`ApprovalSummaries.input`,
     * `ApprovalSummary.swift:72-79`). Nil without a usable command: there is nothing to
     * explain, and no request is made.
     */
    fun input(description: String?, command: String?, cwd: String?): String? {
        if (command == null || command.trim().isEmpty()) return null
        val lines = buildList {
            if (!description.isNullOrEmpty()) add("Why it was flagged: $description")
            add("Command: $command")
            if (!cwd.isNullOrEmpty()) add("Working directory: $cwd")
        }
        return lines.joinToString("\n")
    }

    /**
     * The app's display language named in English, so the summary reads in the user's
     * language (iOS `ApprovalSummaries.language`, `ApprovalSummary.swift:68-70`).
     */
    fun language(identifier: String = Locale.getDefault().toLanguageTag()): String {
        val locale = Locale.forLanguageTag(identifier)
        val display = locale.getDisplayLanguage(Locale.ENGLISH)
        return if (display.isBlank() || display.equals(locale.language, ignoreCase = true)) {
            "English"
        } else {
            display
        }
    }

    /** The host's `llm.oneshot` reply text, trimmed; blank or missing is [ApprovalSummaryState.Unavailable]. */
    fun stateForReply(reply: JsonObject?): ApprovalSummaryState {
        val text = (reply?.get("text") as? JsonPrimitive)?.takeIf { it.isString }?.content
        return stateFor(text)
    }

    fun stateFor(text: String?): ApprovalSummaryState {
        val trimmed = text?.trim()
        return if (trimmed.isNullOrEmpty()) ApprovalSummaryState.Unavailable else ApprovalSummaryState.Ready(trimmed)
    }

    /** The line is mounted only while the switch is on and there is something to show. */
    fun showsLine(enabled: Boolean, state: ApprovalSummaryState?): Boolean =
        enabled && (state is ApprovalSummaryState.Loading || state is ApprovalSummaryState.Ready)
}

/**
 * What the chat approval card's webui prompt shows above its buttons, saying what Allow
 * session and Always allow cover (iOS `ApprovalPromptState.scopeLine`,
 * `ChatViewModel.swift:159-164`).
 */
val PendingApproval.webuiScopeLine: ApprovalScope.Line?
    get() = ApprovalScope.line(
        keys = displayPatternKeys,
        description = description,
        command = command,
        toolName = null,
        host = ApprovalScope.Host.Webui,
    )
