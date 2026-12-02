package com.uzairansar.hermex.ui.bots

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
 * Approvals and questions are read from the resume snapshot (`pending_approval`,
 * `pending_clarify`), so an answer given in Desktop clears them on the next read and
 * nothing has to poll. Credential and Desktop-task requests exist only as live gateway
 * events, because the host's snapshot does not carry them.
 *
 * Only [DesktopTask] is unanswerable, and not for want of a credential path: the answer
 * is data Hermes Desktop's own window holds, so no client without that window can
 * produce one.
 */
sealed interface BotPendingRequest {
    /** The host's id for this request. Null only for a Desktop-task event that omitted one. */
    val requestId: String?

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
        override val requestId: String? get() = task.requestId
        override val isAnswerable: Boolean get() = false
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
    /** Server order, `once` first and `deny` last. Never empty. */
    val choices: List<Choice>,
) {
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
            val choices = when (val offered = payload["choices"]) {
                is JsonArray -> {
                    // A present `choices` is the host speaking, and nothing may be added
                    // to what it offered. If a newer host renames the lot so none of it
                    // parses, Deny is the only thing left that is safe to offer:
                    // rebuilding here would invent an Always allow the host never
                    // sanctioned.
                    val parsed = offered.mapNotNull { element ->
                        (element as? JsonPrimitive)?.contentOrNull?.let(Choice::fromWire)
                    }
                    when {
                        parsed.isEmpty() -> listOf(Choice.Deny)
                        parsed.contains(Choice.Deny) -> parsed
                        else -> parsed + Choice.Deny
                    }
                }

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
            return BotApprovalRequest(
                requestId = id,
                command = payload.text("command"),
                consequence = payload.text("description"),
                choices = choices,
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
 * A blocking request the phone learns about only from the live event stream.
 * `session.resume` carries `pending_approval` and `pending_clarify` and nothing else, so
 * a gap in the stream loses these rather than leaving a stale card up.
 */
sealed interface BotStreamRequest {
    val pending: BotPendingRequest

    /**
     * The gateway event prefix this was announced under, so the matching
     * `<prefix>.expire` tears down this card and not a different one.
     */
    val eventPrefix: String

    data class Credential(val request: BotCredentialRequest) : BotStreamRequest {
        override val pending: BotPendingRequest get() = BotPendingRequest.Credential(request)
        override val eventPrefix: String get() = request.kind.wire
    }

    data class DesktopTask(val request: BotDesktopTaskRequest) : BotStreamRequest {
        override val pending: BotPendingRequest get() = BotPendingRequest.DesktopTask(request)
        override val eventPrefix: String get() = request.kind.wire
    }

    companion object {
        /** The request a `<prefix>.request` event announces, or null for any other event. */
        fun requested(eventType: String, payload: JsonElement?): BotStreamRequest? {
            val prefix = prefix(eventType, "request") ?: return null
            val json = payload as? JsonObject ?: JsonObject(emptyMap())
            if (BotCredentialRequest.Kind.entries.any { it.wire == prefix }) {
                // Without a request id there is nothing to address `*.respond` to, and
                // guessing one would answer somebody else's prompt.
                val id = json.text("request_id") ?: return null
                return Credential(
                    BotCredentialRequest(
                        kind = BotCredentialRequest.Kind.fromWire(prefix)!!,
                        requestId = id,
                        envVar = json.text("env_var"),
                        prompt = json.text("prompt"),
                    ),
                )
            }
            val kind = BotDesktopTaskRequest.Kind.fromWire(prefix) ?: return null
            return DesktopTask(BotDesktopTaskRequest(kind = kind, requestId = json.text("request_id")))
        }

        /** The event prefix a `<prefix>.expire` event tears down, or null for any other event. */
        fun expiredPrefix(eventType: String): String? = prefix(eventType, "expire")

        private fun prefix(eventType: String, suffix: String): String? =
            if (eventType.endsWith(".$suffix")) eventType.dropLast(suffix.length + 1) else null
    }
}

/**
 * A value only the person can supply: the Mac's administrator password, or a secret the
 * bot asked for by name.
 *
 * The phone answers these. `sudo.respond` and `secret.respond` take a `request_id` from
 * any connected client — the host's own terminal UI answers them over the same methods —
 * so routing them to Desktop was a choice, not a constraint, and it is the wrong one for
 * someone away from their Mac. An empty value is the host's documented skip and releases
 * the bot without one.
 */
data class BotCredentialRequest(
    val kind: Kind,
    val requestId: String,
    /** `secret` only: the name the host stores the value under. */
    val envVar: String?,
    /** `secret` only: the host's own words for what it wants. */
    val prompt: String?,
) {
    /** The gateway event prefix, which is also the `*.respond` method's stem. */
    enum class Kind(val wire: String) {
        Sudo("sudo"),
        Secret("secret"),
        ;

        val respondMethod: String get() = "$wire.respond"

        /**
         * The param `*.respond` carries the typed value in. The host reads one name per
         * kind; a mismatched key answers with an empty string.
         */
        val valueKey: String
            get() = when (this) {
                Sudo -> "password"
                Secret -> "value"
            }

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
}

/**
 * Work Hermes Desktop's own window performs and answers by itself: serializing its
 * terminal scrollback, the OS window beneath it, its preview pane.
 *
 * Nobody types an answer to these, on the phone or at the Mac. Each carries a host-side
 * deadline — 30s for the reads, 45s for the preview and tour, ten minutes for an MCP
 * setup — after which the tool takes an empty answer and the bot carries on. So the
 * phone reports the wait rather than sending anyone to a desk they are not sitting at.
 */
data class BotDesktopTaskRequest(
    val kind: Kind,
    val requestId: String?,
) {
    /** The gateway event prefix, so `<raw>.request` and `<raw>.expire` both map here. */
    enum class Kind(val wire: String) {
        Tour("tour"),
        TerminalRead("terminal.read"),
        WindowRead("window.read"),
        McpSetup("mcp.setup"),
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
                McpSetup -> "This bot is waiting for an MCP server to be set up in Hermes Desktop."
            }

        /** True for the one kind a person actually walks through at the Mac. */
        val needsSomeoneAtTheMac: Boolean get() = this == McpSetup

        /**
         * True for the kind the phone can call off outright. Declining is not answering:
         * the setup card's work still only happens in Desktop, but saying no to it is a
         * decision, and the host takes that from here. The rest have nothing to decline —
         * the renderer answers or the deadline passes, and either way nobody is kept
         * waiting.
         */
        val isDeclinable: Boolean get() = this == McpSetup

        val respondMethod: String get() = "$wire.respond"

        val detail: String
            get() = if (needsSomeoneAtTheMac) {
                "Hermes Desktop walks someone through this on the Mac. Skip it here and the " +
                    "bot carries on without the server."
            } else {
                "Hermes Desktop answers this by itself, and the bot carries on without it if " +
                    "it cannot. There is nothing to do here or at the Mac."
            }

        companion object {
            fun fromWire(value: String): Kind? = entries.firstOrNull { it.wire == value }
        }
    }

    companion object {
        /**
         * The `result` an explicit decline carries. The host passes the object straight
         * through to the tool, which reads `declined` as a final no and is told never to
         * re-ask — unlike an unanswered card, which only means the ten-minute deadline
         * passed.
         */
        const val DECLINED_RESULT = """{"status":"declined"}"""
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
