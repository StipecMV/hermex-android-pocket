package com.uzairansar.hermex.push

import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * A running bot turn as an ongoing notification draws it (#47, port of the iOS Live Activity
 * commit `983829c0`).
 *
 * iOS keeps a Live Activity on the Lock Screen for the length of a bot turn; Android has no
 * Live Activity, so the port keeps an ongoing `NotificationCompat` notification instead (the
 * deviation is recorded in the pull request body — the architect owns `decisions.md`). This
 * file is the presentation model only: it carries no Android type, so the update policy in
 * [BotTurnNotificationPolicy] and its relay can be asserted on the JVM.
 *
 * Only counts, tool names, and a bounded reply preview travel in the snapshot: iOS keeps
 * reply text off the Lock Screen the same way, which matters because a locked phone shows
 * this notification to anyone holding it.
 */
enum class BotTurnStatus(val wireValue: String) {
    STARTING("starting"),
    THINKING("thinking"),
    USING_TOOL("using_tool"),
    RUNNING_COMMAND("running_command"),
    SEARCHING_FILES("searching_files"),
    READING_FILES("reading_files"),
    RESPONDING("responding"),
    WAITING("waiting"),
    WAITING_FOR_APPROVAL("waiting_for_approval"),
    WAITING_FOR_CLARIFICATION("waiting_for_clarification"),
    COMPLETE("done"),
    FAILED("failed"),
    CANCELLED("cancelled"),
    ;

    val isFinal: Boolean
        get() = this == COMPLETE || this == FAILED || this == CANCELLED

    /** The two statuses that stopped the run for the user: iOS lets these skip the throttle. */
    val asksForInput: Boolean
        get() = this == WAITING_FOR_APPROVAL || this == WAITING_FOR_CLARIFICATION

    /** English catalog key (iOS `AgentRunActivityStatus.title`). */
    val title: String
        get() = when (this) {
            STARTING -> "Starting"
            THINKING -> "Thinking"
            USING_TOOL -> "Using tool"
            RUNNING_COMMAND -> "Running command"
            SEARCHING_FILES -> "Searching files"
            READING_FILES -> "Reading files"
            RESPONDING -> "Responding"
            WAITING -> "Waiting for you"
            WAITING_FOR_APPROVAL -> "Waiting for approval"
            WAITING_FOR_CLARIFICATION -> "Needs clarification"
            COMPLETE -> "Complete"
            FAILED -> "Failed"
            CANCELLED -> "Cancelled"
        }

    companion object {
        /**
         * The host's raw status, mapped the way `AgentRunActivityAttributes.status` maps it:
         * `running` only names a phase once a tool is in flight, and anything unknown still
         * presents as "Starting" rather than inventing a state.
         */
        fun fromWire(rawStatus: String?, tool: String? = null): BotTurnStatus =
            when (rawStatus?.trim()?.lowercase()) {
                "starting", null, "" -> STARTING
                "thinking", "reasoning" -> THINKING
                "running" -> tool?.let { BotTurnToolActivity.forTool(it) }?.status ?: THINKING
                "responding", "writing" -> RESPONDING
                "waiting" -> WAITING
                "waiting_for_approval", "approval", "approval_request" -> WAITING_FOR_APPROVAL
                "waiting_for_clarification", "clarification" -> WAITING_FOR_CLARIFICATION
                "done", "complete", "completed" -> COMPLETE
                "failed", "error" -> FAILED
                "cancelled", "canceled" -> CANCELLED
                else -> STARTING
            }
    }
}

/**
 * A tool name as the notification's activity line, mirroring iOS
 * `AgentRunActivitySanitizer.toolKind` so both platforms divide the same tools into the same
 * four buckets. Only the bucket and a bounded label are shown — never arguments.
 */
data class BotTurnToolActivity(val status: BotTurnStatus, val line: String) {
    companion object {
        fun forTool(name: String?): BotTurnToolActivity {
            val label = BotTurnNotificationSanitizer.toolLabel(name)
            val haystack = "${name.orEmpty().lowercase()} ${label.lowercase()}"
            val status = when {
                COMMAND_MARKERS.any { haystack.contains(it) } -> BotTurnStatus.RUNNING_COMMAND
                SEARCH_MARKERS.any { haystack.contains(it) } -> BotTurnStatus.SEARCHING_FILES
                FILES_MARKERS.any { haystack.contains(it) } -> BotTurnStatus.READING_FILES
                else -> BotTurnStatus.USING_TOOL
            }
            val line = when (status) {
                BotTurnStatus.RUNNING_COMMAND -> BotTurnStatus.RUNNING_COMMAND.title
                BotTurnStatus.SEARCHING_FILES -> BotTurnStatus.SEARCHING_FILES.title
                BotTurnStatus.READING_FILES -> BotTurnStatus.READING_FILES.title
                else -> "Using $label"
            }
            return BotTurnToolActivity(status, line)
        }

        private val COMMAND_MARKERS = listOf(
            "shell", "bash", "terminal", "exec", "command", "xcodebuild", "simctl",
        )
        private val SEARCH_MARKERS = listOf("search", "grep", "ripgrep", "rg", "find")
        private val FILES_MARKERS = listOf("read", "file", "list", "glob", "workspace")
    }
}

/** One bot turn, identified the way iOS keys one activity: bot connection, chat, and turn. */
data class BotTurnNotificationKey(
    val serverId: String,
    val sessionId: String,
    val turnId: String,
) {
    /**
     * The stable id the notification is posted and cancelled under. Hashed because
     * `String.hashCode` collides on known pairs (`"Aa"`/`"BB"`), which would let one turn's
     * update land on another's notification — the same reason `notificationIdentifier` in
     * `StreamStatusNotifier` hashes.
     */
    val notificationId: Int
        get() {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("bot_turn\u0000$serverId\u0000$sessionId\u0000$turnId".toByteArray(Charsets.UTF_8))
            return ByteBuffer.wrap(digest, 0, Int.SIZE_BYTES).int
        }
}

/**
 * What the notification actually draws. Two snapshots with equal presentations are the same
 * notification to the user, so the update policy compares this and never re-posts a turn that
 * did not change — not even for a newer clock reading.
 */
data class BotTurnPresentation(
    val botName: String,
    val status: BotTurnStatus,
    val body: String,
    val chips: List<String>,
)

/**
 * One turn as the notification shows it. The constructor is private on purpose: [of]
 * sanitises every field before it can reach the Lock Screen, so no caller can post raw reply
 * text or an unbounded tool name.
 */
data class BotTurnNotificationSnapshot private constructor(
    val key: BotTurnNotificationKey,
    val botName: String,
    val status: BotTurnStatus,
    val activityLine: String,
    val responseExcerpt: String,
    val chips: List<String>,
    val startedAtEpochMillis: Long,
) {
    val isFinal: Boolean
        get() = status.isFinal

    /** The single line under the bot name: its activity, else what it is writing. */
    val body: String
        get() = activityLine.takeIf { it.isNotBlank() }
            ?: responseExcerpt.takeIf { it.isNotBlank() }
            ?: status.title

    /** Counts only ("Plan 2 of 5", "2 workers"): iOS keeps reply text out of these. */
    val chipsLine: String?
        get() = chips.joinToString(" · ").takeIf { it.isNotBlank() }

    val presented: BotTurnPresentation
        get() = BotTurnPresentation(
            botName = botName,
            status = status,
            body = body,
            chips = chips,
        )

    companion object {
        fun of(
            key: BotTurnNotificationKey,
            botName: String?,
            status: BotTurnStatus,
            activityLine: String? = null,
            responseExcerpt: String? = null,
            chips: List<String> = emptyList(),
            startedAtEpochMillis: Long = 0L,
        ): BotTurnNotificationSnapshot = BotTurnNotificationSnapshot(
            key = key,
            botName = BotTurnNotificationSanitizer.botName(botName),
            status = status,
            activityLine = BotTurnNotificationSanitizer.activityLine(activityLine),
            responseExcerpt = BotTurnNotificationSanitizer.responseExcerpt(responseExcerpt),
            chips = BotTurnNotificationSanitizer.chips(chips),
            startedAtEpochMillis = startedAtEpochMillis,
        )
    }
}

/** Length limits and single-line folding, copied from iOS `AgentRunActivitySanitizer`. */
object BotTurnNotificationSanitizer {
    const val MAXIMUM_BOT_NAME_CHARACTERS = 42
    const val MAXIMUM_ACTIVITY_CHARACTERS = 64
    const val MAXIMUM_EXCERPT_CHARACTERS = 140
    const val MAXIMUM_TOOL_LABEL_CHARACTERS = 28
    const val MAXIMUM_CHIP_CHARACTERS = 24
    const val MAXIMUM_CHIPS = 3

    /** A bot always has a name to show: the Profile title, else Hermes itself. */
    fun botName(rawValue: String?): String {
        val normalized = singleLine(rawValue)
        return trimmed(normalized.ifEmpty { "Hermes" }, MAXIMUM_BOT_NAME_CHARACTERS)
    }

    fun activityLine(rawValue: String?): String =
        trimmed(singleLine(rawValue), MAXIMUM_ACTIVITY_CHARACTERS)

    fun responseExcerpt(rawValue: String?): String =
        trimmed(singleLine(rawValue), MAXIMUM_EXCERPT_CHARACTERS)

    fun toolLabel(rawValue: String?): String {
        val withoutPath = rawValue.orEmpty()
            .replace('\\', '/')
            .substringAfterLast('/')
        val words = withoutPath.replace('_', ' ').replace('-', ' ')
        val normalized = singleLine(words)
        return trimmed(normalized.ifEmpty { "tool" }, MAXIMUM_TOOL_LABEL_CHARACTERS)
    }

    fun chips(rawValues: List<String>): List<String> =
        rawValues.map { trimmed(singleLine(it), MAXIMUM_CHIP_CHARACTERS) }
            .filter { it.isNotEmpty() }
            .take(MAXIMUM_CHIPS)

    private fun singleLine(rawValue: String?): String =
        rawValue.orEmpty()
            .split(WHITESPACE)
            .filter { it.isNotEmpty() }
            .joinToString(" ")

    private fun trimmed(value: String, limit: Int): String {
        if (value.length <= limit) return value
        if (limit <= 3) return value.take(limit)
        return value.take(limit - 3) + "..."
    }

    private val WHITESPACE = Regex("\\s+")
}
