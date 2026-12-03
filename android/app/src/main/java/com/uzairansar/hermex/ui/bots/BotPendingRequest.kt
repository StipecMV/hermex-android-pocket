package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.transport.HermesServerFrame
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * A request that parks a bot's work until someone answers it (iOS `BotPendingRequest`,
 * commit `a3bfd683`).
 *
 * Approvals and questions can also come from the resume snapshot (`pending_approval`,
 * `pending_clarify`), so an answer given in Desktop clears them on the next read and
 * nothing has to poll. A live request arrives as a server→client JSON-RPC call
 * ([BotServerRequest]), the only shape a credential or Desktop-task prompt takes.
 *
 * Only [DesktopTask] is unanswerable, and not for want of a credential path: the answer
 * is data Hermes Desktop's own window holds, so no client without that window can
 * produce one.
 */
sealed interface BotPendingRequest {
    /** The host's id for this request: the server request envelope's id. */
    val requestId: String

    /** False only for the kinds whose answer lives in the Desktop renderer. */
    val isAnswerable: Boolean get() = true

    data class Approval(val approval: BotApprovalRequest) : BotPendingRequest {
        override val requestId: String get() = approval.requestId
    }

    data class Question(val question: BotQuestionRequest) : BotPendingRequest {
        override val requestId: String get() = question.requestId
    }

    data class Credential(val credential: BotCredentialRequest) : BotPendingRequest {
        override val requestId: String get() = credential.requestId
    }

    data class DesktopTask(val task: BotDesktopTaskRequest) : BotPendingRequest {
        override val requestId: String get() = task.requestId
        override val isAnswerable: Boolean get() = false
    }
}

/**
 * One server→client request as the host sent it: a string envelope id, a method and its
 * `params` (iOS `BotServerRequest`, `BotPendingRequest.swift:39-73`).
 *
 * [pending] is the card the method raises, or null for a method this build does not know.
 * `connector` and `mcp` are a connection operation carried elsewhere, and a password-vault
 * prompt (`vault.*`) stays open on the host without a card here. A request with no card is
 * never answered — not even with an error — because a reply from the phone would pre-empt
 * the Hermes Desktop window that can answer it.
 */
data class BotServerRequest(
    /** The envelope id an answer is keyed by. */
    val id: String,
    val method: String,
    /** The session the host addressed; another session's request is not this chat's. */
    val sessionId: String,
    /** A canonical prompt's `execution_generation`, kept for an answer that echoes it. */
    val executionGeneration: Int?,
    val pending: BotPendingRequest?,
) {
    companion object {
        /**
         * Reads the frame the way iOS `BotServerRequest.init` does: a non-blank id, method
         * and `session_id` are required, and the method alone decides the card.
         */
        fun from(frame: HermesServerFrame.ServerRequest): BotServerRequest? {
            val id = frame.id.takeIf { it.isNotBlank() } ?: return null
            val method = frame.method.takeIf { it.isNotBlank() } ?: return null
            val sessionId = frame.params.text("session_id") ?: return null
            return BotServerRequest(
                id = id,
                method = method,
                sessionId = sessionId,
                executionGeneration = frame.executionGeneration,
                pending = pending(method, id, frame.params),
            )
        }

        private fun pending(method: String, id: String, params: JsonObject): BotPendingRequest? =
            when (method) {
                "approval" -> BotApprovalRequest.fromJson(params)?.let(BotPendingRequest::Approval)
                // iOS keys a server request's question by the envelope id, which a clarify
                // request's payload does not repeat.
                "clarify" -> BotQuestionRequest.fromJson(
                    JsonObject(params + ("request_id" to JsonPrimitive(id))),
                )?.let(BotPendingRequest::Question)

                else -> BotCredentialRequest.from(method, id, params)?.let(BotPendingRequest::Credential)
                    ?: BotDesktopTaskRequest.Kind.fromWire(method)
                        ?.let { BotPendingRequest.DesktopTask(BotDesktopTaskRequest(kind = it, requestId = id)) }
            }
    }
}

/**
 * One pending dangerous-command approval. The host precomputes `choices` from its own
 * smart-approval and permanent-allow policy, so the phone offers exactly what the host
 * offered rather than inventing a fifth option.
 */
data class BotApprovalRequest(
    val requestId: String,
    /** The command as the host redacted it. Null when the gate was not command-shaped. */
    val command: String?,
    /** Why the host flagged this action, from `description`. */
    val consequence: String?,
    /** The host may include the tool's own folder, which takes precedence over session.info. */
    val workingDirectory: String?,
    /** Server order, `once` first and `deny` last. Never empty. */
    val choices: List<Choice>,
    /**
     * What Allow session and Always allow would allowlist: `pattern_keys`, else
     * `[pattern_key]`. Empty when the host sent neither.
     */
    val patternKeys: List<String>,
    /**
     * The gated tool, when the host names it. Absent at the pin, where a plugin rule carries
     * its tool in the key or the command instead.
     */
    val toolName: String?,
) {
    /**
     * What Allow session and Always allow cover on this bot's Profile, or null when Allow
     * session isn't offered (a smart-denied prompt, or a room approval's once and deny)
     * (iOS `BotApprovalRequest.scopeLine`, `BotPendingRequest.swift:104-112`).
     */
    val scopeLine: ApprovalScope.Line?
        get() = ApprovalScope.line(
            keys = patternKeys,
            description = consequence,
            command = command,
            toolName = toolName,
            offersSession = choices.contains(Choice.Session),
            offersAlways = choices.contains(Choice.Always),
        )

    /** The host's wire vocabulary for `approval.respond`'s `choice`. */
    enum class Choice(val wire: String) {
        Once("once"),
        Session("session"),
        Always("always"),
        Deny("deny"),
        ;

        /** True for the choice that writes a permanent rule into the host's config. */
        val isPermanent: Boolean get() = this == Always

        companion object {
            fun fromWire(value: String): Choice? = entries.firstOrNull { it.wire == value }
        }
    }

    companion object {
        /**
         * Null when the payload carries no usable request id: without one the phone
         * cannot address `approval.respond` and must not guess FIFO order.
         */
        fun fromJson(json: JsonElement?): BotApprovalRequest? {
            val payload = json as? JsonObject ?: return null
            val id = payload.text("request_id") ?: return null
            val present = payload["choices"]
            val choices = when {
                // A present `choices` is the host speaking, and nothing may be added to what
                // it offered. If a newer host renames the lot so none of it parses, Deny is
                // the only thing left that is safe to offer: rebuilding here would invent an
                // Always allow the host never sanctioned.
                present is JsonArray -> {
                    val parsed = present.mapNotNull { element ->
                        (element as? JsonPrimitive)?.contentOrNull?.let(Choice::fromWire)
                    }
                    when {
                        parsed.isEmpty() -> listOf(Choice.Deny)
                        parsed.contains(Choice.Deny) -> parsed
                        else -> parsed + Choice.Deny
                    }
                }

                // Present but not a list (null, a string, an object): not an older host, so
                // nothing is rebuilt and Deny is the only safe offer.
                payload.containsKey("choices") -> listOf(Choice.Deny)

                else -> {
                    // Only an absent `choices` is an older host; rebuild what it would send.
                    buildList {
                        add(Choice.Once)
                        if (payload.flag("smart_denied") != true && payload.flag("allow_session") != false) {
                            add(Choice.Session)
                            if (payload.flag("allow_permanent") != false) add(Choice.Always)
                        }
                        add(Choice.Deny)
                    }
                }
            }
            val keys = (payload["pattern_keys"] as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }
            return BotApprovalRequest(
                requestId = id,
                command = payload.text("command"),
                consequence = payload.text("description"),
                workingDirectory = payload.text("cwd"),
                choices = choices,
                patternKeys = keys.ifEmpty { listOfNotNull(payload.text("pattern_key")) },
                toolName = payload.text("tool_name"),
            )
        }
    }
}

/**
 * One pending clarify request: either the single-question shape
 * (`question`/`choices`/`multi_select`) or the batch shape (`questions`), which locks one
 * answer per question id and carries the locked ones back on reconnect.
 */
data class BotQuestionRequest(
    val requestId: String,
    val questions: List<Question>,
) {
    /**
     * One offered answer. [wireLabel] goes back to the host verbatim; the host strips its
     * own "(Recommended)" suffix, so presentation never leaks into the answer and the
     * phone never has to reconstruct a label.
     */
    data class Choice(
        val id: Int,
        val wireLabel: String,
    ) {
        val isRecommended: Boolean
        val label: String

        init {
            val trimmed = wireLabel.trim()
            isRecommended = trimmed.lowercase().endsWith(RECOMMENDED_SUFFIX.lowercase())
            label = if (isRecommended) {
                trimmed.dropLast(RECOMMENDED_SUFFIX.length).trim()
            } else {
                trimmed
            }
        }

        companion object {
            const val RECOMMENDED_SUFFIX = "(Recommended)"
        }
    }

    data class Question(
        /**
         * The host's `qid`. Null for the single-question shape, whose `clarify.respond`
         * carries no `question_id`.
         */
        val wireId: String?,
        val prompt: String,
        /** Empty means open-ended: free text is the only answer. */
        val choices: List<Choice>,
        val allowsMultipleChoices: Boolean,
        /** An answer already locked on the host, replayed so a reconnect restores it. */
        val lockedAnswer: String?,
    ) {
        val isAnswered: Boolean get() = lockedAnswer != null
    }

    /** True when the host used the batch shape, which needs one `clarify.respond` per id. */
    val isBatch: Boolean get() = questions.firstOrNull()?.wireId != null
    val unansweredCount: Int get() = questions.count { !it.isAnswered }

    companion object {
        /**
         * Null when the payload has no request id or no readable question, which is how a
         * host that carries the key but no content degrades to "no card".
         */
        fun fromJson(json: JsonElement?): BotQuestionRequest? {
            val payload = json as? JsonObject ?: return null
            val id = payload.text("request_id") ?: return null
            val locked = payload["answers"] as? JsonObject
            val rows = payload["questions"] as? JsonArray
            if (rows != null && rows.isNotEmpty()) {
                val parsed = rows.mapNotNull { row ->
                    val item = row as? JsonObject ?: return@mapNotNull null
                    val qid = item.text("qid") ?: item.text("id") ?: return@mapNotNull null
                    val prompt = item.text("question") ?: return@mapNotNull null
                    Question(
                        wireId = qid,
                        prompt = prompt,
                        choices = choices(item["choices"]),
                        allowsMultipleChoices = item.flag("multi_select") == true,
                        lockedAnswer = locked?.text(qid),
                    )
                }
                if (parsed.isEmpty()) return null
                return BotQuestionRequest(requestId = id, questions = parsed)
            }
            val prompt = payload.text("question") ?: return null
            return BotQuestionRequest(
                requestId = id,
                questions = listOf(
                    Question(
                        wireId = null,
                        prompt = prompt,
                        choices = choices(payload["choices"]),
                        allowsMultipleChoices = payload.flag("multi_select") == true,
                        lockedAnswer = null,
                    ),
                ),
            )
        }

        private fun choices(json: JsonElement?): List<Choice> =
            (json as? JsonArray).orEmpty().mapIndexedNotNull { index, row ->
                val label = (row as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                if (label.isEmpty()) null else Choice(id = index, wireLabel = label)
            }
    }
}

/**
 * A value only the person can supply: the Mac's administrator password, or a secret the
 * bot asked for by name.
 *
 * The phone answers these with `request.answer`'s bare response frame, `{value}` keyed by
 * the request's envelope id (iOS `HermesGateway.respond(toRequest:)`); iOS 2.2.0 has no
 * `sudo.respond` or `secret.respond`. An empty value is the host's documented skip and
 * releases the bot without one.
 */
data class BotCredentialRequest(
    val kind: Kind,
    val requestId: String,
    /** `secret` only: the name the host stores the value under. */
    val envVar: String?,
    /** `secret` only: the host's own words for what it wants. */
    val prompt: String?,
) {
    /** The server request's method, which is also the kind's wire name. */
    enum class Kind(val wire: String) {
        Sudo("sudo"),
        Secret("secret"),
        ;

        val title: String
            get() = when (this) {
                Sudo -> "Administrator password needed"
                Secret -> "Secret needed"
            }

        /** What skipping costs, so declining is an informed choice too. */
        val skipConsequence: String
            get() = when (this) {
                Sudo -> "Skip to let the command fail instead."
                Secret -> "Skip to continue without it."
            }

        companion object {
            fun fromWire(value: String): Kind? = entries.firstOrNull { it.wire == value }
        }
    }

    /** What the bot is asking for, preferring the host's wording when it sent any. */
    val detail: String
        get() = when (kind) {
            Kind.Sudo -> "A command on this Mac needs an administrator password to run."
            Kind.Secret -> prompt ?: "This bot needs a secret value to carry on."
        }

    /**
     * Where the value ends up, stated before it is typed. `sudo` is used for the one
     * command and never written down; `secret` is saved on the host under [envVar].
     * Neither is ever stored by Hermex.
     */
    val handling: String
        get() = when (kind) {
            Kind.Sudo -> "Sent to this bot's Mac to run this command. Hermex never saves it."
            Kind.Secret -> envVar?.let { "Saved on this bot's Mac as $it. Hermex never saves it." }
                ?: "Saved on this bot's Mac. Hermex never saves it."
        }

    companion object {
        /**
         * The server request that raises a credential prompt, or null for any other method.
         * The envelope id is the request id the answer is keyed by.
         */
        fun from(method: String, requestId: String, params: JsonObject): BotCredentialRequest? {
            val kind = Kind.fromWire(method) ?: return null
            return BotCredentialRequest(
                kind = kind,
                requestId = requestId,
                envVar = params.text("env_var"),
                prompt = params.text("prompt"),
            )
        }
    }
}

/**
 * Work Hermes Desktop's own window performs and answers by itself: serializing its
 * terminal scrollback, the OS window beneath it, its preview pane.
 *
 * Nobody types an answer to these, on the phone or at the Mac. Each carries a host-side
 * deadline — 30s for the reads, 45s for the preview and tour — after which the tool takes an
 * empty answer and the bot carries on. So the phone reports the wait rather than sending
 * anyone to a desk they are not sitting at. MCP work is not one of these: it is a
 * `manage_connections` operation, an event plus an RPC (iOS `BotConnectionOperation`).
 */
data class BotDesktopTaskRequest(
    val kind: Kind,
    val requestId: String,
) {
    /** The server request's method. */
    enum class Kind(val wire: String) {
        Tour("tour"),
        TerminalRead("terminal.read"),
        WindowRead("window.read"),
        PreviewRead("preview.read"),
        PreviewAct("preview.act"),
        ;

        /** What is happening, in the user's words rather than the wire name. */
        val title: String
            get() = when (this) {
                TerminalRead -> "This bot is reading a terminal on the Mac."
                WindowRead -> "This bot is reading a window on the Mac."
                PreviewRead -> "This bot is reading the preview pane on the Mac."
                PreviewAct -> "This bot is using the preview pane on the Mac."
                Tour -> "This bot is running a tour in Hermes Desktop."
            }

        val detail: String
            get() = "Hermes Desktop answers this by itself, and the bot carries on without it " +
                "if it cannot. There is nothing to do here or at the Mac."

        companion object {
            fun fromWire(value: String): Kind? = entries.firstOrNull { it.wire == value }
        }
    }
}

/**
 * One question's answer on its way to `clarify.respond`. [questionId] is the host's `qid`
 * for a batch and null for the single-question shape.
 */
data class BotQuestionAnswer(
    val questionId: String?,
    val text: String,
) {
    /**
     * Multi-select answers go over the wire as a JSON array string; the host parses that,
     * a bare array is not part of the contract.
     */
    constructor(questionId: String?, selections: List<String>) : this(
        questionId = questionId,
        text = JsonArray(selections.map { JsonPrimitive(it) }).toString(),
    )
}

/**
 * Why the request on screen can no longer be acted on, scoped to the request it describes
 * so a newer request never inherits an older verdict.
 */
data class BotRequestResolution(
    val requestId: String,
    val outcome: Outcome,
) {
    enum class Outcome {
        /** The host accepted the answer. The next snapshot removes the request. */
        Answered,

        /** The host had nothing left to resolve: answered on another surface, or expired. */
        AlreadyResolved,

        /** Delivery failed in a way that cannot distinguish sent from not sent. */
        Uncertain,
    }

    /**
     * True while the request must stay inert. An uncertain outcome warns instead of
     * locking the user out: the phone never resends, but a deliberate second answer after
     * checking Desktop is the user's call, not a replay.
     */
    val blocksFurtherAnswers: Boolean get() = outcome != Outcome.Uncertain

    val message: String
        get() = when (outcome) {
            Outcome.Answered -> "Answer sent."
            Outcome.AlreadyResolved -> "This request was already answered or has expired."
            Outcome.Uncertain ->
                "Answer outcome unknown. Check this bot in Desktop before answering again."
        }
}

/* ---------------------------------------------------------------- wire helpers */

/** Read a trimmed, non-empty string without inventing one for a number or an object. */
internal fun JsonObject.text(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

/** Read a flag the way the host writes them, tolerant of a boolean sent as a string. */
internal fun JsonObject.flag(key: String): Boolean? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    return primitive.booleanOrNull ?: when (primitive.contentOrNull) {
        "true" -> true
        "false" -> false
        else -> null
    }
}

/** Read an integer the host answered, or null for anything that is not one. */
internal fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
