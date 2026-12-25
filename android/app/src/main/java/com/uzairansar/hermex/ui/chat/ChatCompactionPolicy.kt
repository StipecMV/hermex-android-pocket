package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.ui.bots.flag
import com.uzairansar.hermex.ui.bots.text
import kotlinx.serialization.json.JsonObject

/**
 * The host is compacting a long chat's context (iOS `HermesChatTurnCoordinator.isCompacting`,
 * #1734): auto-compaction's `status.update {kind: "compacting"}` (re-sent as a heartbeat) and
 * `/compress`'s `compressing` start it; `compacted`, `/compress`'s `{kind: "status",
 * text: "ready"}`, the turn's end, an error, an idle `session.info`, a reattach or disconnect,
 * and the turn's next output end it.
 */
internal object ChatCompactionPolicy {
    /** The frames that show a turn writing or working again after a compaction began. */
    val resumeTypes: Set<String> = setOf(
        "message.delta", "message.interim", "thinking.delta", "reasoning.delta", "reasoning.available",
        "moa.reference", "moa.aggregating", "moa.progress", "moa.phase",
        "tool.start", "tool.generating", "tool.complete",
    )

    /**
     * The next compacting flag after one host event. [running] is `session.info`'s flag: a false
     * running state ends a compaction that never sent its end (an idle `/compress`).
     */
    fun next(
        isCompacting: Boolean,
        type: String,
        payload: JsonObject,
    ): Boolean {
        if (isCompacting && type in resumeTypes) return false
        return when (type) {
            "status.update" -> when (payload.text("kind")) {
                "compacting", "compressing" -> true
                "compacted" -> false
                "status" -> if (payload.text("text") == "ready") false else isCompacting
                else -> isCompacting
            }
            "message.complete", "error" -> false
            "session.info" -> if (payload.flag("running") == false) false else isCompacting
            else -> isCompacting
        }
    }
}

/** The words of the transcript tail row and run-status pill (iOS `ChatWorkingRowLabel`, #1734). */
internal object ChatWorkingRowLabel {
    const val compactingKey: String = "Compacting context · %@"
    const val compactingAccessibilityKey: String = "Hermes is compacting context, working for %@"
    const val workingKey: String = "Working for %@"
    const val workingAccessibilityKey: String = "Hermes has been working for %@"
}

/**
 * When the transcript's tail row counts ("Working for %@", or the compacting note) — iOS
 * `ChatWorkingRowPolicy`: only while a run is active, not while Stop is in flight or a request
 * waits for the user (#622).
 */
internal object ChatWorkingRowPolicy {
    fun startedAt(
        activeRunStartedAtMillis: Long?,
        isCancellingStream: Boolean,
        hasPendingClarificationPrompt: Boolean,
    ): Long? {
        if (activeRunStartedAtMillis == null || isCancellingStream || hasPendingClarificationPrompt) {
            return null
        }
        return activeRunStartedAtMillis
    }
}
