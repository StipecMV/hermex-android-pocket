package com.uzairansar.hermex.core.model

import com.uzairansar.hermex.transport.HermesSessionRevision
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.descriptors.element
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.time.Instant

@Serializable
data class HealthResponse(
    val status: String? = null,
    /** The host release `/health` reports; optional because older hosts omit it. */
    val version: String? = null,
)

/**
 * `GET /api/auth/status` (iOS `AuthStatusResponse` in `Models/ServerInfo.swift`).
 *
 * Finer-grained capabilities newer servers report stay optional so older servers that omit them
 * decode unchanged. `password_auth_enabled == false` (and only an explicit false) marks a
 * passkey-only server we can't sign into yet (#255); a missing value means "unknown" → treat as
 * today. `oidc_enabled` is set when the server offers single sign-on and `trusted_auth_enabled`
 * when an identity proxy in front of the server authenticates the request: `is_auth_enabled()`
 * upstream covers password, OIDC *and* trusted-header, so "auth on, password off" on its own never
 * meant passkeys (#3).
 */
@Serializable
data class AuthStatusResponse(
    @SerialName("auth_enabled") val authEnabled: Boolean? = null,
    @SerialName("logged_in") val loggedIn: Boolean? = null,
    @SerialName("password_auth_enabled") val passwordAuthEnabled: Boolean? = null,
    @SerialName("oidc_enabled") val oidcEnabled: Boolean? = null,
    @SerialName("trusted_auth_enabled") val trustedAuthEnabled: Boolean? = null,
) {
    /**
     * The server already considers this client signed in. Trusted-header deployments authenticate
     * at the proxy, so there is no credential for the app to send and no login step to perform
     * (iOS `AuthStatusResponse.isAlreadySignedIn`).
     */
    val isAlreadySignedIn: Boolean get() = loggedIn == true
}

@Serializable
data class LoginResponse(
    val ok: Boolean? = null,
    val error: String? = null,
)

/**
 * `POST /api/auth/ws-ticket`: the single-use ticket an `/api/ws` upgrade presents as a
 * subprotocol (iOS `HermesREST.gatewayUpgrade` reads `ticket`). Every field is optional and the
 * shape tolerates extras, because an older dashboard may answer with only the ticket.
 */
@Serializable
data class WsTicketResponse(
    val ticket: String? = null,
    @SerialName("expires_in") val expiresIn: Int? = null,
    val error: String? = null,
)

@Serializable
data class SessionsResponse(
    val sessions: List<SessionSummary>? = null,
    @SerialName("cli_count") val cliCount: Int? = null,
    @SerialName("archived_count") val archivedCount: Int? = null,
    @SerialName("server_time") val serverTime: Double? = null,
    @SerialName("server_tz") val serverTz: String? = null,
    /** A paged read's row count; `GET /api/sessions` sends it beside `sessions`. */
    @Serializable(with = LossyNullableIntSerializer::class)
    val total: Int? = null,
    /** Whether `all_profiles=1` was honoured; false means the reply lists `active_profile` alone. */
    @SerialName("all_profiles") val allProfiles: Boolean? = null,
    @SerialName("active_profile") val activeProfile: String? = null,
)

@Serializable
data class SessionSearchResponse(
    val sessions: List<SessionSummary>? = null,
    val query: String? = null,
    val count: Int? = null,
)

@Serializable
data class SessionResponse(
    val session: SessionDetail? = null,
)

@Serializable
data class SessionMutationResponse(
    val ok: Boolean? = null,
    val session: SessionSummary? = null,
    val error: String? = null,
)

@Serializable
data class SessionClearResponse(
    val ok: Boolean? = null,
    val session: SessionDetail? = null,
    val error: String? = null,
)

@Serializable
data class SessionBranchResponse(
    @SerialName("session_id") val sessionId: String? = null,
    val title: String? = null,
    @SerialName("parent_session_id") val parentSessionId: String? = null,
    val error: String? = null,
)

@Serializable
data class SessionCompressResponse(
    val ok: Boolean? = null,
    val session: SessionDetail? = null,
    val summary: SessionCompressionSummary? = null,
    @SerialName("focus_topic") val focusTopic: String? = null,
    val error: String? = null,
)

@Serializable
data class SessionCompressionSummary(
    val headline: String? = null,
    @SerialName("token_line") val tokenLine: String? = null,
    val note: String? = null,
    @SerialName("reference_message") val referenceMessage: String? = null,
)

@Serializable
data class SessionUndoResponse(
    val ok: Boolean? = null,
    @SerialName("removed_count") val removedCount: Int? = null,
    @SerialName("removed_preview") val removedPreview: String? = null,
    val error: String? = null,
)

@Serializable
data class SessionRetryResponse(
    val ok: Boolean? = null,
    @SerialName("last_user_text") val lastUserText: String? = null,
    @SerialName("removed_count") val removedCount: Int? = null,
    val error: String? = null,
)

@Serializable
data class SessionStatusResponse(
    val active: Boolean? = null,
    @SerialName("session_id") val sessionId: String? = null,
    @SerialName("stream_id") val streamId: String? = null,
    @SerialName("active_stream_id") val activeStreamId: String? = null,
    @SerialName("is_streaming") val isStreaming: Boolean? = null,
    @SerialName("replay_available") val replayAvailable: Boolean? = null,
    @SerialName("pending_user_message") val pendingUserMessage: String? = null,
    val error: String? = null,
)

@Serializable
data class SessionUsageResponse(
    @Serializable(with = LossyNullableIntSerializer::class)
    @SerialName("input_tokens") val inputTokens: Int? = null,
    @Serializable(with = LossyNullableIntSerializer::class)
    @SerialName("output_tokens") val outputTokens: Int? = null,
    @Serializable(with = LossyNullableIntSerializer::class)
    @SerialName("total_tokens") val totalTokens: Int? = null,
    @SerialName("estimated_cost") val estimatedCost: Double? = null,
    val model: String? = null,
    val error: String? = null,
)

@Serializable
data class SessionSummary(
    @SerialName("session_id") val sessionId: String? = null,
    val title: String? = null,
    val workspace: String? = null,
    val model: String? = null,
    @SerialName("model_provider") val modelProvider: String? = null,
    @Serializable(with = LossyNullableIntSerializer::class)
    @SerialName("message_count") val messageCount: Int? = null,
    @SerialName("created_at") val createdAt: Double? = null,
    @SerialName("updated_at") val updatedAt: Double? = null,
    @SerialName("last_message_at") val lastMessageAt: Double? = null,
    val pinned: Boolean? = null,
    val archived: Boolean? = null,
    @SerialName("project_id") val projectId: String? = null,
    val profile: String? = null,
    @Serializable(with = LossyNullableIntSerializer::class)
    @SerialName("input_tokens") val inputTokens: Int? = null,
    @Serializable(with = LossyNullableIntSerializer::class)
    @SerialName("output_tokens") val outputTokens: Int? = null,
    @SerialName("estimated_cost") val estimatedCost: Double? = null,
    @Serializable(with = LossyNullableDoubleSerializer::class)
    @SerialName("tps") val tokensPerSecond: Double? = null,
    @SerialName("active_stream_id") val activeStreamId: String? = null,
    @SerialName("is_streaming") val isStreaming: Boolean? = null,
    @SerialName("is_cli_session") val isCliSession: Boolean? = null,
    @SerialName("source_tag") val sourceTag: String? = null,
    @SerialName("raw_source") val rawSource: String? = null,
    @SerialName("session_source") val sessionSource: String? = null,
    @SerialName("source_label") val sourceLabel: String? = null,
    @SerialName("parent_session_id") val parentSessionId: String? = null,
    @SerialName("relationship_type") val relationshipType: String? = null,
    @SerialName("read_only") val readOnly: Boolean? = null,
    @SerialName("is_read_only") val isReadOnly: Boolean? = null,
    @SerialName("match_type") val matchType: String? = null,
    /** The server's content-search excerpt (`match_preview`): already cut and elided. */
    @SerialName("match_preview") val matchPreview: String? = null,
    /** A compressed chain's root id: the scan lists both the tip and the root it names. */
    @SerialName("_lineage_root_id") val lineageRootId: String? = null,
    /**
     * What a Hermes host's row carries beyond a webui one (iOS `SessionSummary.Hermes`): the
     * identity it merges with the rest of the list by. Never decoded from a webui reply — a
     * Hermes host's load and its search results stamp it ([asHermesRow]).
     */
    val hermes: Hermes? = null,
) {
    @Serializable
    data class Hermes(
        /** The row's identity across a legacy compression chain, whose tip `sessionId` names. */
        val lineageRoot: String,
        /** The host's read mark (iOS `SessionSummary.Hermes.unread`): absent reads as read. */
        val unread: Boolean = false,
        /** A bot's own Bot Chat, hidden from the list (iOS `isBotChat`). */
        val isBotChat: Boolean = false,
        /**
         * The row's `runtime_revision` and `runtime_generation`, which fence the row's next
         * sidebar write (#558); absent when the host did not list them.
         */
        val runtimeRevision: Int? = null,
        val runtimeGeneration: Int? = null,
    )

    /**
     * The row's identity (iOS `SessionSummary.id`): on a Hermes host the compression lineage's
     * root, so a chain's tip and its root merge into the one row; otherwise its `sessionId`.
     */
    val stableId: String
        get() = hermes?.lineageRoot?.takeIf { it.isNotBlank() }
            ?: sessionId?.takeIf { it.isNotBlank() }
            ?: "session-${title.orEmpty()}-${createdAt ?: updatedAt ?: lastMessageAt ?: 0.0}"

    /**
     * The same row as a Hermes host lists it (iOS `HermesSessionRow.summary(in:)` always sets
     * `hermes`): its identity is the lineage root it names, falling back to its own id.
     */
    fun asHermesRow(): SessionSummary =
        if (hermes != null) this
        else copy(hermes = Hermes(lineageRoot = lineageRootId?.takeIf { it.isNotBlank() } ?: stableId))

    val isDelegatedSubagentSession: Boolean
        get() = listOfNotNull(sourceTag, rawSource, sessionSource, sourceLabel)
            .map(String::trim)
            .any { it.equals("subagent", ignoreCase = true) }

    val isClaudeCodeSession: Boolean
        get() = listOfNotNull(sourceTag, rawSource)
            .map(String::trim)
            .any { it.equals("claude_code", ignoreCase = true) }

    val isSessionReadOnly: Boolean
        get() = isDelegatedSubagentSession || readOnly == true || isReadOnly == true
}

/**
 * The fence a stored-session sidebar write on this row is committed under (#558): the host's
 * `runtime_revision` and `runtime_generation` as the list row listed them, nil when the row
 * carries neither (a host that predates the fence, or a row cached without them). The write
 * reads the row itself in that case.
 */
val SessionSummary.fenceRevision: HermesSessionRevision?
    get() {
        val host = hermes ?: return null
        val revision = host.runtimeRevision ?: return null
        return HermesSessionRevision(revision, host.runtimeGeneration)
    }

@Serializable
data class SessionDetail(
    @SerialName("session_id") val sessionId: String? = null,
    val title: String? = null,
    val workspace: String? = null,
    val model: String? = null,
    @SerialName("model_provider") val modelProvider: String? = null,
    @Serializable(with = LossyNullableIntSerializer::class)
    @SerialName("message_count") val messageCount: Int? = null,
    @SerialName("created_at") val createdAt: Double? = null,
    @SerialName("updated_at") val updatedAt: Double? = null,
    @SerialName("last_message_at") val lastMessageAt: Double? = null,
    val pinned: Boolean? = null,
    val archived: Boolean? = null,
    @SerialName("project_id") val projectId: String? = null,
    val profile: String? = null,
    /** The folder the chat opens in; `MoveToHermesReconcile` reads it as the snapshot's folder. */
    val cwd: String? = null,
    /** A hidden row lists nowhere; a reconcile never plans a change for one. */
    val hidden: Boolean? = null,
    val messages: List<ChatMessage>? = null,
    @Serializable(with = LossyNullableIntSerializer::class)
    @SerialName("_messages_offset") val messagesOffset: Int? = null,
    @Serializable(with = LossyNullableIntSerializer::class)
    @SerialName("messagesOffset") val camelMessagesOffset: Int? = null,
    @Serializable(with = LossyNullableIntSerializer::class)
    @SerialName("_messagesOffset") val transformedMessagesOffset: Int? = null,
    @SerialName("_messages_truncated") val messagesTruncated: Boolean? = null,
    @SerialName("messages_truncated") val snakeMessagesTruncated: Boolean? = null,
    @SerialName("messagesTruncated") val camelMessagesTruncated: Boolean? = null,
    @SerialName("_messagesTruncated") val transformedMessagesTruncated: Boolean? = null,
    @Serializable(with = LossyNullableIntSerializer::class)
    @SerialName("context_length") val contextLength: Int? = null,
    @Serializable(with = LossyNullableIntSerializer::class)
    @SerialName("threshold_tokens") val thresholdTokens: Int? = null,
    @Serializable(with = LossyNullableIntSerializer::class)
    @SerialName("last_prompt_tokens") val lastPromptTokens: Int? = null,
    @Serializable(with = LossyNullableIntSerializer::class)
    @SerialName("input_tokens") val inputTokens: Int? = null,
    @Serializable(with = LossyNullableIntSerializer::class)
    @SerialName("output_tokens") val outputTokens: Int? = null,
    @SerialName("estimated_cost") val estimatedCost: Double? = null,
    @Serializable(with = LossyNullableDoubleSerializer::class)
    @SerialName("tps") val tokensPerSecond: Double? = null,
    @SerialName("active_stream_id") val activeStreamId: String? = null,
    @SerialName("is_streaming") val isStreaming: Boolean? = null,
    @SerialName("is_cli_session") val isCliSession: Boolean? = null,
    @SerialName("source_tag") val sourceTag: String? = null,
    @SerialName("raw_source") val rawSource: String? = null,
    @SerialName("session_source") val sessionSource: String? = null,
    @SerialName("source_label") val sourceLabel: String? = null,
    @SerialName("parent_session_id") val parentSessionId: String? = null,
    @SerialName("relationship_type") val relationshipType: String? = null,
    @SerialName("read_only") val readOnly: Boolean? = null,
    @SerialName("is_read_only") val isReadOnly: Boolean? = null,
    @SerialName("tool_calls") val toolCalls: List<PersistedToolCall>? = null,
    @Serializable(with = LossyNullableIntSerializer::class)
    @SerialName("compression_anchor_visible_idx") val compressionAnchorVisibleIdx: Int? = null,
    @SerialName("compression_anchor_message_key") val compressionAnchorMessageKey: CompressionAnchorMessageKey? = null,
    @SerialName("compression_anchor_summary") val compressionAnchorSummary: String? = null,
)

fun SessionDetail.resolvedMessagesOffset(loadedMessageCount: Int): Int {
    messagesOffset?.let { return it.coerceAtLeast(0) }
    camelMessagesOffset?.let { return it.coerceAtLeast(0) }
    transformedMessagesOffset?.let { return it.coerceAtLeast(0) }
    if (resolvedMessagesTruncated() && messageCount != null) {
        return (messageCount - loadedMessageCount).coerceAtLeast(0)
    }
    return 0
}

fun SessionDetail.hasOlderMessages(loadedMessageCount: Int): Boolean =
    resolvedMessagesOffset(loadedMessageCount) > 0 || resolvedMessagesTruncated()

fun SessionDetail.resolvedMessagesTruncated(): Boolean =
    messagesTruncated == true ||
        snakeMessagesTruncated == true ||
        camelMessagesTruncated == true ||
        transformedMessagesTruncated == true

object ChatMessagePageMerger {
    fun prependOlderMessages(
        olderMessages: List<ChatMessage>,
        currentMessages: List<ChatMessage>,
    ): List<ChatMessage> {
        val uniqueCurrentMessages = currentMessages
            .asReversed()
            .distinctBy { it.stablePageKey() }
            .asReversed()
        if (olderMessages.isEmpty()) return uniqueCurrentMessages
        val seenKeys = uniqueCurrentMessages.map { it.stablePageKey() }.toMutableSet()
        val uniqueOlderMessages = olderMessages.filter { message -> seenKeys.add(message.stablePageKey()) }
        return uniqueOlderMessages + uniqueCurrentMessages
    }

    private fun ChatMessage.stablePageKey(): String =
        messageId?.takeIf { it.isNotBlank() }
            ?: id?.takeIf { it.isNotBlank() }
            ?: listOf(
                role.orEmpty(),
                timestamp?.toString().orEmpty(),
                displayText,
            ).joinToString(separator = "\u001f")
}

@Serializable
data class CompressionAnchorMessageKey(
    val role: String? = null,
    val ts: Double? = null,
    val text: String? = null,
    val attachments: Int? = null,
)

data class CompressionAnchorMetadata(
    val visibleIdx: Int? = null,
    val messageKey: CompressionAnchorMessageKey? = null,
    val summary: String? = null,
)

fun SessionDetail.compressionAnchorMetadata(): CompressionAnchorMetadata? {
    if (
        compressionAnchorVisibleIdx == null &&
        compressionAnchorMessageKey == null &&
        compressionAnchorSummary == null
    ) {
        return null
    }
    return CompressionAnchorMetadata(
        visibleIdx = compressionAnchorVisibleIdx,
        messageKey = compressionAnchorMessageKey,
        summary = compressionAnchorSummary,
    )
}

data class CompressionReferenceCard(
    val referenceText: String,
    val afterMessageIndex: Int? = null,
)

object CompressionAnchorResolver {
    fun resolve(
        messages: List<ChatMessage>,
        messagesOffset: Int,
        metadata: CompressionAnchorMetadata?,
    ): CompressionReferenceCard? {
        metadata ?: return null
        val summary = metadata.summary.orEmpty().trim()
        if (metadata.visibleIdx == null && metadata.messageKey == null && summary.isBlank()) return null

        val referenceText = referenceText(messages, summary)
        if (!shouldShowReference(referenceText)) return null

        val candidateIndices = anchorCandidateIndices(messages)
        val anchorKey = metadata.messageKey
        if (anchorKey != null) {
            val matchedIndex = latestMatch(anchorKey, messages, candidateIndices)
            if (matchedIndex != null) return CompressionReferenceCard(referenceText, afterMessageIndex = matchedIndex)
        }

        val visibleIdx = metadata.visibleIdx
        if (visibleIdx != null && candidateIndices.isNotEmpty()) {
            val localIdx = visibleIdx - messagesOffset.coerceAtLeast(0)
            if (localIdx < 0) return CompressionReferenceCard(referenceText, afterMessageIndex = null)
            val clampedIdx = localIdx.coerceAtMost(candidateIndices.lastIndex)
            return CompressionReferenceCard(referenceText, afterMessageIndex = candidateIndices[clampedIdx])
        }

        return CompressionReferenceCard(referenceText, afterMessageIndex = null)
    }

    private fun referenceText(messages: List<ChatMessage>, summary: String): String {
        val normalizedSummary = normalizedWhitespace(summary)
        messages.asReversed().forEach { message ->
            if (classifyMarker(message) != MarkerKind.ContextCompaction) return@forEach
            val content = message.content.orEmpty()
            if (normalizedSummary.isBlank() || normalizedWhitespace(content).contains(normalizedSummary)) {
                return content
            }
        }
        return summary
    }

    private fun shouldShowReference(referenceText: String): Boolean {
        val trimmed = referenceText.trim()
        return trimmed.isNotEmpty() && !isContextCompactionText(trimmed)
    }

    private fun anchorCandidateIndices(messages: List<ChatMessage>): List<Int> =
        messages.indices.filter { index ->
            val message = messages[index]
            val role = message.role.orEmpty()
            if (role.isBlank() || role == "tool") return@filter false
            if (classifyMarker(message) != null) return@filter false

            val hasText = message.content?.isNotBlank() == true
            val hasAttachments = message.attachments?.isNotEmpty() == true
            if (hasText || hasAttachments) return@filter true

            if (role != "assistant") return@filter false
            val hasTools = message.toolCalls?.isNotEmpty() == true
            val hasReasoning = message.reasoning.orEmpty().any { it.text?.isNotBlank() == true }
            hasTools || hasReasoning
        }

    private data class CandidateKey(
        val role: String,
        val ts: Double?,
        val text: String,
        val attachments: Int,
    )

    private fun candidateKey(message: ChatMessage): CandidateKey? {
        val role = message.role?.takeIf { it.isNotBlank() && it != "tool" } ?: return null
        val normalizedText = normalizedAnchorText(message.content.orEmpty())
        val attachments = message.attachments?.size ?: 0
        val ts = message.timestamp
        if (normalizedText.isEmpty() && attachments == 0 && ts == null) return null
        return CandidateKey(role = role, ts = ts, text = normalizedText, attachments = attachments)
    }

    private fun latestMatch(
        anchorKey: CompressionAnchorMessageKey,
        messages: List<ChatMessage>,
        candidateIndices: List<Int>,
    ): Int? {
        for (index in candidateIndices.asReversed()) {
            val candidate = candidateKey(messages[index]) ?: continue
            if (candidate.role != anchorKey.role.orEmpty()) continue
            val anchorTs = anchorKey.ts
            if (anchorTs != null && candidate.ts != null && anchorTs != candidate.ts) continue
            if (candidate.text != anchorKey.text.orEmpty()) continue
            if (candidate.attachments != (anchorKey.attachments ?: 0)) continue
            return index
        }
        return null
    }

    fun normalizedAnchorText(text: String): String =
        normalizedWhitespace(text).take(160)

    private fun normalizedWhitespace(text: String): String =
        text.splitToSequence(Regex("\\s+"))
            .filter { it.isNotBlank() }
            .joinToString(" ")

    private enum class MarkerKind {
        ContextCompaction,
        PreservedTaskList,
    }

    private fun classifyMarker(message: ChatMessage): MarkerKind? {
        val role = message.role ?: return null
        if (role == "tool") return null
        val text = message.content.orEmpty().trim()
        if (role == "user" && text.startsWith(PRESERVED_TASK_LIST_PREFIX, ignoreCase = true)) {
            return MarkerKind.PreservedTaskList
        }
        if (isContextCompactionText(text)) return MarkerKind.ContextCompaction
        return null
    }

    private fun isContextCompactionText(text: String): Boolean {
        val trimmed = text.trim()
        return trimmed.startsWith("[context compaction", ignoreCase = true) ||
            trimmed.startsWith("context compaction", ignoreCase = true)
    }

    private const val PRESERVED_TASK_LIST_PREFIX = "[your active task list was preserved across context compression]"
}

@Serializable
data class ContextWindowSnapshot(
    @Serializable(with = LossyNullableIntSerializer::class)
    @SerialName("context_length") val contextLength: Int? = null,
    @Serializable(with = LossyNullableIntSerializer::class)
    @SerialName("threshold_tokens") val thresholdTokens: Int? = null,
    @Serializable(with = LossyNullableIntSerializer::class)
    @SerialName("last_prompt_tokens") val lastPromptTokens: Int? = null,
    @Serializable(with = LossyNullableIntSerializer::class)
    @SerialName("input_tokens") val inputTokens: Int? = null,
    @Serializable(with = LossyNullableIntSerializer::class)
    @SerialName("output_tokens") val outputTokens: Int? = null,
    @SerialName("estimated_cost") val estimatedCost: Double? = null,
    @Serializable(with = LossyNullableDoubleSerializer::class)
    @SerialName("tps") val tokensPerSecond: Double? = null,
) {
    val tokensUsed: Int?
        get() = lastPromptTokens ?: inputTokens

    val percentage: Double?
        get() {
            val used = tokensUsed ?: return null
            val total = contextLength?.takeIf { it > 0 } ?: return null
            return used.toDouble() / total.toDouble()
        }
}

fun SessionDetail.contextWindowSnapshot(): ContextWindowSnapshot? {
    val hasUsage = listOf(
        contextLength,
        thresholdTokens,
        lastPromptTokens,
        inputTokens,
        outputTokens,
        estimatedCost,
        tokensPerSecond,
    ).any { it != null }
    if (!hasUsage) return null
    return ContextWindowSnapshot(
        contextLength = contextLength,
        thresholdTokens = thresholdTokens,
        lastPromptTokens = lastPromptTokens,
        inputTokens = inputTokens,
        outputTokens = outputTokens,
        estimatedCost = estimatedCost,
        tokensPerSecond = tokensPerSecond,
    )
}

/**
 * A Hermes session's user text as its transcript shows it (#1012/#1644), and the chips it
 * names — the Kotlin twin of iOS `MessageAttachment.hermesReferences` (1a586d28, #404). The
 * image notes a host stores with a prompt's photos become chips; so does each `\n\n` block
 * that is a reference a Hermex send appends (the vision-tool pair or a lone `@file:` token).
 * The context footer the host saves after a prompt's `@file:` tokens is dropped. Text with
 * none of these comes back as it is — the caller keeps the original string and attachments.
 * The webui `[Attached files: …]` marker rule is separate and never reads these.
 */
object HermesReferences {
    private const val DEFAULT_IMAGE_CAPTION = "What do you see in this image?"

    private val IMAGE_REFERENCE =
        Regex("""\[The user attached an image: ([^\n]*)\]\n\[Examine it with the vision_analyze tool using image_url: ((?:/|[A-Za-z]:[\\/])[^\n]*)\]""")
    private val FILE_REFERENCE =
        Regex("""@file:(?:`([^`\n]+)`|"([^"\n]+)"|'([^'\n]+)'|(\S+))""")
    private val FOOTER =
        Regex("""(?:^|\n)--- (?:Context Warnings|Attached Context) ---[ \t]*(?:\n|$)""")
    private val NOTE =
        Regex("""\[The user (?:sent|attached) an image[\s\S]*?image_url: ([^\n]+?)(?: ~)?\](?:\n\n|$)""")
    private val HINT =
        Regex("""\[Image attached(?: at)?: ((?:/|[A-Za-z]:[\\/])[^\n]*)\]""")
    private val IMAGE_NAME_PREFIX = Regex("""^dashboard_\d{8}_\d{6}_[0-9a-f]{8}_""")
    private val FILE_UUID_PREFIX = Regex("""^[0-9A-Fa-f]{8}-(?:[0-9A-Fa-f]{4}-){3}[0-9A-Fa-f]{12}-""")
    private val TITLE_REFERENCE =
        Regex("""\[The user attached an image: ([^\]]*)\]|\[Examine it with the vision_analyze tool using image_url: [^\]]*\]|@file:(?:`([^`]+)`|"([^"]+)"|'([^']+)'|(\S+))|\[Image attached(?: at)?: ([^\]]*)\]|\[If you need a closer look, use vision_analyze with image_url: ([^\]]*?)(?: ~)?\]|\[The user sent an image[^\]]*\]|\[screenshot\]""")

    private val TITLE_MARKERS = listOf(
        "[The user attached an image: ",
        "[Examine it with the vision_analyze tool using image_url: ",
        "@file:",
        "[Image attached at: ",
        "[Image attached: ",
        "[The user sent an image",
        "[If you need a closer look, use vision_analyze with image_url: ",
        "[screenshot]",
    )

    data class Result(val text: String, val attachments: List<MessageAttachment>)

    /** The `(text, attachments)` pair for [content]; the original string when nothing matches. */
    fun inContent(content: String): Result {
        if (
            "@file:" !in content && "[The user attached an image" !in content &&
            "[The user sent an image" !in content && "[Image attached" !in content &&
            " Context ---" !in content && "--- Context Warnings ---" !in content
        ) {
            return Result(content, emptyList())
        }
        // The host saves its context footer ahead of native image hints, so they go first.
        val (notesText, notesPaths) = hostImageNotes(content)
        var text = notesText
        val footer = FOOTER.find(text)
        if (footer != null) text = text.substring(0, footer.range.first)
        val kept = mutableListOf<String>()
        val attachments = notesPaths.map { path ->
            MessageAttachment(name = hermesImageName(hostFileName(path)), path = path, isImage = true)
        }.toMutableList()
        for (block in text.split("\n\n")) {
            val line = block.trim()
            val image = IMAGE_REFERENCE.matchEntire(line)
            val file = if (image == null) FILE_REFERENCE.matchEntire(line) else null
            val filePath = file?.let { match ->
                match.groupValues.getOrNull(1)?.takeIf { it.isNotEmpty() }
                    ?: match.groupValues.getOrNull(2)?.takeIf { it.isNotEmpty() }
                    ?: match.groupValues.getOrNull(3)?.takeIf { it.isNotEmpty() }
                    ?: match.groupValues.getOrNull(4)?.takeIf { it.isNotEmpty() }
            }
            when {
                image != null -> attachments += MessageAttachment(
                    name = hermesImageName(image.groupValues[1]),
                    path = image.groupValues[2],
                    isImage = true,
                )
                filePath != null -> attachments += MessageAttachment(
                    name = hermesFileName(filePath),
                    path = filePath,
                    isImage = false,
                )
                else -> kept += block
            }
        }
        if (footer == null && attachments.isEmpty()) return Result(content, emptyList())
        return Result(kept.joinToString("\n\n").trimEnd(), attachments)
    }

    private fun hostImageNotes(content: String): Pair<String, List<String>> {
        var rest = content
        val paths = mutableListOf<String>()
        while (true) {
            val match = NOTE.find(rest) ?: break
            if (match.range.first != 0) break
            paths += match.groupValues[1].trim()
            rest = rest.substring(match.range.last + 1)
        }
        if (paths.isNotEmpty()) return rest to paths
        val gap = content.lastIndexOf("\n\n")
        if (gap < 0) return content to emptyList()
        val lines = content.substring(gap + 2).trim().split("\n")
        val hints = lines.takeWhile { HINT.matchEntire(it) != null }
        if (hints.isEmpty() || lines.drop(hints.size).any { it != "[screenshot]" }) {
            return content to emptyList()
        }
        val caption = content.substring(0, gap)
        val hintPaths = hints.mapNotNull { HINT.matchEntire(it)?.groupValues?.getOrNull(1) }
        return (if (caption.trim() == DEFAULT_IMAGE_CAPTION) "" else caption) to hintPaths
    }

    /**
     * A Hermes session's title or `preview` as a row and the chat header show it (#1046):
     * reference lines and host image notes dropped, cut references handled, the first
     * attachment's name standing in when no typed text is left. Display only.
     */
    fun title(text: String?): String? {
        val trimmedText = text?.trim().orEmpty()
        if (trimmedText.isEmpty()) return null
        if ('[' !in trimmedText && '@' !in trimmedText) return trimmedText
        val saved = inContent(trimmedText)
        val names = saved.attachments.mapNotNull { it.name }.toMutableList()
        var line = saved.text.replace(Regex("""\s+"""), " ")
        val cut = listOf("...", "…").firstOrNull { line.endsWith(it) }
        if (cut != null) line = line.dropLast(cut.length)
        val matches = TITLE_REFERENCE.findAll(line).toList()
        var cutInsideReference = cut != null && matches.lastOrNull()?.range?.last == line.lastIndex
        for ((index, match) in matches.withIndex()) {
            if (cutInsideReference && index == matches.lastIndex) continue
            val g = match.groupValues
            when {
                g.getOrNull(1)?.isNotEmpty() == true ->
                    names += hermesImageName(g[1])
                (g.getOrNull(2)?.isNotEmpty() == true || g.getOrNull(3)?.isNotEmpty() == true ||
                    g.getOrNull(4)?.isNotEmpty() == true || g.getOrNull(5)?.isNotEmpty() == true) -> {
                    val path = g.getOrNull(2)?.takeIf { it.isNotEmpty() }
                        ?: g.getOrNull(3)?.takeIf { it.isNotEmpty() }
                        ?: g.getOrNull(4)?.takeIf { it.isNotEmpty() }
                        ?: g.getOrNull(5)
                    names += hermesFileName(path.orEmpty())
                }
                g.getOrNull(6)?.isNotEmpty() == true || g.getOrNull(7)?.isNotEmpty() == true -> {
                    val path = g.getOrNull(6)?.takeIf { it.isNotEmpty() } ?: g.getOrNull(7)
                    names += hermesImageName(hostFileName(path.orEmpty()))
                }
            }
        }
        val stripped = StringBuilder(line)
        for (match in matches.asReversed()) stripped.delete(match.range.first, match.range.last + 1)
        var result = stripped.toString()
        if (cut != null) {
            val start = maxOf(result.lastIndexOf('['), result.lastIndexOf('@'))
            if (start >= 0) {
                val tail = result.substring(start)
                if (TITLE_MARKERS.any { marker -> marker.startsWith(tail) || tail.startsWith(marker) }) {
                    result = result.substring(0, start)
                    cutInsideReference = true
                }
            }
        }
        if (matches.isEmpty() && !cutInsideReference && saved.attachments.isEmpty() && saved.text == trimmedText) {
            return trimmedText
        }
        var typed = result.replace(Regex("""\s+"""), " ").trim()
        if (typed == DEFAULT_IMAGE_CAPTION) typed = ""
        if (typed.isNotEmpty()) return typed + if (cutInsideReference) "" else (cut ?: "")
        return names.firstOrNull()
    }

    private fun hermesImageName(name: String): String = name.replace(IMAGE_NAME_PREFIX, "")

    private fun hostFileName(path: String): String =
        path.split('/', '\\').lastOrNull()?.takeIf { it.isNotEmpty() } ?: path

    private fun hermesFileName(path: String): String =
        path.lastPathComponent().replace(FILE_UUID_PREFIX, "")
}

@Serializable(with = ChatMessageSerializer::class)
data class ChatMessage(
    val id: String? = null,
    val role: String? = null,
    val content: String? = null,
    val text: String? = null,
    val timestamp: Double? = null,
    val messageId: String? = null,
    val name: String? = null,
    val toolCallId: String? = null,
    val toolUseId: String? = null,
    val parts: List<JsonElement>? = null,
    val attachments: List<MessageAttachment>? = null,
    val reasoning: List<ReasoningSegment>? = null,
    @SerialName("tool_calls") val toolCalls: List<ToolCall>? = null,
    @SerialName("_turnTps") val turnTokensPerSecond: Double? = null,
    /** Server-measured wall-clock seconds for the whole turn (`_turnDuration`). */
    @SerialName("_turnDuration") val turnDuration: Double? = null,
    /**
     * The host's display kind for a saved row (iOS `ChatMessage.displayKind`): e.g.
     * `async_delegation_complete` marks a delegated-work completion card, `steer` a steer.
     * Absent on rows that carry none.
     */
    val displayKind: String? = null,
    /** The metadata that display kind carries (iOS `displayMetadata`), e.g. task counts. */
    val displayMetadata: JsonObject? = null,
) {
    val displayText: String
        get() = content ?: text ?: parts?.joinToString("\n") { it.toString() }.orEmpty()
}

fun ChatMessage.shouldRenderTranscriptItem(showThinkingAndToolCards: Boolean = true): Boolean {
    if (role == "tool") return false
    val hasText = displayText.trim().isNotEmpty()
    val hasAttachments = attachments?.isNotEmpty() == true
    if (role == "user") return hasText || hasAttachments

    val hasAccessoryCards = showThinkingAndToolCards &&
        (reasoning.orEmpty().any { it.text?.isNotBlank() == true } || toolCalls?.isNotEmpty() == true)
    return hasText || hasAttachments || hasAccessoryCards
}

object ChatMessageSerializer : KSerializer<ChatMessage> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("ChatMessage") {
        element<String?>("id")
        element<String?>("role")
        element<String?>("content")
        element<String?>("text")
        element<Double?>("timestamp")
        element<String?>("messageId")
        element<String?>("name")
        element<String?>("toolCallId")
        element<String?>("toolUseId")
        element<List<JsonElement>?>("parts")
        element<List<MessageAttachment>?>("attachments")
        element<List<ReasoningSegment>?>("reasoning")
        element<List<ToolCall>?>("toolCalls")
        element<Double?>("turnTokensPerSecond")
        element<Double?>("turnDuration")
        element<String?>("displayKind")
        element<JsonObject?>("displayMetadata")
    }

    override fun deserialize(decoder: Decoder): ChatMessage {
        val jsonDecoder = decoder as? JsonDecoder ?: return ChatMessage()
        val element = jsonDecoder.decodeJsonElement() as? JsonObject ?: return ChatMessage()
        val contentValue = element["content"]
        val contentParts = contentValue as? JsonArray
        val contentText = when (contentValue) {
            is JsonPrimitive -> contentValue.contentOrNull
            is JsonArray -> textContentFromParts(contentValue)
            is JsonObject -> contentValue.toString()
            else -> null
        }

        val decodedAttachments = decodeListOrNull<MessageAttachment>(jsonDecoder, element["attachments"])
        // A Hermes host's saved user row: the reference lines and image notes a send carried
        // become chips, and the text drops them (`hermesReferences`, #404). The webui marker
        // merge below still owns `[Attached files: …]`, so it runs on the cleaned text.
        val references = contentText?.let { HermesReferences.inContent(it) }
        val displayContent = references?.text
        val mergedAttachments = mergeAttachmentsWithAttachedFilesMarker(
            decodedAttachments,
            displayContent,
        )
        val displayKind = element["display_kind"].stringOrNull() ?: element["displayKind"].stringOrNull()
        val rawRole = element["role"].stringOrNull()
        // iOS `HermesTranscriptHistory`: an async delegation delivery is its own transcript row.
        val role = if (displayKind == "async_delegation_complete") "delegation_completion" else rawRole
        return ChatMessage(
            id = element["id"].stringOrNull() ?: element["message_id"].stringOrNull() ?: element["messageId"].stringOrNull(),
            role = role,
            content = displayContent,
            text = element["text"].stringOrNull(),
            timestamp = element["_ts"].doubleValueOrNull()
                ?: element["timestamp"].doubleValueOrNull()
                ?: element["ts"].doubleValueOrNull(),
            messageId = element["message_id"].stringOrNull() ?: element["messageId"].stringOrNull(),
            name = element["name"].stringOrNull(),
            toolCallId = element["tool_call_id"].stringOrNull() ?: element["toolCallId"].stringOrNull(),
            toolUseId = element["tool_use_id"].stringOrNull() ?: element["toolUseId"].stringOrNull(),
            parts = contentParts?.toList() ?: (element["parts"] as? JsonArray)?.toList(),
            attachments = mergeHermesReferenceChips(mergedAttachments, references?.attachments.orEmpty()),
            reasoning = decodeReasoning(jsonDecoder, element["reasoning"]),
            toolCalls = decodeListOrNull(jsonDecoder, element["tool_calls"] ?: element["toolCalls"]),
            turnTokensPerSecond = element["_turnTps"].doubleValueOrNull()
                ?: element["turn_tps"].doubleValueOrNull()
                ?: element["turnTps"].doubleValueOrNull(),
            turnDuration = element["_turnDuration"].doubleValueOrNull()
                ?: element["turn_duration"].doubleValueOrNull()
                ?: element["turnDuration"].doubleValueOrNull(),
            displayKind = displayKind,
            displayMetadata = (element["display_metadata"] ?: element["displayMetadata"]) as? JsonObject,
        )
    }

    override fun serialize(encoder: Encoder, value: ChatMessage) {
        val jsonEncoder = encoder as? JsonEncoder ?: return
        jsonEncoder.encodeJsonElement(
            buildJsonObject {
                value.id?.let { put("id", it) }
                value.messageId?.let { put("message_id", it) }
                value.role?.let { put("role", it) }
                value.content?.let { put("content", it) }
                value.text?.let { put("text", it) }
                value.timestamp?.let { put("timestamp", it) }
                value.name?.let { put("name", it) }
                value.toolCallId?.let { put("tool_call_id", it) }
                value.toolUseId?.let { put("tool_use_id", it) }
                value.parts?.let { put("parts", jsonEncoder.json.encodeToJsonElement(it)) }
                value.attachments?.let { put("attachments", jsonEncoder.json.encodeToJsonElement(it)) }
                value.reasoning?.let { put("reasoning", jsonEncoder.json.encodeToJsonElement(it)) }
                value.toolCalls?.let { put("tool_calls", jsonEncoder.json.encodeToJsonElement(it)) }
                value.turnTokensPerSecond?.let { put("_turnTps", it) }
                value.turnDuration?.let { put("_turnDuration", it) }
                value.displayKind?.let { put("display_kind", it) }
                value.displayMetadata?.let { put("display_metadata", jsonEncoder.json.encodeToJsonElement(it)) }
            },
        )
    }

    private inline fun <reified T> decodeListOrNull(jsonDecoder: JsonDecoder, element: JsonElement?): List<T>? {
        if (element !is JsonArray) return null
        return runCatching { jsonDecoder.json.decodeFromJsonElement<List<T>>(element) }.getOrNull()
    }

    private fun decodeReasoning(jsonDecoder: JsonDecoder, element: JsonElement?): List<ReasoningSegment>? =
        when (element) {
            is JsonPrimitive -> element.contentOrNull?.let { listOf(ReasoningSegment(text = it)) }
            is JsonArray -> runCatching { jsonDecoder.json.decodeFromJsonElement<List<ReasoningSegment>>(element) }.getOrNull()
            is JsonObject -> listOf(
                ReasoningSegment(
                    text = element["text"].stringOrNull()
                        ?: element["content"].stringOrNull()
                        ?: element["summary"].stringOrNull(),
                ),
            )
            else -> null
        }

    private fun textContentFromParts(parts: JsonArray): String? {
        val text = parts.joinToString(separator = "") { part ->
            when (part) {
                is JsonPrimitive -> part.contentOrNull.orEmpty()
                is JsonObject -> {
                    val type = part["type"].stringOrNull()
                    if (type == "text") (part["text"] as? JsonPrimitive)?.contentOrNull.orEmpty() else ""
                }
                else -> ""
            }
        }.trim()
        return text.takeIf { it.isNotEmpty() }
    }

    /**
     * The decoded and marker-inferred attachments plus the chips the saved text named
     * (`hermesReferences`), iOS `displayed`'s `chips.isEmpty ? message.attachments :
     * (message.attachments ?? []) + chips`. A null stays null when neither side has any.
     */
    private fun mergeHermesReferenceChips(
        attachments: List<MessageAttachment>?,
        chips: List<MessageAttachment>,
    ): List<MessageAttachment>? =
        if (chips.isEmpty()) attachments else (attachments.orEmpty() + chips).takeIf { it.isNotEmpty() }

    private fun mergeAttachmentsWithAttachedFilesMarker(
        decodedAttachments: List<MessageAttachment>?,
        content: String?,
    ): List<MessageAttachment>? {
        val inferredAttachments = inferredAttachmentsFromAttachedFilesMarker(content)
        if (decodedAttachments.isNullOrEmpty()) return inferredAttachments
        if (inferredAttachments.isNullOrEmpty()) return decodedAttachments

        val availableInferred = inferredAttachments.mapIndexed { index, attachment -> index to attachment }.toMutableList()
        return decodedAttachments.mapIndexed { index, attachment ->
            if (!attachment.path.isNullOrBlank()) return@mapIndexed attachment
            val matchIndex = attachment.identityKey?.let { key ->
                availableInferred.indexOfFirst { (_, inferred) -> inferred.identityKey == key }
            }?.takeIf { it >= 0 } ?: availableInferred.indexOfFirst { (offset, _) -> offset == index }
            if (matchIndex < 0) return@mapIndexed attachment

            val inferred = availableInferred.removeAt(matchIndex).second
            MessageAttachment(
                name = attachment.name.nonBlank() ?: inferred.name,
                path = inferred.path.nonBlank(),
                mime = attachment.mime ?: inferred.mime,
                size = attachment.size ?: inferred.size,
                isImage = attachment.isImage ?: inferred.isImage,
            )
        }
    }

    private fun inferredAttachmentsFromAttachedFilesMarker(content: String?): List<MessageAttachment>? {
        val marker = attachedFilesMarker(content) ?: return null
        val fallbackDirectory = marker.references
            .firstOrNull { it.contains('/') || it.contains('\\') }
            ?.parentPath()
            ?.takeIf { it.isNotBlank() }

        val attachments = marker.references.map { reference ->
            val name = reference.lastPathComponent()
            val path = when {
                reference.contains('/') || reference.contains('\\') -> reference
                reference.isImageReference() && !fallbackDirectory.isNullOrBlank() -> "$fallbackDirectory/$name"
                else -> null
            }
            MessageAttachment(
                name = name,
                path = path,
                isImage = reference.isImageReference(),
            )
        }

        return attachments.takeIf { it.isNotEmpty() }
    }

    private data class AttachedFilesMarker(
        val references: List<String>,
    )

    private fun attachedFilesMarker(content: String?): AttachedFilesMarker? {
        val value = content ?: return null
        val markerStart = value.lastIndexOf("[Attached files:")
        if (markerStart < 0) return null
        val close = value.indexOf(']', startIndex = markerStart)
        if (close < 0) return null
        if (value.substring(close + 1).trim().isNotEmpty()) return null
        val references = value
            .substring(markerStart + "[Attached files:".length, close)
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        return references.takeIf { it.isNotEmpty() }?.let(::AttachedFilesMarker)
    }
}

private val MessageAttachment.identityKey: String?
    get() {
        val raw = listOf(name, path)
            .mapNotNull { it.nonBlank() }
            .firstOrNull()
            ?: return null
        return raw.lastPathComponent().lowercase().takeIf { it.isNotBlank() }
    }

private fun String?.nonBlank(): String? =
    this?.trim()?.takeIf { it.isNotBlank() }

private fun String.lastPathComponent(): String {
    val normalized = replace('\\', '/').trimEnd('/')
    return normalized.substringAfterLast('/', normalized).takeIf { it.isNotBlank() } ?: this
}

private fun String.parentPath(): String? {
    val normalized = replace('\\', '/').trimEnd('/')
    val index = normalized.lastIndexOf('/')
    return if (index > 0) normalized.substring(0, index) else null
}

private fun String.isImageReference(): Boolean =
    lastPathComponent()
        .substringAfterLast('.', missingDelimiterValue = "")
        .lowercase() in imageReferenceExtensions

private val imageReferenceExtensions = setOf(
    "jpg",
    "jpeg",
    "png",
    "gif",
    "webp",
    "heic",
    "heif",
    "bmp",
    "tiff",
    "tif",
)

@Serializable(with = ReasoningSegmentSerializer::class)
data class ReasoningSegment(
    val text: String? = null,
)

object ReasoningSegmentSerializer : KSerializer<ReasoningSegment> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("ReasoningSegment") {
        element<String?>("text")
    }

    override fun deserialize(decoder: Decoder): ReasoningSegment {
        val jsonDecoder = decoder as? JsonDecoder ?: return ReasoningSegment()
        return when (val element = jsonDecoder.decodeJsonElement()) {
            is JsonPrimitive -> ReasoningSegment(text = element.contentOrNull)
            is JsonObject -> ReasoningSegment(
                text = element["text"]?.jsonPrimitive?.contentOrNull
                    ?: element["content"]?.jsonPrimitive?.contentOrNull
                    ?: element["summary"]?.jsonPrimitive?.contentOrNull,
            )
            else -> ReasoningSegment()
        }
    }

    override fun serialize(encoder: Encoder, value: ReasoningSegment) {
        val jsonEncoder = encoder as? JsonEncoder ?: return
        jsonEncoder.encodeJsonElement(buildJsonObject {
            value.text?.let { put("text", it) }
        })
    }
}

@Serializable(with = MessageAttachmentSerializer::class)
data class MessageAttachment(
    val name: String? = null,
    val path: String? = null,
    val mime: String? = null,
    val size: Int? = null,
    val isImage: Boolean? = null,
)

object MessageAttachmentSerializer : KSerializer<MessageAttachment> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("MessageAttachment") {
        element<String?>("name")
        element<String?>("path")
        element<String?>("mime")
        element<Int?>("size")
        element<Boolean?>("isImage")
    }

    override fun deserialize(decoder: Decoder): MessageAttachment {
        val jsonDecoder = decoder as? JsonDecoder ?: return MessageAttachment()
        return when (val element = jsonDecoder.decodeJsonElement()) {
            is JsonPrimitive -> MessageAttachment(name = element.contentOrNull)
            is JsonObject -> MessageAttachment(
                name = element["name"]?.jsonPrimitive?.contentOrNull
                    ?: element["filename"]?.jsonPrimitive?.contentOrNull,
                path = element["path"]?.jsonPrimitive?.contentOrNull,
                mime = element["mime"]?.jsonPrimitive?.contentOrNull,
                size = element["size"]?.jsonPrimitive?.intOrNull,
                isImage = element["isImage"]?.jsonPrimitive?.booleanOrNull
                    ?: element["is_image"]?.jsonPrimitive?.booleanOrNull,
            )
            else -> MessageAttachment()
        }
    }

    override fun serialize(encoder: Encoder, value: MessageAttachment) {
        val jsonEncoder = encoder as? JsonEncoder ?: return
        jsonEncoder.encodeJsonElement(
            buildJsonObject {
                value.name?.let { put("name", it) }
                value.path?.let { put("path", it) }
                value.mime?.let { put("mime", it) }
                value.size?.let { put("size", it) }
                value.isImage?.let { put("isImage", it) }
            },
        )
    }
}

@Serializable(with = ToolCallFunctionSerializer::class)
data class ToolCallFunction(
    val name: String? = null,
    val arguments: String? = null,
)

object ToolCallFunctionSerializer : KSerializer<ToolCallFunction> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("ToolCallFunction") {
        element<String?>("name")
        element<String?>("arguments")
    }

    override fun deserialize(decoder: Decoder): ToolCallFunction {
        val jsonDecoder = decoder as? JsonDecoder ?: return ToolCallFunction()
        val element = jsonDecoder.decodeJsonElement() as? JsonObject ?: return ToolCallFunction()
        val name = element["name"].stringOrNull()
        val argumentsRaw = element["arguments"] ?: element["args"]
        val argumentsString = when (argumentsRaw) {
            is JsonPrimitive -> argumentsRaw.contentOrNull
            is JsonObject, is JsonArray -> argumentsRaw.toString()
            else -> null
        }
        return ToolCallFunction(
            name = name,
            arguments = argumentsString,
        )
    }

    override fun serialize(encoder: Encoder, value: ToolCallFunction) {
        val jsonEncoder = encoder as? JsonEncoder ?: return
        jsonEncoder.encodeJsonElement(
            buildJsonObject {
                value.name?.let { put("name", it) }
                value.arguments?.let { put("arguments", it) }
            },
        )
    }
}

@Serializable(with = ToolCallSerializer::class)
data class ToolCall(
    val id: String? = null,
    val type: String? = null,
    val function: ToolCallFunction? = null,
    val name: String? = null,
    val preview: String? = null,
    val args: Map<String, JsonElement>? = null,
    val result: JsonElement? = null,
    @SerialName("is_error") val isError: Boolean? = null,
    /** The image the host reported for a completed call (iOS `ToolCall.imagePath`, #1934). */
    @SerialName("image_path") val imagePath: String? = null,
) {
    val displayName: String
        get() = name?.trim()?.takeIf { it.isNotBlank() }
            ?: function?.name?.trim()?.takeIf { it.isNotBlank() }
            ?: preview?.lineSequence()?.firstOrNull { it.isNotBlank() }?.take(48)
            ?: id?.trim()?.takeIf { it.isNotBlank() }
            ?: "Tool"
}

object ToolCallSerializer : KSerializer<ToolCall> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("ToolCall") {
        element<String?>("id")
        element<String?>("type")
        element<ToolCallFunction?>("function")
        element<String?>("name")
        element<String?>("preview")
        element<Map<String, JsonElement>?>("args")
        element<JsonElement?>("result")
        element<Boolean?>("isError")
        element<String?>("imagePath")
    }

    override fun deserialize(decoder: Decoder): ToolCall {
        val jsonDecoder = decoder as? JsonDecoder ?: return ToolCall()
        val element = jsonDecoder.decodeJsonElement() as? JsonObject ?: return ToolCall()

        val id = element["id"].stringOrNull()
            ?: element["call_id"].stringOrNull()
            ?: element["tool_call_id"].stringOrNull()
            ?: element["tid"].stringOrNull()

        val type = element["type"].stringOrNull()

        val functionElement = element["function"]
        val function = when (functionElement) {
            is JsonObject -> {
                val fnName = functionElement["name"].stringOrNull()
                val fnArgsRaw = functionElement["arguments"] ?: functionElement["args"]
                val fnArgsString = when (fnArgsRaw) {
                    is JsonPrimitive -> fnArgsRaw.contentOrNull
                    is JsonObject, is JsonArray -> fnArgsRaw.toString()
                    else -> null
                }
                ToolCallFunction(name = fnName, arguments = fnArgsString)
            }
            else -> null
        }

        val name = element["name"].stringOrNull()

        val preview = element["preview"].stringOrNull()
            ?: element["snippet"].stringOrNull()

        val topLevelArgs = element["args"]
            ?: element["arguments"]
            ?: element["input"]
        val functionArgs = (functionElement as? JsonObject)?.let { it["arguments"] ?: it["args"] }

        val args = parseArgs(topLevelArgs, functionArgs, jsonDecoder)

        val result = element["result"] ?: element["output"]

        val isError = element["is_error"].booleanValueOrNull()
            ?: element["isError"].booleanValueOrNull()

        val imagePath = element["image_path"].stringOrNull()
            ?: element["imagePath"].stringOrNull()

        return ToolCall(
            id = id,
            type = type,
            function = function,
            name = name,
            preview = preview,
            args = args,
            result = result,
            isError = isError,
            imagePath = imagePath,
        )
    }

    override fun serialize(encoder: Encoder, value: ToolCall) {
        val jsonEncoder = encoder as? JsonEncoder ?: return
        jsonEncoder.encodeJsonElement(
            buildJsonObject {
                value.id?.let { put("id", it) }
                value.type?.let { put("type", it) }
                value.function?.let { put("function", jsonEncoder.json.encodeToJsonElement(it)) }
                value.name?.let { put("name", it) }
                value.preview?.let { put("preview", it) }
                value.args?.let { put("args", jsonEncoder.json.encodeToJsonElement(it)) }
                value.result?.let { put("result", it) }
                value.isError?.let { put("is_error", it) }
                value.imagePath?.let { put("image_path", it) }
            },
        )
    }

    private fun parseArgs(
        topLevelArgsElement: JsonElement?,
        functionArgsElement: JsonElement?,
        jsonDecoder: JsonDecoder,
    ): Map<String, JsonElement>? {
        val fromTopLevel = parseJsonElementToMap(topLevelArgsElement, jsonDecoder)
        if (fromTopLevel != null) return fromTopLevel
        return parseJsonElementToMap(functionArgsElement, jsonDecoder)
    }

    private fun parseJsonElementToMap(element: JsonElement?, jsonDecoder: JsonDecoder): Map<String, JsonElement>? {
        return when (element) {
            is JsonObject -> element.toMap()
            is JsonPrimitive -> {
                val text = element.contentOrNull?.trim()
                if (text.isNullOrEmpty()) return null
                runCatching {
                    val parsed = jsonDecoder.json.parseToJsonElement(text)
                    (parsed as? JsonObject)?.toMap()
                }.getOrNull()
            }
            else -> null
        }
    }
}

@Serializable
data class PersistedToolCall(
    val name: String? = null,
    val snippet: String? = null,
    val tid: String? = null,
    @SerialName("assistant_msg_idx") val assistantMsgIdx: Int? = null,
    val args: Map<String, JsonElement>? = null,
    val id: String? = null,
    val type: String? = null,
    val function: ToolCallFunction? = null,
) {
    fun toToolCall(fallbackIndex: Int): ToolCall {
        val resolvedId = tid?.trim()?.takeIf { it.isNotEmpty() }
            ?: id?.trim()?.takeIf { it.isNotEmpty() }
            ?: "persisted-tool-$fallbackIndex"
        return ToolCall(
            id = resolvedId,
            type = type,
            function = function,
            name = name,
            preview = snippet,
            args = args,
            result = null,
            isError = null,
        )
    }
}

data class ToolCallGroup(
    val afterMessageIndex: Int,
    val tools: List<ToolCall>,
    /** Stable card id (iOS `ToolCallGroup.id`, #1877); local groups key by their anchor. */
    val id: String = "tools-$afterMessageIndex",
    /** The transcript message this card follows (iOS `anchorMessageID`, #1877). */
    val anchorMessageID: String? = null,
    /** The round the card happened in, shared with [ReasoningGroup.activityOrder] (#1877). */
    val activityOrder: Int? = null,
)

object ToolCallGroupResolver {
    fun groups(
        messages: List<ChatMessage>,
        messagesOffset: Int,
        persistedToolCalls: List<PersistedToolCall>?,
    ): List<ToolCallGroup> {
        if (messages.isEmpty() || persistedToolCalls.isNullOrEmpty()) return emptyList()

        val grouped = linkedMapOf<Int, MutableList<ToolCall>>()
        persistedToolCalls.forEachIndexed { index, persistedToolCall ->
            val assistantMsgIdx = persistedToolCall.assistantMsgIdx ?: return@forEachIndexed
            val loadedIndex = assistantMsgIdx - messagesOffset.coerceAtLeast(0)
            if (loadedIndex !in messages.indices) return@forEachIndexed
            val anchorIndex = assistantAnchorIndexForRawIndex(loadedIndex, messages) ?: return@forEachIndexed
            grouped.getOrPut(anchorIndex) { mutableListOf() }.add(persistedToolCall.toToolCall(index))
        }

        return grouped
            .toSortedMap()
            .map { (index, tools) -> ToolCallGroup(afterMessageIndex = index, tools = uniqueToolCalls(tools)) }
    }

    private fun assistantAnchorIndexForRawIndex(rawIndex: Int, messages: List<ChatMessage>): Int? {
        if (messages[rawIndex].role == "assistant") return rawIndex

        val lowerBound = previousUserBoundaryIndex(rawIndex, messages)?.plus(1) ?: messages.indices.first
        if (rawIndex > lowerBound) {
            for (index in rawIndex - 1 downTo lowerBound) {
                if (messages[index].role == "assistant") return index
            }
        }

        val upperBound = nextUserBoundaryIndex(rawIndex, messages) ?: messages.size
        if (rawIndex + 1 < upperBound) {
            for (index in rawIndex + 1 until upperBound) {
                if (messages[index].role == "assistant") return index
            }
        }

        return null
    }

    private fun previousUserBoundaryIndex(before: Int, messages: List<ChatMessage>): Int? =
        (before - 1 downTo 0).firstOrNull { messages[it].isUserTurnBoundary }

    private fun nextUserBoundaryIndex(after: Int, messages: List<ChatMessage>): Int? =
        (after + 1 until messages.size).firstOrNull { messages[it].isUserTurnBoundary }

    private val ChatMessage.isUserTurnBoundary: Boolean
        get() = role == "user" && (displayText.isNotBlank() || attachments?.isNotEmpty() == true)

    private fun uniqueToolCalls(tools: List<ToolCall>): List<ToolCall> {
        val seen = linkedMapOf<String, ToolCall>()
        tools.forEachIndexed { index, tool ->
            val key = tool.id?.takeUnless { it.startsWith("persisted-tool-") }
                ?: "${tool.displayName.trim()}:${tool.args?.toString().orEmpty()}:$index"
            val previous = seen[key]
            seen[key] = if (previous == null) tool else tool.copy(
                imagePath = tool.imagePath ?: previous.imagePath,
            )
        }
        return seen.values.toList()
    }
}

@Serializable
data class ProjectsResponse(
    val projects: List<ProjectSummary>? = null,
)

@Serializable
data class ProjectMutationResponse(
    val ok: Boolean? = null,
    val project: ProjectSummary? = null,
    val error: String? = null,
)

@Serializable
data class ProjectSummary(
    @SerialName("project_id") val projectId: String? = null,
    val name: String? = null,
    val color: String? = null,
    @SerialName("created_at") val createdAt: Double? = null,
    /**
     * What a Hermes project lane carries beyond a webui project (iOS `ProjectSummary.Hermes`,
     * #1052). Never decoded from a REST row — only the host socket's `projects.tree` reply makes
     * it — so it stays out of the wire shape and defaults to null on every REST project.
     */
    val hermes: Hermes? = null,
) {
    val stableId: String get() = projectId ?: name ?: "project"

    /** A Hermes lane's host-side facts (iOS `ProjectSummary.Hermes`), from `projects.tree`. */
    @Serializable
    data class Hermes(
        /** The primary folder, where a new session in this lane starts; nil when it has none. */
        val folder: String? = null,
        /** A per-repository project the host derives from sessions' folders. */
        val isAutomatic: Boolean = false,
        /** The host's count of its sessions, as Desktop shows it. */
        val sessionCount: Int = 0,
        /** How many listed sessions the host named as its own. */
        val claimedCount: Int = 0,
    )
}

@Serializable
data class ChatStartResponse(
    @SerialName("stream_id") val streamId: String? = null,
    @SerialName("session_id") val sessionId: String? = null,
    val error: String? = null,
)

@Serializable
data class ChatSteerResponse(
    val accepted: Boolean? = null,
    val fallback: String? = null,
    @SerialName("stream_id") val streamId: String? = null,
    val error: String? = null,
)

@Serializable
data class BtwStartResponse(
    @SerialName("stream_id") val streamId: String? = null,
    @SerialName("session_id") val sessionId: String? = null,
    @SerialName("parent_session_id") val parentSessionId: String? = null,
    val error: String? = null,
)

@Serializable
data class BackgroundStartResponse(
    @SerialName("task_id") val taskId: String? = null,
    @SerialName("stream_id") val streamId: String? = null,
    @SerialName("session_id") val sessionId: String? = null,
    val error: String? = null,
)

@Serializable
data class BackgroundStatusResponse(
    val results: List<BackgroundResult>? = null,
)

@Serializable
data class BackgroundResult(
    @SerialName("task_id") val taskId: String? = null,
    val prompt: String? = null,
    val answer: String? = null,
    @SerialName("completed_at") val completedAt: Double? = null,
)

@Serializable
data class GoalSubmissionResponse(
    val ok: Boolean? = null,
    val action: String? = null,
    val message: String? = null,
    val goal: SubmittedGoal? = null,
    @SerialName("kickoff_prompt") val kickoffPrompt: String? = null,
    @SerialName("stream_id") val streamId: String? = null,
    @SerialName("session_id") val sessionId: String? = null,
    val decision: GoalDecision? = null,
    val error: String? = null,
)

@Serializable
data class SubmittedGoal(
    val goal: String? = null,
    val status: String? = null,
    @SerialName("turns_used") val turnsUsed: Int? = null,
    @SerialName("max_turns") val maxTurns: Int? = null,
    @SerialName("last_verdict") val lastVerdict: String? = null,
    @SerialName("last_reason") val lastReason: String? = null,
    @SerialName("paused_reason") val pausedReason: String? = null,
)

@Serializable
data class GoalDecision(
    val status: String? = null,
    @SerialName("should_continue") val shouldContinue: Boolean? = null,
    @SerialName("continuation_prompt") val continuationPrompt: String? = null,
    val verdict: String? = null,
    val reason: String? = null,
    val message: String? = null,
    @SerialName("message_key") val messageKey: String? = null,
    @SerialName("message_args") val messageArgs: List<JsonElement>? = null,
)

@Serializable
enum class ApprovalChoice {
    @SerialName("once")
    Once,

    @SerialName("session")
    Session,

    @SerialName("always")
    Always,

    @SerialName("deny")
    Deny,
}

@Serializable
data class ApprovalPendingResponse(
    val pending: PendingApproval? = null,
    val pendingCount: Int? = null,
    @SerialName("pending_count") val pendingCountSnake: Int? = null,
) {
    val displayPendingCount: Int get() = maxOf(pendingCount ?: pendingCountSnake ?: 1, 1)
}

@Serializable
data class PendingApproval(
    val approvalId: String? = null,
    @SerialName("approval_id") val approvalIdSnake: String? = null,
    val id: String? = null,
    val command: String? = null,
    val description: String? = null,
    val patternKey: String? = null,
    @SerialName("pattern_key") val patternKeySnake: String? = null,
    val patternKeys: List<String>? = null,
    @SerialName("pattern_keys") val patternKeysSnake: List<String>? = null,
) {
    val stableId: String
        get() = normalizedApprovalId ?: "${command.orEmpty()}-${description.orEmpty()}-${displayPatternKeys.joinToString(",")}"
    val normalizedApprovalId: String?
        get() = listOf(approvalId, approvalIdSnake, id)
            .firstNotNullOfOrNull { it?.trim()?.takeIf(String::isNotEmpty) }
    val displayPatternKeys: List<String>
        get() = (patternKeys ?: patternKeysSnake)
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.takeIf { it.isNotEmpty() }
            ?: listOfNotNull(patternKey ?: patternKeySnake).map { it.trim() }.filter { it.isNotEmpty() }
    val isEmpty: Boolean
        get() = normalizedApprovalId == null &&
            command == null &&
            description == null &&
            (patternKey ?: patternKeySnake) == null &&
            (patternKeys ?: patternKeysSnake).isNullOrEmpty()
}

object LossyNullableIntSerializer : KSerializer<Int?> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("LossyNullableInt") {
        element<Int?>("value")
    }

    override fun deserialize(decoder: Decoder): Int? {
        val jsonDecoder = decoder as? JsonDecoder ?: return runCatching { decoder.decodeInt() }.getOrNull()
        return when (val element = jsonDecoder.decodeJsonElement()) {
            JsonNull -> null
            is JsonPrimitive -> element.intOrNull
            else -> null
        }
    }

    override fun serialize(encoder: Encoder, value: Int?) {
        val jsonEncoder = encoder as? JsonEncoder
        if (jsonEncoder != null) {
            jsonEncoder.encodeJsonElement(value?.let(::JsonPrimitive) ?: JsonNull)
        } else if (value != null) {
            encoder.encodeInt(value)
        }
    }
}

object LossyNullableBooleanSerializer : KSerializer<Boolean?> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("LossyNullableBoolean") {
        element<Boolean?>("value")
    }

    override fun deserialize(decoder: Decoder): Boolean? {
        val jsonDecoder = decoder as? JsonDecoder ?: return runCatching { decoder.decodeBoolean() }.getOrNull()
        return when (val element = jsonDecoder.decodeJsonElement()) {
            JsonNull -> null
            is JsonPrimitive -> element.booleanOrNull ?: when (element.contentOrNull?.trim()?.lowercase()) {
                "true", "1", "yes", "on" -> true
                "false", "0", "no", "off" -> false
                else -> null
            }
            else -> null
        }
    }

    override fun serialize(encoder: Encoder, value: Boolean?) {
        val jsonEncoder = encoder as? JsonEncoder
        if (jsonEncoder != null) {
            jsonEncoder.encodeJsonElement(value?.let(::JsonPrimitive) ?: JsonNull)
        } else if (value != null) {
            encoder.encodeBoolean(value)
        }
    }
}

object LossyNullableDoubleSerializer : KSerializer<Double?> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("LossyNullableDouble") {
        element<Double?>("value")
    }

    override fun deserialize(decoder: Decoder): Double? {
        val jsonDecoder = decoder as? JsonDecoder ?: return runCatching { decoder.decodeDouble() }.getOrNull()
        return when (val element = jsonDecoder.decodeJsonElement()) {
            JsonNull -> null
            is JsonPrimitive -> element.doubleOrNull ?: element.contentOrNull?.toDoubleOrNull()
            else -> null
        }?.takeIf { it.isFinite() }
    }

    override fun serialize(encoder: Encoder, value: Double?) {
        val jsonEncoder = encoder as? JsonEncoder
        if (jsonEncoder != null) {
            jsonEncoder.encodeJsonElement(value?.takeIf { it.isFinite() }?.let(::JsonPrimitive) ?: JsonNull)
        } else if (value != null && value.isFinite()) {
            encoder.encodeDouble(value)
        }
    }
}

@Serializable
data class ApprovalRespondResponse(
    val ok: Boolean? = null,
    val choice: ApprovalChoice? = null,
    val staleCleared: Boolean? = null,
    @SerialName("stale_cleared") val staleClearedSnake: Boolean? = null,
    val relayed: Boolean? = null,
    val stale: Boolean? = null,
)

@Serializable
data class SessionYoloResponse(
    val ok: Boolean? = null,
    val yoloEnabled: Boolean? = null,
    @SerialName("yolo_enabled") val yoloEnabledSnake: Boolean? = null,
    val error: String? = null,
) {
    val isEnabled: Boolean get() = yoloEnabled ?: yoloEnabledSnake ?: false
}

@Serializable
data class ClarificationPendingResponse(
    val pending: PendingClarification? = null,
    val pendingCount: Int? = null,
    @SerialName("pending_count") val pendingCountSnake: Int? = null,
) {
    val displayPendingCount: Int get() = maxOf(pendingCount ?: pendingCountSnake ?: 1, 1)
}

@Serializable
data class PendingClarification(
    val clarifyId: String? = null,
    @SerialName("clarify_id") val clarifyIdSnake: String? = null,
    val question: String? = null,
    val choicesOffered: List<String>? = null,
    @SerialName("choices_offered") val choicesOfferedSnake: List<String>? = null,
    val sessionId: String? = null,
    @SerialName("session_id") val sessionIdSnake: String? = null,
    val kind: String? = null,
    val requestedAt: Double? = null,
    @SerialName("requested_at") val requestedAtSnake: Double? = null,
    val timeoutSeconds: Int? = null,
    @SerialName("timeout_seconds") val timeoutSecondsSnake: Int? = null,
    val expiresAt: Double? = null,
    @SerialName("expires_at") val expiresAtSnake: Double? = null,
) {
    val stableId: String
        get() = normalizedClarifyId ?: "${sessionId ?: sessionIdSnake}-${question.orEmpty()}-${requestedAt ?: requestedAtSnake ?: 0.0}"
    val normalizedClarifyId: String? get() = clarifyId ?: clarifyIdSnake
    val displayQuestion: String
        get() = question?.trim()?.takeIf { it.isNotEmpty() } ?: "The agent needs more information before continuing."
    val displayChoices: List<String>
        get() = (choicesOffered ?: choicesOfferedSnake).orEmpty().map { it.trim() }.filter { it.isNotEmpty() }
    val isEmpty: Boolean
        get() = normalizedClarifyId == null &&
            question == null &&
            displayChoices.isEmpty() &&
            (sessionId ?: sessionIdSnake) == null &&
            kind == null &&
            (requestedAt ?: requestedAtSnake) == null &&
            (timeoutSeconds ?: timeoutSecondsSnake) == null &&
            (expiresAt ?: expiresAtSnake) == null
}

@Serializable
data class ClarificationRespondResponse(
    val ok: Boolean? = null,
    val response: String? = null,
    val stale: Boolean? = null,
    val staleCleared: Boolean? = null,
    @SerialName("stale_cleared") val staleClearedSnake: Boolean? = null,
    val relayed: Boolean? = null,
)

@Serializable
data class UploadResponse(
    val filename: String? = null,
    val path: String? = null,
    val mime: String? = null,
    val size: Long? = null,
    @SerialName("is_image") val isImage: Boolean? = null,
    val error: String? = null,
)

@Serializable
data class ChatImageUploadRequest(
    val filename: String,
    @SerialName("data_url") val dataUrl: String,
)

/** The host's reply to `/api/chat/image-upload`: `{ok, path, mime_type}` (iOS `BotAttachmentUpload.send`). */
@Serializable
data class ChatImageUploadResponse(
    val ok: Boolean? = null,
    val path: String? = null,
    @SerialName("mime_type") val mimeType: String? = null,
    val error: String? = null,
)

@Serializable
data class TranscribeResponse(
    val ok: Boolean? = null,
    val transcript: String? = null,
    val error: String? = null,
)

@Serializable(with = WorkspaceRootSerializer::class)
data class WorkspaceRoot(
    val path: String? = null,
    val name: String? = null,
    val exists: Boolean? = null,
)

@Serializable
data class WorkspacesResponse(
    val workspaces: List<WorkspaceRoot>? = null,
    val roots: List<WorkspaceRoot>? = null,
    val last: String? = null,
)

@Serializable
data class WorkspaceSuggestionsResponse(
    val suggestions: List<String>? = null,
    val prefix: String? = null,
)

@Serializable
data class WorkspaceMutationResponse(
    val ok: Boolean? = null,
    val workspaces: List<WorkspaceRoot>? = null,
    val error: String? = null,
) {
    val isConfirmed: Boolean
        get() = ok == true && error.isNullOrBlank()
}

object WorkspaceRootSerializer : KSerializer<WorkspaceRoot> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("WorkspaceRoot") {
        element<String?>("path")
        element<String?>("name")
        element<Boolean?>("exists")
    }

    override fun deserialize(decoder: Decoder): WorkspaceRoot {
        val jsonDecoder = decoder as? JsonDecoder ?: return WorkspaceRoot()
        return when (val element = jsonDecoder.decodeJsonElement()) {
            is JsonPrimitive -> WorkspaceRoot(path = element.contentOrNull)
            is JsonObject -> WorkspaceRoot(
                path = element["path"]?.jsonPrimitive?.contentOrNull,
                name = element["name"]?.jsonPrimitive?.contentOrNull,
                exists = element["exists"]?.jsonPrimitive?.booleanOrNull,
            )
            else -> WorkspaceRoot()
        }
    }

    override fun serialize(encoder: Encoder, value: WorkspaceRoot) {
        val jsonEncoder = encoder as? JsonEncoder ?: return
        jsonEncoder.encodeJsonElement(
            buildJsonObject {
                value.path?.let { put("path", it) }
                value.name?.let { put("name", it) }
                value.exists?.let { put("exists", it) }
            },
        )
    }
}

@Serializable
data class DirectoryListResponse(
    val path: String? = null,
    val entries: List<WorkspaceEntry>? = null,
    val error: String? = null,
)

@Serializable
data class WorkspaceEntry(
    val name: String? = null,
    val path: String? = null,
    val type: String? = null,
    val size: Long? = null,
    @SerialName("modified_at") val modifiedAt: Double? = null,
    val isDirectory: Boolean? = null,
    @SerialName("is_dir") val isDir: Boolean? = null,
    @SerialName("target_outside_workspace") val targetOutsideWorkspace: Boolean? = null,
) {
    /** iOS `WorkspaceEntry.isBrowsableDirectory`: the server's flag or a `dir` type. */
    val isBrowsableDirectory: Boolean
        get() = isDirectory == true || isDir == true || type == "dir"
}

@Serializable
data class FileResponse(
    val path: String? = null,
    val content: String? = null,
    val encoding: String? = null,
    val language: String? = null,
    val size: Long? = null,
    val error: String? = null,
    /** The host's text preview cut the file off (`truncated`); absent on a full read. */
    val truncated: Boolean? = null,
) {
    val isTruncated: Boolean
        get() = truncated == true
}

@Serializable
data class ModelCatalogResponse(
    val models: List<ModelSummary>? = null,
    val providers: List<ProviderSummary>? = null,
    val groups: List<ModelCatalogGroupSummary>? = null,
    @SerialName("active_provider") val activeProvider: String? = null,
    @SerialName("default_model") val defaultModel: String? = null,
) {
    val flattenedModels: List<ModelSummary>
        get() {
            val catalogModels = buildList {
                addAll(
                    models.orEmpty().map { model ->
                        if (model.provider.isNullOrBlank()) {
                            model.copy(provider = model.providerId ?: activeProvider)
                        } else {
                            model
                        }
                    },
                )
                groups.orEmpty().forEach { group ->
                    (group.models.orEmpty() + group.extraModels.orEmpty()).forEach { model ->
                        add(
                            if (model.provider.isNullOrBlank()) {
                                model.copy(provider = model.providerId ?: group.providerId ?: group.provider)
                            } else {
                                model
                            },
                        )
                    }
                }
            }
            return catalogModels
                .filter { !it.id.isNullOrBlank() || !it.name.isNullOrBlank() }
                .distinctBy { model ->
                    listOf(model.provider.orEmpty(), model.id ?: model.name.orEmpty()).joinToString("\u001f")
                }
        }
}

@Serializable
data class ModelCatalogGroupSummary(
    val provider: String? = null,
    @SerialName("provider_id") val providerId: String? = null,
    val models: List<ModelSummary>? = null,
    @SerialName("extra_models") val extraModels: List<ModelSummary>? = null,
)

@Serializable
data class ChatCancelResponse(
    val ok: Boolean? = null,
    val cancelled: Boolean? = null,
    val error: String? = null,
)

@Serializable
data class CommandsResponse(
    val commands: List<AgentCommand>? = null,
)

@Serializable
data class AgentCommand(
    val name: String? = null,
    val description: String? = null,
    val category: String? = null,
    val aliases: List<String>? = null,
    val argsHint: String? = null,
    @SerialName("args_hint") val argsHintSnake: String? = null,
    val subcommands: List<String>? = null,
    val cliOnly: Boolean? = null,
    @SerialName("cli_only") val cliOnlySnake: Boolean? = null,
    val gatewayOnly: Boolean? = null,
    @SerialName("gateway_only") val gatewayOnlySnake: Boolean? = null,
) {
    val displayName: String? get() = name?.trim()?.takeIf { it.isNotEmpty() }
    val displayDescription: String? get() = description?.trim()?.takeIf { it.isNotEmpty() }
    val displayArgsHint: String? get() = (argsHint ?: argsHintSnake)?.trim()?.takeIf { it.isNotEmpty() }
    val isMobileVisible: Boolean get() = cliOnly != true && cliOnlySnake != true && gatewayOnly != true && gatewayOnlySnake != true && displayName != null
}

@Serializable
data class ModelsLiveResponse(
    val provider: String? = null,
    val models: List<ModelSummary>? = null,
    val count: Int? = null,
)

@Serializable
data class ModelSummary(
    val id: String? = null,
    val name: String? = null,
    val provider: String? = null,
    @SerialName("provider_id") val providerId: String? = null,
    val label: String? = null,
)

@Serializable
data class ProviderSummary(
    val id: String? = null,
    val name: String? = null,
    @Serializable(with = LossyNullableBooleanSerializer::class)
    val configured: Boolean? = null,
    @SerialName("display_name") val displayName: String? = null,
    @Serializable(with = LossyNullableBooleanSerializer::class)
    @SerialName("has_key") val hasKey: Boolean? = null,
    @Serializable(with = LossyNullableBooleanSerializer::class)
    val configurable: Boolean? = null,
    @Serializable(with = LossyNullableBooleanSerializer::class)
    @SerialName("is_self_hosted") val isSelfHosted: Boolean? = null,
    @SerialName("base_url") val baseUrl: String? = null,
    @Serializable(with = LossyNullableBooleanSerializer::class)
    @SerialName("is_plugin_provider") val isPluginProvider: Boolean? = null,
    @Serializable(with = LossyNullableBooleanSerializer::class)
    @SerialName("is_oauth") val isOauth: Boolean? = null,
    @Serializable(with = LossyNullableBooleanSerializer::class)
    @SerialName("is_custom") val isCustom: Boolean? = null,
    @SerialName("key_source") val keySource: String? = null,
    @SerialName("auth_error") val authError: String? = null,
    val models: List<ProviderModel>? = null,
    @Serializable(with = LossyNullableIntSerializer::class)
    @SerialName("models_total") val modelsTotal: Int? = null,
)

@Serializable
data class ProvidersResponse(
    val providers: List<ProviderSummary>? = null,
    @SerialName("active_provider") val activeProvider: String? = null,
)

@Serializable(with = ProviderModelSerializer::class)
data class ProviderModel(
    val id: String? = null,
    val label: String? = null,
)

object ProviderModelSerializer : KSerializer<ProviderModel> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("ProviderModel") {
        element<String?>("id")
        element<String?>("label")
    }

    override fun deserialize(decoder: Decoder): ProviderModel {
        val element = (decoder as? JsonDecoder)?.decodeJsonElement() ?: return ProviderModel()
        return when (element) {
            is JsonPrimitive -> element.contentOrNull?.let { ProviderModel(id = it, label = it) } ?: ProviderModel()
            is JsonObject -> ProviderModel(
                id = element["id"].stringOrNull(),
                label = element["label"].stringOrNull(),
            )
            else -> ProviderModel()
        }
    }

    override fun serialize(encoder: Encoder, value: ProviderModel) {
        val jsonEncoder = encoder as? JsonEncoder ?: return
        jsonEncoder.encodeJsonElement(
            buildJsonObject {
                value.id?.let { put("id", it) }
                value.label?.let { put("label", it) }
            },
        )
    }
}

@Serializable
data class ProfilesResponse(
    val profiles: List<ProfileSummary>? = null,
    val active: String? = null,
    @SerialName("single_profile_mode") val singleProfileMode: Boolean? = null,
)

/**
 * A Profile's canonical Bot Chat as `profiles.list` / `/api/profiles` reports it (iOS
 * `BotProfile.canonicalID` / `canonicalTipID`, `BotConnection.swift`): [id] is the durable root
 * the host routes every bot entry point to, [resolvedId] the compression tip that root currently
 * resolves to, and [lastActive] when something last happened in it. Nil when the bot has no
 * canonical chat yet.
 */
@Serializable
data class CanonicalSessionSummary(
    val id: String? = null,
    @SerialName("resolved_id") val resolvedId: String? = null,
    val preview: String? = null,
    @Serializable(with = LossyNullableDoubleSerializer::class)
    @SerialName("last_active") val lastActive: Double? = null,
)

@Serializable
data class ProfileSummary(
    val name: String? = null,
    @SerialName("display_name") val displayName: String? = null,
    /**
     * Desktop's Bot Mode title (`profile.yaml` `ui_meta["hermes-bots"].title`). The REST
     * roster already carries it next to [uiMeta]; hosts that omit it fall back to the block.
     */
    @SerialName("bot_title") val botTitle: String? = null,
    /** Free-text blurb the roster may carry; absent on hosts that never set one. */
    val description: String? = null,
    /**
     * Desktop's Bot Mode look block, only ever `{"hermes-bots": {...}}`. Parsed as a raw
     * [JsonElement] so a host that sends an unexpected shape degrades to the core fields
     * instead of failing the whole roster decode (iOS reads the same block as `BotJSON`).
     */
    @SerialName("ui_meta") val uiMeta: JsonElement? = null,
    /**
     * Desktop's compare-and-swap revisions per look block (`ui_meta_revisions`). Absent on
     * the REST roster today; a gateway-sourced row carries it and lets the avatar cache
     * reuse an image whose look has not changed.
     */
    @SerialName("ui_meta_revisions") val uiMetaRevisions: JsonElement? = null,
    /** True when the host holds an avatar asset for this Profile (gateway rows only). */
    @SerialName("has_avatar") val hasAvatar: Boolean? = null,
    val path: String? = null,
    @SerialName("is_default") val isDefault: Boolean? = null,
    @SerialName("is_active") val isActive: Boolean? = null,
    @SerialName("gateway_running") val gatewayRunning: Boolean? = null,
    val model: String? = null,
    val provider: String? = null,
    @SerialName("has_env") val hasEnv: Boolean? = null,
    @SerialName("skill_count") val skillCount: Int? = null,
    /**
     * The Profile's canonical Bot Chat (root + compression tip). The field iOS reads as
     * `canonical_session`; absent on a Profile that has no bot chat yet.
     */
    @SerialName("canonical_session") val canonicalSession: CanonicalSessionSummary? = null,
)

@Serializable
data class ProfileSwitchResponse(
    val profiles: List<ProfileSummary>? = null,
    val active: String? = null,
    @SerialName("default_model") val defaultModel: String? = null,
    @SerialName("default_model_provider") val defaultModelProvider: String? = null,
    @SerialName("default_workspace") val defaultWorkspace: String? = null,
    val error: String? = null,
)

@Serializable
data class ProfileCreateResponse(
    val ok: Boolean? = null,
    val profile: ProfileSummary? = null,
    val error: String? = null,
)

/**
 * `DELETE /api/profiles/{name}`'s reply. iOS counts only a body with `ok` true as
 * deleted (`BotClient.deleteProfile`, `BotClient.swift:114-119`); anything else
 * leaves the bot in place.
 */
@Serializable
data class ProfileDeleteResponse(
    val ok: Boolean? = null,
    val error: String? = null,
)

@Serializable
data class ReasoningResponse(
    val effort: String? = null,
    @SerialName("reasoning_effort") val reasoningEffort: String? = null,
    @SerialName("supported_efforts") val supportedEfforts: List<String>? = null,
    @SerialName("supports_reasoning_effort") val supportsReasoningEffort: Boolean? = null,
    val display: String? = null,
    @SerialName("reasoning_display") val reasoningDisplay: String? = null,
) {
    val effectiveEffort: String?
        get() = reasoningEffort ?: effort
}

@Serializable
data class SettingsResponse(
    @SerialName("webui_version") val webuiVersion: String? = null,
    @SerialName("bot_name") val botName: String? = null,
    val theme: String? = null,
    @SerialName("show_cli_sessions") val showCliSessions: Boolean? = null,
    @SerialName("show_claude_code_sessions") val showClaudeCodeSessions: Boolean? = null,
    @SerialName("default_model") val defaultModel: String? = null,
    @SerialName("default_model_provider") val defaultModelProvider: String? = null,
)

@Serializable
data class UpdatesCheckResponse(
    val webui: UpdateTargetInfo? = null,
    val agent: UpdateTargetInfo? = null,
    @SerialName("checked_at") val checkedAt: Double? = null,
    val disabled: Boolean? = null,
)

@Serializable
data class UpdateTargetInfo(
    val name: String? = null,
    val behind: Int? = null,
    @SerialName("current_sha") val currentSha: String? = null,
    @SerialName("latest_sha") val latestSha: String? = null,
    val branch: String? = null,
    @SerialName("repo_url") val repoUrl: String? = null,
    @SerialName("compare_url") val compareUrl: String? = null,
    val error: String? = null,
    @SerialName("stale_check") val staleCheck: Boolean? = null,
    /** The host's own "an update exists" answer, for a host that doesn't know the count (#564). */
    @SerialName("update_available") val updateAvailable: Boolean? = null,
)

@Serializable
data class UpdatesApplyResponse(
    val ok: Boolean? = null,
    val message: String? = null,
    val target: String? = null,
    val conflict: Boolean? = null,
    val diverged: Boolean? = null,
    @SerialName("restart_blocked") val restartBlocked: Boolean? = null,
    @SerialName("restart_scheduled") val restartScheduled: Boolean? = null,
    @SerialName("stash_conflict") val stashConflict: Boolean? = null,
    @SerialName("active_streams") val activeStreams: Int? = null,
    @SerialName("active_runs") val activeRuns: Int? = null,
)

@Serializable
data class DefaultModelResponse(
    val ok: Boolean? = null,
    val model: String? = null,
    val provider: String? = null,
    val error: String? = null,
)

@Serializable
data class CronsResponse(
    val crons: List<CronJob>? = null,
    val jobs: List<CronJob>? = null,
)

@Serializable
data class CronJob(
    @SerialName("job_id") val jobId: String? = null,
    val id: String? = null,
    val name: String? = null,
    val prompt: String? = null,
    val command: String? = null,
    val schedule: CronSchedule? = null,
    @SerialName("schedule_display") val scheduleDisplay: String? = null,
    val enabled: Boolean? = null,
    val state: String? = null,
    val paused: Boolean? = null,
    val running: Boolean? = null,
    @SerialName("next_run_at") val nextRunAt: CronDateValue? = null,
    @SerialName("last_run_at") val lastRunAt: CronDateValue? = null,
    @SerialName("last_status") val lastStatus: String? = null,
    @SerialName("last_error") val lastError: String? = null,
    @SerialName("last_delivery_error") val lastDeliveryError: String? = null,
    val repeat: CronRepeat? = null,
    val deliver: String? = null,
    val skills: List<String>? = null,
    val model: String? = null,
    val provider: String? = null,
    val profile: String? = null,
    @SerialName("toast_notifications") val toastNotifications: Boolean? = null,
    /** The host's latest execution record, whose `status` and `error` explain a stopped run. */
    @SerialName("latest_execution") val latestExecution: CronLatestExecution? = null,
    /**
     * `live_execution` presence is the host's live-run capability signal (#1872): absent means
     * the host does not report live runs (legacy webui), null means idle, a value means in
     * flight. The serializer keeps the three states apart.
     */
    @Serializable(with = CronLiveExecutionSerializer::class)
    @SerialName("live_execution") val liveExecution: CronLiveExecution = CronLiveExecution.Unreported,
    /** Whether a missed scheduled run is caught up once (`true`), skipped (`false`), or server default. */
    @SerialName("catch_up") val catchUp: Boolean? = null,
    /**
     * Seconds since the host's scheduler last ticked for this job's Profile
     * (`scheduler_heartbeat_age_s`, iOS `Cron.schedulerHeartbeatAge`); null when the host
     * never reported one or cannot tell. The Tasks screen reads its longest age to warn
     * when the scheduler has stopped (#400).
     */
    @SerialName("scheduler_heartbeat_age_s") val schedulerHeartbeatAge: Double? = null,
) {
    val latestExecutionStatus: String?
        get() = latestExecution?.status
    val latestExecutionError: String?
        get() = latestExecution?.error?.trim()?.takeIf { it.isNotEmpty() }
}

/** Live-run support the host reports per job (iOS `CronLiveExecution`). */
enum class CronLiveExecution { Unreported, Idle, InFlight }

object CronLiveExecutionSerializer : KSerializer<CronLiveExecution> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("CronLiveExecution")
    override fun deserialize(decoder: Decoder): CronLiveExecution {
        val jsonDecoder = decoder as? JsonDecoder ?: return CronLiveExecution.Unreported
        return if (jsonDecoder.decodeJsonElement() is kotlinx.serialization.json.JsonNull) {
            CronLiveExecution.Idle
        } else {
            CronLiveExecution.InFlight
        }
    }
    override fun serialize(encoder: Encoder, value: CronLiveExecution) {
        val jsonEncoder = encoder as? JsonEncoder ?: return
        jsonEncoder.encodeJsonElement(
            when (value) {
                CronLiveExecution.Unreported -> kotlinx.serialization.json.JsonNull
                CronLiveExecution.Idle -> kotlinx.serialization.json.JsonNull
                CronLiveExecution.InFlight -> kotlinx.serialization.json.JsonPrimitive(true)
            },
        )
    }
}

@Serializable
data class CronLatestExecution(
    val status: String? = null,
    val error: String? = null,
)

/** The missed-run preference offered by a host that tracks live runs (iOS `CronMissedRuns`). */
@Serializable
enum class CronMissedRuns(val catchUp: Boolean?, val labelKey: String) {
    ServerDefault(null, "Server default"),
    RunOnce(true, "Run once when back"),
    Skip(false, "Skip");

    companion object {
        fun from(catchUp: Boolean?): CronMissedRuns = when (catchUp) {
            true -> RunOnce
            false -> Skip
            null -> ServerDefault
        }
    }
}

/** `POST /api/cron/jobs/{id}/cancel` (iOS `CronCancelResponse`). */
@Serializable
data class CronCancelResponse(
    val cancelled: Boolean = false,
    val detail: String? = null,
)

/** One outcome a stopped or missed run can name (iOS `CronRunOutcome`). */
sealed interface CronRunOutcome {
    data object Running : CronRunOutcome
    data object Completed : CronRunOutcome
    data class Failed(val reason: String?) : CronRunOutcome
    data class Stopped(val reason: String?) : CronRunOutcome
    data class Missed(val reason: String?) : CronRunOutcome

    companion object {
        /** Parses the host's `TITLE · reason` run title into an outcome (#1872). */
        fun fromHostTitle(title: String?): CronRunOutcome? {
            val text = title?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val separator = text.indexOf('·')
            if (separator < 0) return null
            val status = text.substring(0, separator).trim()
            val reason = text.substring(separator + 1).trim().takeIf { it.isNotEmpty() }
            return when (status) {
                "COMPLETED" -> Completed
                "FAILED" -> Failed(reason)
                "CANCELLED" -> Stopped(reason)
                "MISSED" -> Missed(reason)
                else -> null
            }
        }
    }
}

/** `reason` body for the Kanban worker stop routes (iOS `HermesKanbanClient`). */
@Serializable
data class KanbanReasonRequest(val reason: String)

@Serializable(with = CronScheduleSerializer::class)
data class CronSchedule(
    val kind: String? = null,
    val expression: String? = null,
    val expr: String? = null,
    val runAt: String? = null,
    val every: String? = null,
) {
    val displayText: String?
        get() = expression ?: expr ?: runAt ?: every ?: kind
}

object CronScheduleSerializer : KSerializer<CronSchedule> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("CronSchedule") {
        element<String?>("kind")
        element<String?>("expression")
        element<String?>("expr")
        element<String?>("runAt")
        element<String?>("every")
    }

    override fun deserialize(decoder: Decoder): CronSchedule {
        val jsonDecoder = decoder as? JsonDecoder ?: return CronSchedule()
        return when (val element = jsonDecoder.decodeJsonElement()) {
            is JsonPrimitive -> CronSchedule(expression = element.contentOrNull)
            is JsonObject -> CronSchedule(
                kind = element["kind"].stringOrNull(),
                expression = element["expression"].stringOrNull(),
                expr = element["expr"].stringOrNull(),
                runAt = element["run_at"].stringOrNull() ?: element["runAt"].stringOrNull(),
                every = element["every"].stringOrNull(),
            )
            else -> CronSchedule()
        }
    }

    override fun serialize(encoder: Encoder, value: CronSchedule) {
        val jsonEncoder = encoder as? JsonEncoder ?: return
        jsonEncoder.encodeJsonElement(
            buildJsonObject {
                value.kind?.let { put("kind", it) }
                value.expression?.let { put("expression", it) }
                value.expr?.let { put("expr", it) }
                value.runAt?.let { put("run_at", it) }
                value.every?.let { put("every", it) }
            },
        )
    }
}

@Serializable(with = CronDateValueSerializer::class)
data class CronDateValue(
    val epochSeconds: Double? = null,
    val raw: String? = null,
)

object CronDateValueSerializer : KSerializer<CronDateValue> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("CronDateValue") {
        element<Double?>("epochSeconds")
        element<String?>("raw")
    }

    override fun deserialize(decoder: Decoder): CronDateValue {
        val jsonDecoder = decoder as? JsonDecoder ?: return CronDateValue()
        return cronDateValue(jsonDecoder.decodeJsonElement()) ?: CronDateValue()
    }

    override fun serialize(encoder: Encoder, value: CronDateValue) {
        val jsonEncoder = encoder as? JsonEncoder ?: return
        val element = value.epochSeconds?.let(::JsonPrimitive)
            ?: value.raw?.let(::JsonPrimitive)
            ?: JsonNull
        jsonEncoder.encodeJsonElement(element)
    }
}

@Serializable(with = CronRepeatSerializer::class)
data class CronRepeat(
    val times: Int? = null,
    val completed: Int? = null,
)

object CronRepeatSerializer : KSerializer<CronRepeat> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("CronRepeat") {
        element<Int?>("times")
        element<Int?>("completed")
    }

    override fun deserialize(decoder: Decoder): CronRepeat {
        val jsonDecoder = decoder as? JsonDecoder ?: return CronRepeat()
        return when (val element = jsonDecoder.decodeJsonElement()) {
            is JsonObject -> CronRepeat(
                times = element["times"].intValueOrNull(),
                completed = element["completed"].intValueOrNull(),
            )
            else -> CronRepeat()
        }
    }

    override fun serialize(encoder: Encoder, value: CronRepeat) {
        val jsonEncoder = encoder as? JsonEncoder ?: return
        jsonEncoder.encodeJsonElement(
            buildJsonObject {
                value.times?.let { put("times", it) }
                value.completed?.let { put("completed", it) }
            },
        )
    }
}

private fun cronDateValue(element: JsonElement): CronDateValue? =
    when (element) {
        is JsonPrimitive -> {
            val number = element.doubleOrNull
            if (number != null) {
                CronDateValue(epochSeconds = number)
            } else {
                val raw = element.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                val parsed = raw?.toDoubleOrNull() ?: raw?.let { runCatching { Instant.parse(it) }.getOrNull()?.toEpochSecondWithFraction() }
                CronDateValue(epochSeconds = parsed, raw = raw)
            }
        }
        is JsonObject -> listOf("date", "timestamp", "value", "time")
            .firstNotNullOfOrNull { key -> element[key]?.let(::cronDateValue) }
        else -> null
    }

private fun Instant.toEpochSecondWithFraction(): Double =
    epochSecond.toDouble() + nano.toDouble() / 1_000_000_000.0

private fun JsonElement?.stringOrNull(): String? =
    (this as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

private fun JsonElement?.doubleValueOrNull(): Double? {
    val primitive = this as? JsonPrimitive ?: return null
    return primitive.doubleOrNull ?: primitive.contentOrNull?.trim()?.toDoubleOrNull()
}

private fun JsonElement?.intValueOrNull(): Int? {
    val primitive = this as? JsonPrimitive ?: return null
    return primitive.intOrNull ?: primitive.contentOrNull?.trim()?.toIntOrNull()
}

private fun JsonElement?.booleanValueOrNull(): Boolean? {
    val primitive = this as? JsonPrimitive ?: return null
    return primitive.booleanOrNull ?: when (primitive.contentOrNull?.trim()?.lowercase()) {
        "true", "1", "yes", "on" -> true
        "false", "0", "no", "off" -> false
        else -> null
    }
}

@Serializable
data class CronMutationResponse(
    val ok: Boolean? = null,
    val job: CronJob? = null,
    @SerialName("job_id") val jobId: String? = null,
    val status: String? = null,
    val elapsed: Double? = null,
    val error: String? = null,
)

@Serializable
data class CronStatusResponse(
    @SerialName("job_id") val jobId: String? = null,
    val running: JsonElement? = null,
    val elapsed: Double? = null,
    @SerialName("running_jobs") val runningJobs: Map<String, Double>? = null,
    val error: String? = null,
) {
    val runningJobDurations: Map<String, Double>
        get() = runningJobs ?: running.cronRunningDurations()
}

private fun JsonElement?.cronRunningDurations(): Map<String, Double> {
    val obj = this as? JsonObject ?: return emptyMap()
    return obj.mapNotNull { (key, value) ->
        val primitive = value as? JsonPrimitive
        val elapsed = primitive?.doubleOrNull ?: primitive?.contentOrNull?.trim()?.toDoubleOrNull()
        elapsed?.let { key to it }
    }.toMap()
}

@Serializable
data class CronOutputResponse(
    @SerialName("job_id") val jobId: String? = null,
    val outputs: List<CronOutputItem>? = null,
    val error: String? = null,
)

@Serializable
data class CronOutputItem(
    val filename: String? = null,
    val content: String? = null,
)

@Serializable
data class CronHistoryResponse(
    @SerialName("job_id") val jobId: String? = null,
    val runs: List<CronRunSummary>? = null,
    val total: Int? = null,
    val offset: Int? = null,
    val error: String? = null,
)

@Serializable
data class CronRunSummary(
    val filename: String? = null,
    val title: String? = null,
    val size: Int? = null,
    val modified: Double? = null,
    val usage: CronRunUsage? = null,
) {
    val recordedOutcome: CronRunOutcome?
        get() = CronRunOutcome.fromHostTitle(title)
}

@Serializable
data class CronRunUsage(
    val model: String? = null,
    val provider: String? = null,
    @SerialName("estimated_cost_usd") val estimatedCostUsd: Double? = null,
    @SerialName("duration_seconds") val durationSeconds: Double? = null,
    @SerialName("input_tokens") val inputTokens: Int? = null,
    @SerialName("output_tokens") val outputTokens: Int? = null,
    @SerialName("total_tokens") val totalTokens: Int? = null,
)

@Serializable
data class CronRunDetailResponse(
    @SerialName("job_id") val jobId: String? = null,
    val filename: String? = null,
    val content: String? = null,
    val snippet: String? = null,
    val usage: CronRunUsage? = null,
)

@Serializable
data class CronDeliveryOptionsResponse(
    val platforms: List<CronDeliveryPlatform>? = null,
    val error: String? = null,
)

@Serializable
data class CronDeliveryPlatform(
    val value: String? = null,
    val label: String? = null,
)

@Serializable
data class SkillsResponse(
    val skills: List<SkillSummary>? = null,
)

@Serializable
data class SkillSummary(
    val name: String? = null,
    val description: String? = null,
    val category: String? = null,
    val path: String? = null,
    val enabled: Boolean? = null,
    val disabled: Boolean? = null,
    val tags: List<String>? = null,
    @SerialName("related_skills") val relatedSkills: List<String>? = null,
)

@Serializable
data class SkillContentResponse(
    val name: String? = null,
    val content: String? = null,
    val files: List<String>? = null,
    @SerialName("linked_files") val linkedFiles: JsonElement? = null,
    val error: String? = null,
)

@Serializable
data class ToggleSkillResponse(
    val ok: Boolean? = null,
    val name: String? = null,
    val enabled: Boolean? = null,
    val error: String? = null,
)

@Serializable
data class PersonalitiesResponse(
    val personalities: List<PersonalitySummary>? = null,
)

@Serializable
data class PersonalitySummary(
    val name: String? = null,
    val description: String? = null,
)

@Serializable
data class PersonalitySetResponse(
    val ok: Boolean? = null,
    val personality: String? = null,
    val prompt: String? = null,
    val error: String? = null,
)

@Serializable
data class MemoryResponse(
    val memory: JsonElement? = null,
    val user: String? = null,
    val soul: String? = null,
    val notes: List<String>? = null,
    @SerialName("user_profile") val userProfile: JsonElement? = null,
    @SerialName("memory_path") val memoryPath: String? = null,
    @SerialName("memory_mtime") val memoryMtime: Double? = null,
    @SerialName("user_path") val userPath: String? = null,
    @SerialName("user_mtime") val userMtime: Double? = null,
    @SerialName("soul_path") val soulPath: String? = null,
    @SerialName("soul_mtime") val soulMtime: Double? = null,
    @SerialName("project_context") val projectContext: String? = null,
    @SerialName("project_context_name") val projectContextName: String? = null,
    @SerialName("project_context_path") val projectContextPath: String? = null,
    @SerialName("project_context_mtime") val projectContextMtime: Double? = null,
    @SerialName("project_context_workspace") val projectContextWorkspace: String? = null,
    @Serializable(with = FlexibleBooleanOrNonEmptyArraySerializer::class)
    @SerialName("project_context_shadowed") val projectContextShadowed: Boolean? = null,
    @SerialName("external_notes_enabled") val externalNotesEnabled: Boolean? = null,
)

object FlexibleBooleanOrNonEmptyArraySerializer : KSerializer<Boolean?> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("FlexibleBooleanOrNonEmptyArray") {
        element<Boolean?>("value")
    }

    override fun deserialize(decoder: Decoder): Boolean? {
        val jsonDecoder = decoder as? JsonDecoder ?: return decoder.decodeBoolean()
        return when (val element = jsonDecoder.decodeJsonElement()) {
            JsonNull -> null
            is JsonPrimitive -> element.booleanOrNull
            is JsonArray -> element.isNotEmpty()
            is JsonObject -> element.isNotEmpty()
        }
    }

    override fun serialize(encoder: Encoder, value: Boolean?) {
        val jsonEncoder = encoder as? JsonEncoder
        if (jsonEncoder != null) {
            jsonEncoder.encodeJsonElement(value?.let(::JsonPrimitive) ?: JsonNull)
        } else {
            encoder.encodeBoolean(value == true)
        }
    }
}

@Serializable
data class MemoryWriteResponse(
    val ok: Boolean? = null,
    val section: String? = null,
    val path: String? = null,
    val error: String? = null,
)

@Serializable
data class InsightsResponse(
    @SerialName("period_days") val periodDays: Int? = null,
    @SerialName("total_sessions") val totalSessions: Int? = null,
    @SerialName("total_messages") val totalMessages: Int? = null,
    @SerialName("total_input_tokens") val totalInputTokens: Int? = null,
    @SerialName("total_output_tokens") val totalOutputTokens: Int? = null,
    @SerialName("total_tokens") val totalTokens: Int? = null,
    @SerialName("total_cost") val totalCost: Double? = null,
    @SerialName("total_cache_read_tokens") val totalCacheReadTokens: Int? = null,
    @SerialName("total_cache_hit_percent") val totalCacheHitPercent: Double? = null,
    val models: List<InsightsModelBreakdown>? = null,
    @SerialName("daily_tokens") val dailyTokens: List<InsightsDailyToken>? = null,
    @SerialName("activity_by_day") val activityByDay: List<InsightsActivityByDay>? = null,
    @SerialName("activity_by_hour") val activityByHour: List<InsightsActivityByHour>? = null,
)

@Serializable
data class InsightsModelBreakdown(
    val model: String? = null,
    val provider: String? = null,
    val sessions: Int? = null,
    @SerialName("input_tokens") val inputTokens: Int? = null,
    @SerialName("output_tokens") val outputTokens: Int? = null,
    @SerialName("cache_read_tokens") val cacheReadTokens: Int? = null,
    @SerialName("total_tokens") val totalTokens: Int? = null,
    val cost: Double? = null,
    @SerialName("cache_hit_percent") val cacheHitPercent: Double? = null,
    @SerialName("session_share") val sessionShare: Int? = null,
    @SerialName("token_share") val tokenShare: Int? = null,
    @SerialName("cost_share") val costShare: Int? = null,
)

@Serializable
data class InsightsDailyToken(
    val date: String? = null,
    @SerialName("input_tokens") val inputTokens: Int? = null,
    @SerialName("output_tokens") val outputTokens: Int? = null,
    @SerialName("cache_read_tokens") val cacheReadTokens: Int? = null,
    val sessions: Int? = null,
    val cost: Double? = null,
)

@Serializable
data class InsightsActivityByDay(
    val day: String? = null,
    val sessions: Int? = null,
)

@Serializable
data class InsightsActivityByHour(
    val hour: Int? = null,
    val sessions: Int? = null,
)

@Serializable
data class GitInfoResponse(
    val ok: Boolean? = null,
    val repo: String? = null,
    val branch: String? = null,
    val error: String? = null,
)

@Serializable
data class GitStatusResponse(
    val ok: Boolean? = null,
    val files: List<GitFileChange>? = null,
    val branch: String? = null,
    @SerialName("is_git") val isGit: Boolean? = null,
    val detached: Boolean? = null,
    val truncated: Boolean? = null,
    @SerialName("changed_count") val changedCount: Int? = null,
    @SerialName("total_additions") val totalAdditions: Int? = null,
    @SerialName("total_deletions") val totalDeletions: Int? = null,
    val error: String? = null,
)

@Serializable
data class GitStatusEnvelope(
    val git: GitStatusResponse? = null,
    val error: String? = null,
)

@Serializable
data class GitFileChange(
    val path: String? = null,
    @SerialName("workspace_path") val workspacePath: String? = null,
    val status: String? = null,
    val staged: Boolean? = null,
    val additions: Int? = null,
    val deletions: Int? = null,
    val untracked: Boolean? = null,
)

/**
 * One row of the Hermes host's `GET /api/git/review/list`: `{path, added, removed, status, staged}`.
 * Rows carry counts as `added`/`removed` (iOS `HermesGitClient.branchReview`), unlike webui's
 * `GitFileChange` which uses `additions`/`deletions`.
 */
@Serializable
data class GitReviewFile(
    val path: String? = null,
    val added: Int? = null,
    val removed: Int? = null,
    val status: String? = null,
    val staged: Boolean? = null,
)

/** `GET /api/git/review/list?scope=...` answer: rows changed since `base`, or none with a null base. */
@Serializable
data class GitReviewListResponse(
    val base: String? = null,
    val files: List<GitReviewFile>? = null,
)

/**
 * This Branch (#1386): a Hermes host's branch committed changes against the merge-base it picked
 * itself. Rows keep only path and counts: the host's `M`/`staged: false` says nothing about the
 * change, as iOS `GitBranchReview` does.
 */
data class GitBranchReview(
    val files: List<GitFileChange> = emptyList(),
    val base: String? = null,
    val branch: String? = null,
    val detached: Boolean = false,
) {
    val totalAdditions: Int get() = files.sumOf { it.additions ?: 0 }
    val totalDeletions: Int get() = files.sumOf { it.deletions ?: 0 }
}

@Serializable
data class GitBranchesResponse(
    val ok: Boolean? = null,
    val branches: GitBranches? = null,
    val current: String? = null,
    val error: String? = null,
)

@Serializable
data class GitBranches(
    @SerialName("is_git") val isGit: Boolean? = null,
    val current: String? = null,
    val detached: Boolean? = null,
    val head: String? = null,
    val local: List<GitBranchRef>? = null,
    val remote: List<GitBranchRef>? = null,
    val upstream: String? = null,
    val ahead: Int? = null,
    val behind: Int? = null,
)

@Serializable
data class GitBranchRef(
    val name: String? = null,
    val sha: String? = null,
    val updated: Int? = null,
    @SerialName("updated_relative") val updatedRelative: String? = null,
    val author: String? = null,
    val subject: String? = null,
    val upstream: String? = null,
    val ahead: Int? = null,
    val behind: Int? = null,
    val isDefault: Boolean? = null,
)

@Serializable
data class GitDiffResponse(
    val ok: Boolean? = null,
    val path: String? = null,
    val diff: String? = null,
    val binary: Boolean? = null,
    @SerialName("too_large") val tooLarge: Boolean? = null,
    @SerialName("tooLarge") val camelTooLarge: Boolean? = null,
    val additions: Int? = null,
    val deletions: Int? = null,
    val error: String? = null,
) {
    val isTooLarge: Boolean
        get() = tooLarge == true || camelTooLarge == true
}

@Serializable
data class GitDiffEnvelope(
    val diff: GitDiffResponse? = null,
    val error: String? = null,
)

@Serializable
data class GitMutationResponse(
    val ok: Boolean? = null,
    val message: String? = null,
    val status: GitStatusResponse? = null,
    val git: GitStatusResponse? = null,
    val error: String? = null,
)

typealias GitRemoteActionResponse = GitMutationResponse

@Serializable
data class GitCheckoutResponse(
    val ok: Boolean? = null,
    val message: String? = null,
    val status: GitStatusResponse? = null,
    val git: GitStatusResponse? = null,
    val branches: GitBranches? = null,
    @SerialName("current_branch") val currentBranch: String? = null,
    @SerialName("stash_name") val stashName: String? = null,
    val stashed: Boolean? = null,
    @SerialName("restored_stash") val restoredStash: GitRestoredStash? = null,
    @SerialName("restore_failed") val restoreFailed: Boolean? = null,
    @SerialName("restore_error") val restoreError: String? = null,
    @SerialName("restore_stash") val restoreStash: GitRestoredStash? = null,
    val error: String? = null,
)

@Serializable
data class GitRestoredStash(
    val ref: String? = null,
    val branch: String? = null,
    val message: String? = null,
)

@Serializable
data class GitCommitResponse(
    val ok: Boolean? = null,
    val sha: String? = null,
    @SerialName("short_sha") val shortSha: String? = null,
    val message: String? = null,
    val status: GitStatusResponse? = null,
    val git: GitStatusResponse? = null,
    val error: String? = null,
)

@Serializable
data class GitCommitMessageResponse(
    val ok: Boolean? = null,
    val message: String? = null,
    val truncated: Boolean? = null,
    val error: String? = null,
)

/** `GET /api/git/review/ship-info?path=` answer (#1391/#1873): gh readiness and the branch PR. */
@Serializable
data class GitShipInfoResponse(
    val ghReady: Boolean? = null,
    val pr: GitPullRequestDto? = null,
)

@Serializable
data class GitPullRequestDto(
    val number: Int? = null,
    val url: String? = null,
    val state: String? = null,
)

/** `POST /api/git/review/create-pr` answer (#1873): the new PR's URL, or an error field. */
@Serializable
data class GitCreatePullRequestResponse(
    val url: String? = null,
    val error: String? = null,
)

/**
 * One row of the Hermes host's `GET /api/sessions/{key}?profile=`: the fields a Move to Hermes
 * reconcile reads as a chat's snapshot. The host answers the row at the top level (iOS
 * `MoveToHermesReconcile.Snapshot`), and its SQLite flags may arrive as `0`/`1`.
 */
@Serializable
data class SessionRowResponse(
    val id: String? = null,
    val title: String? = null,
    @Serializable(with = FlagBooleanSerializer::class)
    val pinned: Boolean? = null,
    @Serializable(with = FlagBooleanSerializer::class)
    val hidden: Boolean? = null,
    /** The folder the chat opens in, which the host calls `cwd`. */
    val cwd: String? = null,
    /** The Profile the row belongs to (`profile` on the host's row, #651). */
    val profile: String? = null,
    @SerialName("parent_session_id") val parentSessionId: String? = null,
    /**
     * The row's model settings, read raw: a subagent's row carries `_delegate_from`, the
     * session that delegated to it (iOS `BotJSON.modelConfigText`).
     */
    @SerialName("model_config") val modelConfig: JsonElement? = null,
    /** Why the session ended; `"compression"` marks a segment that is not a conversation's parent. */
    @SerialName("end_reason") val endReason: String? = null,
    /**
     * The counters a `PATCH /api/sessions/{key}` sidebar write is fenced on (#558): the row's
     * `runtime_revision` (`expected_revision`) and `runtime_generation` (`expected_generation`).
     * Absent on a host that predates the fence.
     */
    @Serializable(with = LossyNullableIntSerializer::class)
    @SerialName("runtime_revision") val runtimeRevision: Int? = null,
    @Serializable(with = LossyNullableIntSerializer::class)
    @SerialName("runtime_generation") val runtimeGeneration: Int? = null,
)

/** A JSON flag that may arrive as `true`/`false` or as SQLite's `1`/`0`. */
object FlagBooleanSerializer : KSerializer<Boolean?> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("FlagBoolean") {
        element<Boolean?>("value")
    }

    override fun deserialize(decoder: Decoder): Boolean? {
        val jsonDecoder = decoder as? JsonDecoder ?: return decoder.decodeBoolean()
        return when (val element = jsonDecoder.decodeJsonElement()) {
            JsonNull -> null
            is JsonPrimitive -> element.booleanOrNull ?: element.contentOrNull?.toIntOrNull()?.let { it != 0 }
            else -> null
        }
    }

    override fun serialize(encoder: Encoder, value: Boolean?) {
        val jsonEncoder = encoder as? JsonEncoder
        if (jsonEncoder != null) {
            jsonEncoder.encodeJsonElement(value?.let(::JsonPrimitive) ?: JsonNull)
        } else {
            encoder.encodeBoolean(value == true)
        }
    }
}
