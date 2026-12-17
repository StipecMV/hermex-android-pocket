package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.transport.HermesServerFrame
import kotlin.math.ceil
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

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

    /**
     * A `manage_connections` operation: the bot asked to connect one or more apps, and the
     * host holds the tool until every row is connected or skipped, Continue settles it, Stop
     * interrupts it, or its deadline passes.
     *
     * It is an event plus an RPC, not a server request (iOS `BotPendingRequest.swift:349-543`):
     * `connection.request` opens it, each `connection.update` carries the full snapshot again,
     * the snapshot's `pending_connection` restores it, and `connection.respond` answers it by
     * `op_id`. Nothing about it is cached. [BotConnectionOperation] is the whole of that
     * contract; the event and RPC plumbing that produces one is #225's, so [BotServerRequest]
     * never classifies a frame into this case — iOS doesn't either.
     */
    data class Connection(val operation: BotConnectionOperation) : BotPendingRequest {
        override val requestId: String get() = operation.opId
    }
}

/**
 * One server→client request as the host sent it: a string envelope id, a method and its
 * `params` (iOS `BotServerRequest`, `BotPendingRequest.swift:39-73`).
 *
 * [pending] is the card the method raises, or null for a method this build does not know.
 * `connector` and `mcp` are a connection operation carried elsewhere, and an unknown method
 * stays open on the host without a card here. Password-vault prompts (`vault.*`) are
 * credential cards (#1874). A request with no card is never answered — not even with an
 * error — because a reply from the phone would pre-empt the Hermes Desktop window that can
 * answer it.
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
    /** The sandbox folder or website this approval covers, when the host sent one (#1911). */
    val target: Target? = null,
    /** The host's risk sentence for a sandbox target; null for a command approval. */
    val risk: String? = null,
) {
    /**
     * What Allow session and Always allow cover on this bot's Profile, or null when Allow
     * session isn't offered (a smart-denied prompt, or a room approval's once and deny)
     * (iOS `BotApprovalRequest.scopeLine`, `BotPendingRequest.swift:104-112`). A sandbox
     * target says nothing through the command-scope copy; its card states the target.
     */
    val scopeLine: ApprovalScope.Line?
        get() = if (target != null) {
            null
        } else {
            ApprovalScope.line(
                keys = patternKeys,
                description = consequence,
                command = command,
                toolName = toolName,
                offersSession = choices.contains(Choice.Session),
                offersAlways = choices.contains(Choice.Always),
            )
        }

    /**
     * The folder or website a sandbox approval names (iOS `BotApprovalRequest.Target`,
     * `BotPendingRequest.swift:67-80`, #1911). Its name is drawn as the host sent it, never
     * trimmed or rewritten; a blank path/host falls back to the command card.
     */
    sealed interface Target {
        /** The host's access vocabulary for a folder. */
        enum class FolderAccess(val wire: String) {
            Read("read"),
            ReadWrite("read_write"),
            ;

            companion object {
                fun fromWire(value: String?): FolderAccess? =
                    entries.firstOrNull { it.wire == value }
            }
        }

        data class Folder(val path: String, val access: FolderAccess?) : Target
        data class Site(override val name: String) : Target

        val name: String
            get() = when (this) {
                is Folder -> path
                is Site -> name
            }

        val title: String
            get() = when (this) {
                is Folder -> "Folder access"
                is Site -> "Website access"
            }

        val alwaysTitle: String
            get() = when (this) {
                is Folder -> "Always allow this folder?"
                is Site -> "Always allow this site?"
            }

        companion object {
            const val ALWAYS_CONSEQUENCE = "Hermes won’t ask again for it in any chat on this profile."

            /** Sandbox choices rename Allow once and Always allow (iOS `Target.choiceTitle`). */
            fun choiceTitle(choice: Choice): String? = when (choice) {
                Choice.Once -> "Allow"
                Choice.Always -> "Always allow…"
                Choice.Session, Choice.Deny -> null
            }
        }
    }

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
            val target = target(payload)
            val present = payload["choices"]
            val offered = when {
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
                .mapNotNull { element ->
                    val primitive = element as? JsonPrimitive ?: return@mapNotNull null
                    if (!primitive.isString) return@mapNotNull null
                    primitive.content.trim().takeIf(String::isNotEmpty)
                }
            return BotApprovalRequest(
                requestId = id,
                command = payload.text("command"),
                consequence = payload.text("description"),
                workingDirectory = payload.text("cwd"),
                // The server adds `session` by itself when it omits choices, so a sandbox
                // target never offers it (iOS `BotPendingRequest.swift:125`).
                choices = if (target == null) offered else offered.filter { it != Choice.Session },
                patternKeys = keys.ifEmpty { listOfNotNull(payload.text("pattern_key")) },
                toolName = payload.text("tool_name"),
                target = target,
                risk = target?.let { payload.text("risk") },
            )
        }

        /** Decodes a sandbox approval's `kind`/`path`/`host`/`label`, tolerantly (#1911). */
        internal fun target(payload: JsonObject): Target? = when (payload.text("kind")) {
            "access" -> {
                val path = payload.verbatimText("path") ?: return null
                Target.Folder(
                    path = path,
                    access = Target.FolderAccess.fromWire(payload.text("access")),
                )
            }

            "network" -> {
                val host = payload.verbatimText("host") ?: return null
                Target.Site(payload.verbatimText("label") ?: host)
            }

            else -> null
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

    /**
     * True when `answers` is exactly what this request expects (iOS
     * `HermesChatRequests.answerQuestion`): one keyed answer per outstanding batch question,
     * or the single unkeyed answer.
     */
    fun accepts(answers: List<BotQuestionAnswer>): Boolean = if (isBatch) {
        val outstanding = questions.filter { !it.isAnswered }.mapNotNull { it.wireId }
        answers.size == outstanding.size &&
            answers.mapNotNull { it.questionId }.toSet() == outstanding.toSet()
    } else {
        answers.size == 1 && answers.single().questionId == null
    }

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
    /** `vault.unlock_prompt` only: the password manager's display name. */
    val displayName: String? = null,
    /** `vault.save_login` only: the login's origin, drawn above the fields. */
    val origin: String? = null,
    /** `vault.save_login` / `vault.code`: the site the prompt is for. */
    val site: String? = null,
    /** `vault.code` only: the host's hint for where the code went. */
    val hint: String? = null,
) {
    /** The server request's method, which is also the kind's wire name. */
    enum class Kind(val wire: String) {
        Sudo("sudo"),
        Secret("secret"),
        VaultUnlock("vault.unlock_prompt"),
        VaultSaveLogin("vault.save_login"),
        VaultCode("vault.code"),
        ;

        val title: String
            get() = when (this) {
                Sudo -> "Administrator password needed"
                Secret -> "Secret needed"
                VaultUnlock -> "Unlock password manager"
                VaultSaveLogin -> "Save a login?"
                VaultCode -> "Verification code"
            }

        /** What skipping costs, so declining is an informed choice too. */
        val skipConsequence: String
            get() = when (this) {
                Sudo -> "Skip to let the command fail instead."
                Secret -> "Skip to continue without it."
                VaultUnlock -> "Skip to continue without unlocking it."
                VaultSaveLogin -> "Skip to continue without saving a login."
                VaultCode -> "Skip to continue without the code."
            }

        /** The field placeholder the card draws (iOS `fieldPrompt`). */
        val fieldPrompt: String
            get() = when (this) {
                Sudo -> "Administrator password"
                Secret -> "Secret value"
                VaultUnlock -> "Master password"
                VaultSaveLogin -> "Password"
                VaultCode -> "Verification code"
            }

        /** The submit button's label (iOS `sendLabel`). */
        val sendLabel: String
            get() = when (this) {
                Sudo, VaultUnlock -> "Send password"
                Secret -> "Send secret"
                VaultSaveLogin -> "Save login"
                VaultCode -> "Send code"
            }

        companion object {
            fun fromWire(value: String): Kind? = entries.firstOrNull { it.wire == value }
        }
    }

    /** The card's heading, naming the vault/site when the host sent one. */
    val title: String
        get() = when (kind) {
            Kind.Sudo -> "Administrator password needed"
            Kind.Secret -> "Secret needed"
            Kind.VaultUnlock -> displayName?.let { "Unlock $it" } ?: "Unlock password manager"
            Kind.VaultSaveLogin -> site?.let { "Save a login for $it?" } ?: "Save a login?"
            Kind.VaultCode -> site?.let { "Verification code for $it" } ?: "Verification code"
        }

    /** What the bot is asking for, preferring the host's wording when it sent any. */
    val detail: String?
        get() = when (kind) {
            Kind.Sudo -> "A command on this Mac needs an administrator password to run."
            Kind.Secret -> prompt ?: "This bot needs a secret value to carry on."
            Kind.VaultCode -> hint
            Kind.VaultUnlock, Kind.VaultSaveLogin -> null
        }

    /**
     * Where the value ends up, stated before it is typed. `sudo` is used for the one
     * command and never written down; `secret` is saved on the host under [envVar].
     * Neither is ever stored by Hermex. Vault prompts are answered on the host.
     */
    val handling: String?
        get() = when (kind) {
            Kind.Sudo -> "Sent to this bot's Mac to run this command. Hermex never saves it."
            Kind.Secret -> envVar?.let { "Saved on this bot's Mac as $it. Hermex never saves it." }
                ?: "Saved on this bot's Mac. Hermex never saves it."
            Kind.VaultUnlock, Kind.VaultSaveLogin, Kind.VaultCode -> null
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
                displayName = params.text("display_name"),
                origin = params.text("origin"),
                site = params.text("site"),
                hint = params.text("hint"),
            )
        }

        /**
         * A Save Login answer: one JSON string `{"identifier","password"}` (iOS
         * `saveLoginValue`). Null unless both fields are non-blank, because the host reads a
         * login missing either as declined.
         */
        fun saveLoginValue(identifier: String, password: String): String? {
            val trimmed = identifier.trim()
            if (trimmed.isEmpty() || password.isEmpty()) return null
            return buildJsonObject {
                put("identifier", trimmed)
                put("password", password)
            }.toString()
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
 *
 * The copy names who is waiting: the bot in a bot's chat, Hermes in any other chat, where
 * the host itself is acting (iOS `HermesRequestSubject`, `BotPendingRequest.swift:320-342`;
 * #1141). [subject] reads as [Subject.Bot] when the surface names neither, the same default
 * the Swift card declares (`BotPendingRequestCard.subject`).
 */
data class BotDesktopTaskRequest(
    val kind: Kind,
    val requestId: String,
    /** Which chat is showing the card: a bot's, or a regular Hermes chat's. */
    val subject: Subject = Subject.Bot,
) {
    /** Who the card says is waiting (iOS `HermesRequestSubject`). */
    enum class Subject { Bot, Hermes }

    /** The server request's method. */
    enum class Kind(val wire: String) {
        Tour("tour"),
        TerminalRead("terminal.read"),
        WindowRead("window.read"),
        PreviewRead("preview.read"),
        PreviewAct("preview.act"),
        ;

        /** What is happening, in the user's words rather than the wire name. */
        fun title(subject: Subject): String = when (this) {
            TerminalRead -> when (subject) {
                Subject.Bot -> "This bot is reading a terminal on the Mac."
                Subject.Hermes -> "Hermes is reading a terminal on the Mac."
            }

            WindowRead -> when (subject) {
                Subject.Bot -> "This bot is reading a window on the Mac."
                Subject.Hermes -> "Hermes is reading a window on the Mac."
            }

            PreviewRead -> when (subject) {
                Subject.Bot -> "This bot is reading the preview pane on the Mac."
                Subject.Hermes -> "Hermes is reading the preview pane on the Mac."
            }

            PreviewAct -> when (subject) {
                Subject.Bot -> "This bot is using the preview pane on the Mac."
                Subject.Hermes -> "Hermes is using the preview pane on the Mac."
            }

            Tour -> when (subject) {
                Subject.Bot -> "This bot is running a tour in Hermes Desktop."
                Subject.Hermes -> "Hermes is running a tour in Hermes Desktop."
            }
        }

        /** What happens next, naming the same subject the title does. */
        fun detail(subject: Subject): String = when (subject) {
            Subject.Bot -> "Hermes Desktop answers this by itself, and the bot carries on " +
                "without it if it cannot. There is nothing to do here or at the Mac."

            Subject.Hermes -> "Hermes Desktop answers this by itself, and Hermes carries on " +
                "without it if it cannot. There is nothing to do here or at the Mac."
        }

        companion object {
            fun fromWire(value: String): Kind? = entries.firstOrNull { it.wire == value }
        }
    }
}

/**
 * A `manage_connections` operation: one or more apps the bot asked for, and the host's
 * running snapshot of them (iOS `BotConnectionOperation`, `BotPendingRequest.swift:349-543`).
 *
 * Every frame is the whole snapshot, so [applying] keeps only a newer one; [Answer] is what
 * `connection.respond` sends. It is an event plus an RPC, never a server request.
 */
data class BotConnectionOperation(
    val opId: String,
    /** The host's write counter for this operation. A frame that is not newer is older. */
    val seq: Int,
    /** The host's deadline, epoch milliseconds; the card counts whole minutes to it. */
    val deadlineMillis: Long,
    val isSettled: Boolean,
    /** Server order, one row per name. */
    val targets: List<Target>,
) {
    /** One value an MCP install still needs; the card draws a field for each. */
    data class EnvField(
        val name: String,
        val isRequired: Boolean,
        val isSecret: Boolean,
        /**
         * The catalog's value for a non-secret field. The field starts with it, as on
         * Desktop, because the host never fills a default in by itself.
         */
        val defaultValue: String?,
        val prompt: String?,
    ) {
        /** What the field holds: the user's edit, else the default it starts with. */
        fun valueIn(values: Map<String, String>): String = values[name] ?: defaultValue.orEmpty()

        companion object {
            fun from(json: JsonElement?): EnvField? {
                val item = json as? JsonObject ?: return null
                val name = item.text("name") ?: return null
                return EnvField(
                    name = name,
                    // Absent means the host's own defaults: required, and masked to be safe.
                    isRequired = item.flag("required") != false,
                    isSecret = item.flag("secret") != false,
                    defaultValue = if (item.flag("secret") == false) item.text("default") else null,
                    prompt = item.text("prompt"),
                )
            }
        }
    }

    /**
     * One app the bot asked for. A value this build does not recognize keeps its row
     * readable but offers nothing, since the phone cannot tell what it permits.
     */
    data class Target(
        val name: String,
        val kind: Kind?,
        val action: Action?,
        val state: State?,
        val detail: String?,
        val instructions: String?,
        val discoveryError: String?,
        val connectUrl: String?,
        val requiredEnv: List<EnvField>,
    ) {
        enum class Kind(val wire: String) {
            Connector("connector"),
            Mcp("mcp"),
            ;

            companion object {
                fun fromWire(value: String): Kind? = entries.firstOrNull { it.wire == value }
            }
        }

        enum class Action(val wire: String) {
            Authorize("authorize"),
            Connect("connect"),
            Enable("enable"),
            Install("install"),
            Reconnect("reconnect"),
            ;

            companion object {
                fun fromWire(value: String): Action? = entries.firstOrNull { it.wire == value }
            }
        }

        enum class State(val wire: String) {
            Pending("pending"),
            Initiated("initiated"),
            Connected("connected"),
            Skipped("skipped"),
            Failed("failed"),
            Expired("expired"),
            Unavailable("unavailable"),
            NotConnected("not_connected"),
            ;

            companion object {
                fun fromWire(value: String): State? = entries.firstOrNull { it.wire == value }
            }
        }

        /**
         * The host lets the user skip any row still open: pending, started, failed or
         * expired. Connected and skipped rows are already resolved.
         */
        val canSkip: Boolean
            get() = kind != null && action != null &&
                state in setOf(State.Pending, State.Initiated, State.Failed, State.Expired)

        /**
         * A managed connector's vendor sign-in. It finishes in the browser and the host
         * notices the new account by itself, so the phone sends nothing back. Only an https
         * link opens: a failed or expired row's link is dead.
         */
        val linkToOpen: String?
            get() {
                if (kind != Kind.Connector || action == null) return null
                if (state != State.Pending && state != State.Initiated) return null
                val url = connectUrl ?: return null
                return url.takeIf { schemeOf(it) == "https" }
            }

        /**
         * An MCP sign-in, which redirects to a listener on the host's own loopback. A phone
         * browser dead-ends there, so it never gets the link.
         */
        val finishesOnTheMac: Boolean
            get() {
                if (kind != Kind.Mcp) return false
                if (action != Action.Authorize && connectUrl == null) return false
                return state == State.Pending || state == State.Initiated || state == State.Failed
            }

        /**
         * An MCP enable or install the phone approves, sending a value for each
         * [requiredEnv] field. A failed one runs again with the new values.
         */
        val canConnect: Boolean
            get() = kind == Kind.Mcp &&
                (action == Action.Enable || action == Action.Install) &&
                connectUrl == null &&
                (state == State.Pending || state == State.Failed)

        /**
         * The values Connect sends for what the fields hold: trimmed, and an emptied field
         * left out.
         */
        fun env(values: Map<String, String>): Map<String, String> = requiredEnv
            .mapNotNull { field ->
                val value = field.valueIn(values).trim()
                if (value.isEmpty()) null else field.name to value
            }
            .toMap()

        /**
         * True when this row connects with [env]: every required field filled, no field it
         * did not declare, and no empty value.
         */
        fun accepts(env: Map<String, String>): Boolean {
            if (!canConnect) return false
            val declared = requiredEnv.map { it.name }.toSet()
            return declared.containsAll(env.keys) &&
                env.values.none { it.isEmpty() } &&
                requiredEnv.all { !it.isRequired || env.containsKey(it.name) }
        }

        companion object {
            fun from(json: JsonElement?): Target? {
                val item = json as? JsonObject ?: return null
                val name = item.text("name") ?: return null
                return Target(
                    name = name,
                    kind = item.text("kind")?.let(Kind::fromWire),
                    action = item.text("action")?.let(Action::fromWire),
                    state = item.text("state")?.let(State::fromWire),
                    detail = item.text("detail"),
                    instructions = item.text("instructions"),
                    discoveryError = item.text("discovery_error"),
                    connectUrl = item.text("connect_url"),
                    requiredEnv = (item["required_env"] as? JsonArray).orEmpty().mapNotNull(EnvField::from),
                )
            }
        }
    }

    /** One row's answer, or Continue, on its way to `connection.respond`. */
    sealed interface Answer {
        data class Connect(val target: String, val env: Map<String, String>) : Answer
        data class Skip(val target: String) : Answer

        /** Settles the whole operation now; unresolved rows become `not_connected`. */
        data object ContinueWithout : Answer

        /** True when the row on screen offers this answer, with every required value filled. */
        fun isOffered(by: BotConnectionOperation): Boolean = when (this) {
            ContinueWithout -> true
            is Skip -> by.targets.firstOrNull { it.name == target }?.canSkip == true
            is Connect -> by.targets.firstOrNull { it.name == target }?.accepts(env) == true
        }

        /** The `result` object: one row per answer, or only `settled_by`. */
        fun result(): JsonObject = when (this) {
            is Connect -> buildJsonObject {
                put(
                    "targets",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("name", target)
                                put("status", "approved")
                                if (env.isNotEmpty()) {
                                    put("env", buildJsonObject { env.forEach { (name, value) -> put(name, value) } })
                                }
                            },
                        )
                    },
                )
            }

            is Skip -> buildJsonObject {
                put(
                    "targets",
                    buildJsonArray {
                        add(buildJsonObject { put("name", target); put("status", "skipped") })
                    },
                )
            }

            ContinueWithout -> buildJsonObject { put("settled_by", "continue") }
        }
    }

    /**
     * This operation after [frame]: every frame is the full snapshot, so a newer one
     * replaces it whole. An older or equal counter, or another operation's frame, changes
     * nothing.
     */
    fun applying(frame: BotConnectionOperation): BotConnectionOperation =
        if (frame.opId == opId && frame.seq > seq) frame else this

    companion object {
        /**
         * Reads `connection.request`, a `connection.update` or `pending_connection`. Null
         * without an id, a counter, a deadline or any readable row: there is nothing a card
         * could address, and the bot shows as blocked without one.
         */
        fun fromJson(json: JsonElement?): BotConnectionOperation? {
            val payload = json as? JsonObject ?: return null
            val opId = payload.text("op_id") ?: return null
            val seq = payload.int("seq") ?: return null
            val deadline = (payload["deadline_at"] as? JsonPrimitive)?.doubleOrNull ?: return null
            if (!deadline.isFinite() || deadline <= 0) return null
            val seen = mutableSetOf<String>()
            val targets = (payload["targets"] as? JsonArray).orEmpty()
                .mapNotNull(Target::from)
                .filter { seen.add(it.name) }
            if (targets.isEmpty()) return null
            return BotConnectionOperation(
                opId = opId,
                seq = seq,
                deadlineMillis = (deadline * 1000).toLong(),
                isSettled = payload.flag("settled") == true,
                targets = targets,
            )
        }

        /**
         * Whole minutes left before the host's deadline, never below one: the card stays
         * until the settled frame, which the deadline itself produces.
         */
        fun minutesLeft(untilMillis: Long, nowMillis: Long): Int =
            maxOf(1, ceil((untilMillis - nowMillis) / 60_000.0).toInt())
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
        ;

        companion object {
            /**
             * The verdict a `request.answer` receipt names: `ok` was accepted, `expired` was
             * already gone (answered elsewhere or past its deadline), and any other status is
             * no verdict at all (iOS `HermesConversation.answer`'s `proxy`, which treats a
             * missing `ok`/`expired` as an unsupported reply).
             */
            fun fromReceipt(status: String?): Outcome = when (status) {
                "ok" -> Answered
                "expired" -> AlreadyResolved
                else -> Uncertain
            }
        }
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

/** A string drawn verbatim, provided it is not blank after trimming (iOS `verbatim`). */
internal fun JsonObject.verbatimText(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.trim().isNotEmpty() }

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

/** A URL's scheme, lowercased, without pulling the Android framework into a pure model. */
private val URL_SCHEME = Regex("^([A-Za-z][A-Za-z0-9+.\\-]*):")

internal fun schemeOf(url: String): String? = URL_SCHEME.find(url)?.groupValues?.get(1)?.lowercase()
