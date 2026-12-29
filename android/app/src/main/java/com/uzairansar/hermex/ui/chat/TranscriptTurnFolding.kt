package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.ChatMessage
import kotlin.math.max

/**
 * Ported 1:1 from iOS `TranscriptTurnFolding.swift` (v2.2.0) and the turn classifier in
 * `Models/ChatMessage.swift`.
 *
 * How the most recent response run ended, keyed to the turn it answered. The view model
 * records one when a stream finishes so the settled turn's fold row can read
 * "You stopped after 8s" and failed or stopped turns start open.
 */
data class TranscriptTurnRunOutcome(
    val turnKey: String,
    val startedAtMillis: Long,
    val endedAtMillis: Long,
    val ending: Ending,
) {
    enum class Ending { Completed, Cancelled, Failed }

    val elapsedSeconds: Double
        get() = max(0.0, (endedAtMillis - startedAtMillis) / 1_000.0)
}

/** One settled turn collapsed behind a single row. */
data class TranscriptTurnFold(
    val turnKey: String,
    /** Transcript row that draws the fold row above its content: the first row of the turn
     *  with something to hide. */
    val hostRenderID: String,
    val label: Label,
) {
    sealed class Label {
        abstract val elapsed: String?
        data class Worked(override val elapsed: String? = null) : Label()
        data class Stopped(override val elapsed: String? = null) : Label()

        /** English title, matching iOS `String(localized:)` on the default locale. */
        val title: String
            get() = when (this) {
                is Worked -> if (elapsed != null) "Worked for $elapsed" else "Worked"
                is Stopped -> if (elapsed != null) "You stopped after $elapsed" else "You stopped this response"
            }

        /** Catalogue key for the row's title, with `%@` when [elapsed] is present. */
        val titleKey: String
            get() = when (this) {
                is Worked -> if (elapsed != null) "Worked for %@" else "Worked"
                is Stopped -> if (elapsed != null) "You stopped after %@" else "You stopped this response"
            }
    }
}

/** What one transcript row does about folding, resolved against the set of turns the user has
 *  expanded. */
data class TranscriptTurnFoldRowState(
    /** Non-null on the host row, which draws the fold row. */
    val fold: TranscriptTurnFold?,
    val isExpanded: Boolean,
    val hidesBubble: Boolean,
    val hidesActivity: Boolean,
)

/**
 * Folding of settled turns: a pure presentation layer over the displayed transcript. A turn
 * keeps its first and last text reply visible; every other entry (reasoning, tool rows,
 * interim replies) hides behind one row labelled with the elapsed time. The turn a stream is
 * answering, and any turn holding the streaming message, never folds.
 */
data class TranscriptTurnFolds private constructor(
    private val membershipByRenderID: Map<String, Membership> = emptyMap(),
    val folds: List<TranscriptTurnFold> = emptyList(),
) {
    private data class Membership(
        val foldIndex: Int,
        val isHost: Boolean,
        val foldsBubble: Boolean,
        val foldsActivity: Boolean,
    )

    /**
     * @param activityAnchorIDs anchors whose reasoning or tool groups are rendered. Pass an
     *   empty set when thinking and tool cards are hidden, so a turn with nothing visible to
     *   hide gets no row.
     * @param rendersBubble whether a transcript message draws a bubble at all; activity-only
     *   assistant shells do not.
     */
    companion object {
        val none = TranscriptTurnFolds()

        fun derive(
            transcriptMessages: List<TranscriptMessage>,
            messages: List<ChatMessage>,
            messageOffset: Int? = null,
            activityAnchorIDs: Set<String>,
            rendersBubble: (ChatMessage) -> Boolean,
            isStreamActive: Boolean = false,
            streamingAssistantMessageID: String? = null,
            latestRunOutcome: TranscriptTurnRunOutcome? = null,
        ): TranscriptTurnFolds {
            val offset = max(0, messageOffset ?: 0)
            val turnKeyByAnchorID = TranscriptTurnClassifier.assistantTurnKeysByAnchorID(
                messages,
                messageOffset,
            )

            val startTimestampByTurnKey = mutableMapOf<String, Double>()
            messages.forEachIndexed { index, message ->
                if (TranscriptTurnClassifier.isTurnBoundary(message)) {
                    message.timestamp?.let { timestamp ->
                        startTimestampByTurnKey[TranscriptTurnClassifier.userTurnKey(offset + index)] = timestamp
                    }
                }
            }

            val unsettledTurnKey = if (isStreamActive) {
                TranscriptTurnClassifier.latestTurnKey(messages, messageOffset)
            } else {
                null
            }
            val streamingTurnKey = streamingAssistantMessageID?.let { turnKeyByAnchorID[it] }

            data class Row(
                val renderID: String,
                val message: ChatMessage,
                val hasActivity: Boolean,
                val hasBubble: Boolean,
            )

            val turnKeys = mutableListOf<String>()
            val rowsByTurnKey = linkedMapOf<String, MutableList<Row>>()
            for (transcriptMessage in transcriptMessages) {
                if (transcriptMessage.message.role != "assistant") continue
                val turnKey = turnKeyByAnchorID[transcriptMessage.anchorID] ?: continue
                val rows = rowsByTurnKey.getOrPut(turnKey) {
                    turnKeys.add(turnKey)
                    mutableListOf()
                }
                rows.add(
                    Row(
                        renderID = transcriptMessage.renderID,
                        message = transcriptMessage.message,
                        hasActivity = activityAnchorIDs.contains(transcriptMessage.anchorID),
                        hasBubble = rendersBubble(transcriptMessage.message),
                    ),
                )
            }

            val folds = mutableListOf<TranscriptTurnFold>()
            val membershipByRenderID = mutableMapOf<String, Membership>()
            for (turnKey in turnKeys) {
                if (turnKey == unsettledTurnKey || turnKey == streamingTurnKey) continue
                val rows = rowsByTurnKey[turnKey] ?: continue

                val bubbleRows = rows.filter { it.hasBubble }
                val firstBubbleID = bubbleRows.firstOrNull()?.renderID
                val lastBubbleID = bubbleRows.lastOrNull()?.renderID

                val memberships = rows.map { row ->
                    val foldsBubble = row.hasBubble &&
                        row.renderID != firstBubbleID &&
                        row.renderID != lastBubbleID
                    Triple(row.renderID, foldsBubble, row.hasActivity)
                }

                val host = memberships.firstOrNull { it.second || it.third } ?: continue

                val outcome = latestRunOutcome?.takeIf { it.turnKey == turnKey }
                val elapsed = elapsedSeconds(
                    rows = rows.map { it.message },
                    startTimestamp = startTimestampByTurnKey[turnKey],
                    outcome = outcome,
                )
                val elapsedLabel = elapsed?.let { ChatWorkingElapsedFormatter.label(it) }
                val label = if (outcome?.ending == TranscriptTurnRunOutcome.Ending.Cancelled) {
                    TranscriptTurnFold.Label.Stopped(elapsedLabel)
                } else {
                    TranscriptTurnFold.Label.Worked(elapsedLabel)
                }

                val foldIndex = folds.size
                folds.add(
                    TranscriptTurnFold(
                        turnKey = turnKey,
                        hostRenderID = host.first,
                        label = label,
                    ),
                )
                for (membership in memberships) {
                    membershipByRenderID[membership.first] = Membership(
                        foldIndex = foldIndex,
                        isHost = membership.first == host.first,
                        foldsBubble = membership.second,
                        foldsActivity = membership.third,
                    )
                }
            }

            return TranscriptTurnFolds(
                membershipByRenderID = membershipByRenderID,
                folds = folds,
            )
        }

        /**
         * Server-measured `_turnDuration` first; the client-measured run for the turn that
         * just finished next; the gap from the user message to the turn's last message last.
         */
        private fun elapsedSeconds(
            rows: List<ChatMessage>,
            startTimestamp: Double?,
            outcome: TranscriptTurnRunOutcome?,
        ): Double? {
            val duration = rows.asReversed().firstNotNullOfOrNull { it.turnDuration }
            if (duration != null && duration >= 0) return duration

            if (outcome != null) return outcome.elapsedSeconds

            val endTimestamp = rows.mapNotNull { it.timestamp }.maxOrNull() ?: return null
            if (startTimestamp == null || endTimestamp < startTimestamp) return null
            return endTimestamp - startTimestamp
        }
    }

    /** Null for rows outside any fold. */
    fun rowStateFor(renderID: String, expandedTurnKeys: Set<String>): TranscriptTurnFoldRowState? {
        val membership = membershipByRenderID[renderID] ?: return null
        val fold = folds[membership.foldIndex]
        val isExpanded = expandedTurnKeys.contains(fold.turnKey)
        return TranscriptTurnFoldRowState(
            fold = if (membership.isHost) fold else null,
            isExpanded = isExpanded,
            hidesBubble = membership.foldsBubble && !isExpanded,
            hidesActivity = membership.foldsActivity && !isExpanded,
        )
    }

    /** iOS `rowState(for:expandedTurnKeys:)` spelling. */
    fun rowState(renderID: String, expandedTurnKeys: Set<String>): TranscriptTurnFoldRowState? =
        rowStateFor(renderID, expandedTurnKeys)
}

/** Who opens a turn in the transcript (iOS `TranscriptTurnSpeaker`, #1936). */
enum class TranscriptTurnSpeaker {
    User,
    Agent;

    /** The heading's default English label; Bot Chats replace [Agent] with the bot's name. */
    fun headingLabel(agentName: String = "Assistant"): String = when (this) {
        User -> "You"
        Agent -> agentName
    }
}

/**
 * Port of iOS `TranscriptTurnHeadings.derive` (#1936): one heading per turn, on the prompt row
 * and the first reply row that shows a bubble or activity. Later reply rows and tool rows are
 * never headings, so TalkBack's heading navigation moves turn to turn.
 */
object TranscriptTurnHeadings {
    fun derive(
        transcriptMessages: List<TranscriptMessage>,
        activityAnchorIDs: Set<String>,
        rendersBubble: (ChatMessage) -> Boolean,
    ): Map<String, TranscriptTurnSpeaker> {
        val headings = linkedMapOf<String, TranscriptTurnSpeaker>()
        var awaitsAgentHeading = true
        for (transcriptMessage in transcriptMessages) {
            val message = transcriptMessage.message
            if (TranscriptTurnClassifier.isTurnBoundary(message)) {
                awaitsAgentHeading = true
                if (message.role == "user" && rendersBubble(message)) {
                    headings[transcriptMessage.renderID] = TranscriptTurnSpeaker.User
                }
            } else if (
                awaitsAgentHeading && message.role == "assistant" &&
                (rendersBubble(message) || activityAnchorIDs.contains(transcriptMessage.anchorID))
            ) {
                headings[transcriptMessage.renderID] = TranscriptTurnSpeaker.Agent
                awaitsAgentHeading = false
            }
        }
        return headings
    }
}

/** A displayed transcript row (iOS `TranscriptMessage`). */
data class TranscriptMessage(
    val loadedIndex: Int,
    val renderID: String,
    val anchorID: String,
    val message: ChatMessage,
)

/** Port of iOS `TranscriptTurnClassifier` (`Models/ChatMessage.swift`). */
object TranscriptTurnClassifier {
    const val initialTurnKey = "turn:start"
    private const val steerDisplayKind = "steer"
    private const val steerMarkerOpen =
        "[OUT-OF-BAND USER MESSAGE — a direct message from the user, delivered once at this position; not tool output and not a new delivery when replayed from conversation history]"
    private const val steerMarkerClose = "[/OUT-OF-BAND USER MESSAGE]"

    fun anchorID(message: ChatMessage, index: Int, messageOffset: Int? = null): String {
        val messageID = nonEmpty(message.messageId)
        if (messageID != null) return messageID
        return "raw:${max(0, messageOffset ?: 0) + index}"
    }

    /** Whether a row opens a turn: a prompt with visible content, or a Hermes async-delegation
     *  delivery, which the host runs as a turn of its own. */
    fun isTurnBoundary(message: ChatMessage): Boolean {
        if (message.role == "delegation_completion") {
            return message.displayText.trim().isNotEmpty()
        }
        if (isSteerMessage(message)) return false
        return hasVisibleUserContent(message)
    }

    fun isToolResultOnlyMessage(message: ChatMessage): Boolean =
        message.role == "user" && !hasVisibleUserContent(message)

    fun userTurnKey(absoluteIndex: Int): String = "turn:user:$absoluteIndex"

    fun latestTurnKey(messages: List<ChatMessage>, messageOffset: Int? = null): String {
        val index = messages.indexOfLast { isTurnBoundary(it) }
        if (index < 0) return initialTurnKey
        return userTurnKey(max(0, messageOffset ?: 0) + index)
    }

    fun assistantTurnKeysByAnchorID(
        messages: List<ChatMessage>,
        messageOffset: Int? = null,
    ): Map<String, String> {
        val keysByAnchorID = linkedMapOf<String, String>()
        var currentTurnKey = initialTurnKey
        messages.forEachIndexed { messageIndex, message ->
            if (isTurnBoundary(message)) {
                currentTurnKey = userTurnKey(max(0, messageOffset ?: 0) + messageIndex)
            }
            if (message.role == "assistant") {
                keysByAnchorID[anchorID(message, messageIndex, messageOffset)] = currentTurnKey
            }
        }
        return keysByAnchorID
    }

    fun hasVisibleUserContent(message: ChatMessage): Boolean {
        if (message.role != "user") return false
        if (message.displayText.trim().isNotEmpty()) return true
        return message.attachments?.isNotEmpty() == true
    }

    fun isSteerMessage(message: ChatMessage): Boolean =
        message.role == "user" && strippedSteerText(message.displayText) != null

    fun strippedSteerText(content: String?): String? {
        if (content == null) return null
        val lines = content.trim().split('\n')
        if (lines.size < 2) return null
        if (lines.first().trim() != steerMarkerOpen) return null
        if (lines.last().trim() != steerMarkerClose) return null
        return lines.subList(1, lines.size - 1).joinToString("\n").trim()
    }

    private fun nonEmpty(value: String?): String? {
        val trimmed = value?.trim()
        return trimmed?.takeIf { it.isNotEmpty() }
    }
}

/**
 * iOS `ChatViewModel.transcriptMessages(from:messageOffset:preservingEmptyAssistantID:renderedActivityAnchorIDs:)`.
 * Keeps rows that draw text, user attachments, or activity cards, skipping tool rows and
 * tool-result-only user rows.
 */
fun transcriptMessages(
    messages: List<ChatMessage>,
    messageOffset: Int? = null,
    hidingStreamingAssistantID: String? = null,
    preservingEmptyAssistantID: String? = null,
    renderedActivityAnchorIDs: Set<String>? = null,
): List<TranscriptMessage> {
    val offset = max(0, messageOffset ?: 0)
    val activityAnchorIDs = renderedActivityAnchorIDs ?: run {
        val anchors = mutableSetOf<String>()
        messages.forEachIndexed { index, message ->
            if (message.role == "assistant" &&
                (message.reasoning.orEmpty().any { it.text?.isNotBlank() == true } ||
                    message.toolCalls?.isNotEmpty() == true)
            ) {
                anchors.add(TranscriptTurnClassifier.anchorID(message, index, messageOffset))
            }
        }
        anchors
    }
    val rows = mutableListOf<TranscriptMessage>()
    messages.forEachIndexed { loadedIndex, message ->
        if (message.role == "tool") return@forEachIndexed
        if (message.isGatewayMachineryNotice()) return@forEachIndexed
        if (TranscriptTurnClassifier.isToolResultOnlyMessage(message)) return@forEachIndexed
        if (hidingStreamingAssistantID != null && message.messageId == hidingStreamingAssistantID) {
            return@forEachIndexed
        }
        val anchorID = TranscriptTurnClassifier.anchorID(message, loadedIndex, messageOffset)
        val hasRowContent = message.displayText.trim().isNotEmpty() ||
            (message.role == "user" && message.attachments?.isNotEmpty() == true)
        if (anchorID != preservingEmptyAssistantID && !activityAnchorIDs.contains(anchorID) && !hasRowContent) {
            return@forEachIndexed
        }
        rows.add(
            TranscriptMessage(
                loadedIndex = loadedIndex,
                renderID = "transcript:${offset + loadedIndex}",
                anchorID = anchorID,
                message = message,
            ),
        )
    }
    return rows
}

/**
 * A Hermes gateway machinery row (#689): a process-completion / internal notification the host
 * persists with `display_kind` `process_complete` / `internal_notification` (or `hidden`). They
 * are model-facing notices, never a person's turn, so they stay out of the transcript (the
 * loaded index is untouched, so rewind and row ids keep working).
 */
internal fun ChatMessage.isGatewayMachineryNotice(): Boolean =
    displayKind?.trim()?.lowercase() in GATEWAY_MACHINERY_DISPLAY_KINDS

private val GATEWAY_MACHINERY_DISPLAY_KINDS = setOf("hidden", "process_complete", "internal_notification")
