package com.uzairansar.hermex.ui.chat

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import com.uzairansar.hermex.ui.bots.flag
import com.uzairansar.hermex.ui.bots.int
import com.uzairansar.hermex.ui.bots.text
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * What `/rollback`'s argument asks for (iOS `HermesRollbackCommand`, #1728), read as Hermes
 * Desktop reads it. Nil for a usage error: `--all` would overwrite the user's own edits too,
 * so the phone keeps the host's default, which keeps them.
 */
sealed interface HermesRollbackCommand {
    data object List : HermesRollbackCommand

    /** What changed since a checkpoint, by its number or hash as typed. */
    data class Diff(val ref: String) : HermesRollbackCommand

    /** A restore of one file, or of the whole tree when [filePath] is nil. */
    data class Restore(val ref: String, val filePath: String?) : HermesRollbackCommand

    companion object {
        fun parse(argument: String): HermesRollbackCommand? {
            val words = argument.split(WHITESPACE).filter { it.isNotEmpty() }
            if (words.any { it == "--all" }) return null
            return when (words.firstOrNull()?.lowercase()) {
                null, "list", "ls" -> if (words.size <= 1) List else null
                "diff" -> if (words.size == 2) Diff(words[1]) else null
                else -> {
                    // The path is kept as typed after the checkpoint, so repeated spaces in a
                    // name survive (iOS keeps the raw remainder, not the split words).
                    val text = argument.trim()
                    val rest = text.dropWhile { !it.isWhitespace() }.dropWhile { it.isWhitespace() }
                    Restore(words.first(), rest.takeIf { it.isNotEmpty() })
                }
            }
        }

        private val WHITESPACE = Regex("\\s+")
    }
}

/**
 * One checkpoint a Hermes host's `rollback.list` names (iOS `HermesCheckpoint`, #1728): a
 * snapshot of the chat's folder the host took before the agent changed files there.
 */
data class HermesCheckpoint(
    /** Its place in the list, newest first, from 1: what `/rollback N` names. */
    val number: Int,
    val hash: String,
    /** When the host took it, as the host wrote it (ISO 8601). */
    val timestamp: String,
    /** Why the host took it. */
    val message: String,
) {
    val shortHash: String get() = hash.take(8)

    companion object {
        /**
         * The rows of one `rollback.list` reply; null while the host takes none (`enabled`
         * absent or false). Numbered after rows without a hash are dropped, so a shown number
         * is the one [named] finds.
         */
        fun list(reply: JsonObject): List<HermesCheckpoint>? {
            if (reply.flag("enabled") != true) return null
            val rows = (reply["checkpoints"] as? JsonArray).orEmpty()
            val kept = rows.mapNotNull { element ->
                val row = element as? JsonObject ?: return@mapNotNull null
                val hash = row.text("hash") ?: return@mapNotNull null
                hash to row
            }
            return kept.mapIndexed { index, (hash, row) ->
                HermesCheckpoint(
                    number = index + 1,
                    hash = hash,
                    timestamp = row.text("timestamp").orEmpty(),
                    message = row.text("message").orEmpty(),
                )
            }
        }

        /**
         * The checkpoint [ref] names in [list], read as the host reads it
         * (`tools/checkpoint_refs.py`): a list number without a leading zero, else the start
         * of a hash, at least four characters and matching exactly one checkpoint.
         */
        fun named(ref: String, list: List<HermesCheckpoint>): HermesCheckpoint? {
            if (ref.isNotEmpty() && ref.all { it in '0'..'9' } && !ref.startsWith("0")) {
                val number = ref.toIntOrNull() ?: return null
                if (number in 1..list.size) return list[number - 1]
            }
            if (ref.length < 4) return null
            val needle = ref.lowercase()
            val matches = list.filter { it.hash.lowercase().startsWith(needle) }
            return matches.singleOrNull()
        }
    }
}

/**
 * A `/rollback` restore waiting for the user to confirm it (iOS `HermesRollbackRequest`,
 * #1728): the checkpoint the list named when the user ran it, and the one file, if any.
 */
data class HermesRollbackRequest(
    val checkpoint: HermesCheckpoint,
    val filePath: String?,
)

/**
 * What a `rollback.restore` did (iOS `HermesRollbackOutcome`, #1728). A restore the host
 * could not do is `success` false with its `error` sentence, not a refusal.
 */
data class HermesRollbackOutcome(
    val success: Boolean,
    val error: String?,
    /** The files a whole-tree restore put back, when the host says. */
    val restoredFiles: List<String>,
    /** The files a whole-tree restore left alone because the user edited them. */
    val skippedUserEdits: List<String>,
    /**
     * The rows a whole-tree restore rewound from the session's history (the newest turn's
     * prompt and every row after it), 0 when it rewound none.
     */
    val historyRemoved: Int,
) {
    companion object {
        fun fromReply(reply: JsonObject): HermesRollbackOutcome = HermesRollbackOutcome(
            success = reply.flag("success") == true,
            error = reply.text("error"),
            restoredFiles = stringList(reply, "restored_files"),
            skippedUserEdits = stringList(reply, "skipped_user_edits"),
            historyRemoved = reply.int("history_removed") ?: 0,
        )

        private fun stringList(reply: JsonObject, key: String): List<String> =
            (reply[key] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    }
}

/** The `/rollback` notices, copied from iOS `ChatViewModel` (#1728) — copy is the contract. */
internal object HermesRollbackNotices {
    /** The checkpoints as a numbered list: number, short hash, local time and the host's reason. */
    fun checkpointList(checkpoints: List<HermesCheckpoint>): String {
        if (checkpoints.isEmpty()) return "This chat’s folder has no checkpoints yet."
        val rows = checkpoints.map { checkpoint ->
            listOf(
                "${checkpoint.number}. `${checkpoint.shortHash}`",
                checkpointTime(checkpoint.timestamp),
                checkpoint.message,
            ).filter { it.isNotEmpty() }.joinToString(" · ")
        }
        return (listOf("Checkpoints, newest first:") + rows +
            listOf("", "Run /rollback diff N to see a checkpoint’s changes, or /rollback N [file] to restore it."))
            .joinToString("\n")
    }

    /**
     * A checkpoint's time in the user's locale; the host's text when it doesn't parse. The host
     * writes git's strict ISO 8601 (`%aI`), with an offset.
     */
    fun checkpointTime(timestamp: String): String =
        parseIso8601(timestamp)?.let { instant ->
            DateFormat.getDateTimeInstance(DateFormat.DEFAULT, DateFormat.SHORT, Locale.getDefault())
                .format(Date(instant))
        } ?: timestamp

    private fun parseIso8601(timestamp: String): Long? {
        // `2026-11-16T22:12:22+00:00` and the `Z` form; anything else is the host's text verbatim.
        val zones = listOf("yyyy-MM-dd'T'HH:mm:ssXXX", "yyyy-MM-dd'T'HH:mm:ss'Z'")
        for (pattern in zones) {
            val format = SimpleDateFormat(pattern, Locale.US)
            format.timeZone = TimeZone.getTimeZone("UTC")
            val parsed = runCatching { format.parse(timestamp) }.getOrNull() ?: continue
            // Round-trip so a lenient parse of a malformed string does not slip through.
            if (format.format(parsed) == timestamp || isoInstantEquals(format, parsed, timestamp)) {
                return parsed.time
            }
        }
        return null
    }

    private fun isoInstantEquals(format: SimpleDateFormat, parsed: Date, timestamp: String): Boolean {
        val rewritten = format.format(parsed)
        val normalized = timestamp.replace(Regex("([+-]\\d{2}):(\\d{2})$"), "$1$2")
        val rewrittenCompact = rewritten.replace(Regex("([+-]\\d{2})(\\d{2})$"), "$1:$2")
        return rewritten == timestamp || rewrittenCompact == normalized ||
            rewritten.endsWith("Z") && timestamp.endsWith("Z")
    }

    /** A checkpoint's diff: the stat, then the diff in a `diff` fence. */
    fun checkpointDiff(stat: String, diff: String): String {
        val trimmed = diff.trim('\n', '\r')
        if (trimmed.isBlank() && stat.isBlank()) return "No changes since this checkpoint."
        var fence = "```"
        while (trimmed.contains(fence)) fence += "`"
        return listOf(
            stat,
            if (trimmed.isEmpty()) "" else "$fence" + "diff\n$trimmed\n$fence",
        ).filter { it.isNotEmpty() }.joinToString("\n\n")
    }

    /** What a restore did: the files it put back, the user's edits it kept, and the turn it removed. */
    fun rollbackNotice(outcome: HermesRollbackOutcome, request: HermesRollbackRequest): String {
        val hash = "`${request.checkpoint.shortHash}`"
        val lines = mutableListOf<String>()
        val file = request.filePath
        if (file != null) {
            lines += "Restored `$file` to checkpoint $hash."
        } else {
            lines += "Restored the agent’s changes to checkpoint $hash."
        }
        if (outcome.restoredFiles.isNotEmpty()) {
            lines += "Restored: ${outcome.restoredFiles.joinToString(", ") { "`$it`" }}"
        }
        if (outcome.skippedUserEdits.isNotEmpty()) {
            lines += "Kept your edits to: ${outcome.skippedUserEdits.joinToString(", ") { "`$it`" }}"
        }
        if (outcome.historyRemoved > 0) lines += "The newest turn was removed from the chat."
        return lines.joinToString("\n\n")
    }

    /** The confirmation question's body (iOS `HermesRollbackConfirmationModifier.message`). */
    fun confirmationMessage(request: HermesRollbackRequest): String {
        val checkpoint = listOf(
            checkpointTime(request.checkpoint.timestamp),
            request.checkpoint.message,
        ).filter { it.isNotEmpty() }.joinToString(" · ")
        val consequence = request.filePath?.let { file ->
            "$file goes back to how it was at this checkpoint. Its current content is overwritten."
        } ?: "Files the agent changed since this checkpoint go back to how they were. " +
            "Edits you made yourself are kept. If the newest turn made these changes, it is removed from the chat."
        return if (checkpoint.isEmpty()) consequence else "$checkpoint\n\n$consequence"
    }
}

/**
 * Why a `/rollback` call failed (iOS `hermesRollbackFailure`, #1728): busy, a gone runtime,
 * or the host's own words.
 */
internal object HermesRollbackFailure {
    fun message(code: Int?, reason: String?, detail: String?): String = when {
        code == 4009 || (code == 4001 && reason == "session_busy") ->
            "Wait for the current reply to finish."
        isGoneRuntime(code, reason) ->
            "Reconnect to the server to run /rollback."
        !detail.isNullOrBlank() -> detail.trim()
        !reason.isNullOrBlank() -> reason.trim()
        else -> "Hermes did not confirm /rollback. Check before running it again."
    }

    /**
     * A `rollback.*` refusal that means the host no longer holds the runtime, so the chat
     * reattaches (iOS `HermesSlashCommands.isGoneRuntime`, #1728): a dashboard's 4001
     * `session not found`, a Webapp's 4001 `not_found` or `runtime_retired`. Every other 4001
     * on these calls, such as `session_busy` or `unsupported_terminal_backend`, is the host's
     * answer about this runtime.
     */
    fun isGoneRuntime(code: Int?, reason: String?): Boolean =
        code == 4001 && reason in GONE_RUNTIME_REASONS

    private val GONE_RUNTIME_REASONS = setOf("session not found", "not_found", "runtime_retired")
}
