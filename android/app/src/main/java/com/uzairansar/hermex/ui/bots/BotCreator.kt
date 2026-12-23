package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.transport.HermesHostRequest
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesNewProfile
import com.uzairansar.hermex.transport.HermesProfileCalls
import com.uzairansar.hermex.transport.HermesProfileChanges
import com.uzairansar.hermex.transport.HermesProfileLook
import com.uzairansar.hermex.transport.HermesSessionWrite
import com.uzairansar.hermex.transport.HermesSessionWrites
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** One step of the creator, in the order iOS `BotCreator.create` runs them. */
enum class BotCreateStep(val title: String) {
    Profile("Profile"),
    Look("Look"),
    Chat("Bot Chat"),
}

/** One step's outcome (iOS `BotCreator.Outcome`). */
sealed interface BotCreatorOutcome {
    data object Done : BotCreatorOutcome

    data class Failed(val message: String) : BotCreatorOutcome

    data object Uncertain : BotCreatorOutcome
}

enum class BotCreatePhase { Editing, Creating, Created }

/**
 * The New Bot / Duplicate Bot sheet's state (iOS `BotCreator.Draft` + observable properties):
 * the title and role, the drawn appearance, the model pair and the optional instructions and
 * bundled-skills toggle. One immutable value so Compose recomposes on each change.
 */
data class BotCreateState(
    val title: String = "",
    val role: String = "",
    val sharesCredentials: Boolean = true,
    val instructions: String = "",
    val skipsBundledSkills: Boolean = false,
    val appearance: BotAppearance = BotAppearance.Default,
    val model: BotDefaultModel? = null,
    val phase: BotCreatePhase = BotCreatePhase.Editing,
    val outcomes: Map<BotCreateStep, BotCreatorOutcome> = emptyMap(),
    val note: String? = null,
)

/**
 * The New Bot and Duplicate Bot flow (#566 S4, iOS `BotCreator` / `BotCreateView`):
 *
 *  1. `profiles.create` from scratch (`soul`, `no_skills`, `share_auth`/`mirror_credentials`,
 *     `model`/`provider`) or cloned from the source (`clone_from`) when duplicating;
 *  2. `profiles.configure` writing the new bot's look under its title at revision 0 (the source's
 *     generated face rides along on a duplicate);
 *  3. the canonical Bot Chat: `session.list{profile}` first, then `session.create` only when the
 *     host has none — never the webui `/api/session/new` path.
 *
 * The wire is the caller's `HostProfileSession` (`BotProfileWire`), so every call — including
 * `session.list` and `session.create` — rides the one host socket the roster already holds. A
 * refused or lost create stops before writing a look or chat, and an interrupted create leaves
 * its unfinished steps visibly uncertain rather than silently retrying.
 */
class BotCreator(
    roster: List<BotSummary>,
    private val source: BotSummary? = null,
    private val wire: BotProfileWire? = null,
    private val onCreated: (String) -> Unit = {},
) {
    private data class Draft(
        val title: String = "",
        val role: String = "",
        val sharesCredentials: Boolean = true,
        val instructions: String = "",
        val skipsBundledSkills: Boolean = false,
        val appearance: BotAppearance = BotAppearance.Default,
        val model: BotDefaultModel? = null,
    )

    private val rosterIds: Set<String> = roster.map { it.id }.toSet()
    private val baseLook: JsonObject
    private var draft: Draft
    private val _ui: MutableStateFlow<BotCreateState>
    val ui: StateFlow<BotCreateState>

    init {
        if (source != null) {
            val prefill = BotDuplicate.prefill(source)
            val appearance = BotAppearance.read(source.look).let {
                it.copy(
                    shape = it.shape ?: BotAvatarShape.Circle.raw,
                    color = it.color ?: "#38bdf8",
                    custom = true,
                    imageKind = BotAppearance.DRAWN_KIND,
                )
            }
            baseLook = prefill.appearance
            draft = Draft(
                title = prefill.title,
                role = source.description.orEmpty(),
                appearance = appearance,
            )
        } else {
            baseLook = JsonObject(emptyMap())
            draft = Draft(
                appearance = BotAppearance(
                    shape = BotAvatarShape.Circle.raw,
                    color = "#38bdf8",
                    custom = true,
                    imageKind = BotAppearance.DRAWN_KIND,
                ),
            )
        }
        _ui = MutableStateFlow(draft.toUi())
        ui = _ui
    }

    private fun Draft.toUi(): BotCreateState = BotCreateState(
        title = title,
        role = role,
        sharesCredentials = sharesCredentials,
        instructions = instructions,
        skipsBundledSkills = skipsBundledSkills,
        appearance = appearance,
        model = model,
        phase = BotCreatePhase.Editing,
    )

    val isDuplicate: Boolean get() = source != null

    /** The Profile name the title mints (iOS `BotProfileName.slug`); empty while unusable. */
    val name: String get() = BotDuplicate.slug(_ui.value.title).orEmpty()

    val hasStarted: Boolean get() = _ui.value.outcomes.isNotEmpty()

    val nameIsTaken: Boolean get() = name in rosterIds

    /** Why the title cannot create yet (iOS `nameProblem`), or null. Catalog key with `%@`. */
    val nameProblem: String?
        get() {
            if (hasStarted || _ui.value.title.isBlank()) return null
            val problem = BotDuplicate.nameProblem(_ui.value.title, rosterIds) ?: return null
            return problem
        }

    val canCreate: Boolean
        get() {
            val state = _ui.value
            return state.phase == BotCreatePhase.Editing &&
                BotDuplicate.canCreate(state.title, rosterIds) &&
                (hasStarted || !nameIsTaken)
        }

    val needsAttention: Boolean
        get() = _ui.value.note != null || _ui.value.outcomes.values.any { it != BotCreatorOutcome.Done }

    private fun edit(transform: (Draft) -> Draft) {
        if (_ui.value.phase != BotCreatePhase.Editing) return
        draft = transform(draft)
        _ui.update { current ->
            current.copy(
                title = draft.title,
                role = draft.role,
                sharesCredentials = draft.sharesCredentials,
                instructions = draft.instructions,
                skipsBundledSkills = draft.skipsBundledSkills,
                appearance = draft.appearance,
                model = draft.model,
            )
        }
    }

    fun setTitle(value: String) = edit { it.copy(title = value) }
    fun setRole(value: String) = edit { it.copy(role = value) }
    fun setSharesCredentials(value: Boolean) = edit { it.copy(sharesCredentials = value) }
    fun setInstructions(value: String) = edit { it.copy(instructions = value) }
    fun setSkipsBundledSkills(value: Boolean) = edit { it.copy(skipsBundledSkills = value) }
    fun setModel(modelId: String?, provider: String?) =
        edit { it.copy(model = BotDefaultModel.from(modelId, provider)) }

    fun setShape(shape: BotAvatarShape) = edit { it.copy(appearance = it.appearance.withShape(shape)) }

    fun setColor(color: BotAvatarColor) = edit { it.copy(appearance = it.appearance.withColor(color)) }

    /** iOS `setColor(_ hex:)`: a stored palette hex is applied as the drawn face's colour. */
    fun setColor(hex: String) {
        val resolved = BotAvatarColor.resolve(hex) ?: BotAvatarColor(hex, hex)
        edit { it.copy(appearance = it.appearance.withColor(resolved)) }
    }

    fun setExpression(expression: BotAvatarExpression) =
        edit { it.copy(appearance = it.appearance.withExpression(expression)) }

    fun resetAppearance() = edit { it.copy(appearance = BotAppearance.Default) }

    fun close() {
        if (_ui.value.phase != BotCreatePhase.Creating) return
        val pending = BotCreateStep.entries.filter { _ui.value.outcomes[it] == null }
        _ui.update { current ->
            current.copy(
                phase = BotCreatePhase.Editing,
                outcomes = current.outcomes + pending.associateWith { BotCreatorOutcome.Uncertain },
            )
        }
    }

    /** Runs the three steps (iOS `BotCreator.create`): profile, look, canonical chat. */
    suspend fun create() {
        if (!canCreate) return
        val state = _ui.value
        _ui.update {
            it.copy(
                phase = BotCreatePhase.Creating,
                note = null,
                outcomes = it.outcomes.filterValues { outcome ->
                    outcome == BotCreatorOutcome.Done || outcome == BotCreatorOutcome.Uncertain
                },
            )
        }
        try {
            if (!createProfile(state)) {
                _ui.update { it.copy(phase = BotCreatePhase.Editing) }
                return
            }
            configureLook(state)
            if (!ensureChat(state)) {
                _ui.update { it.copy(phase = BotCreatePhase.Editing) }
                return
            }
            _ui.update { it.copy(phase = BotCreatePhase.Created) }
            onCreated(name)
        } catch (error: BotCreatorStop) {
            _ui.update { it.copy(phase = BotCreatePhase.Editing) }
        } catch (error: Throwable) {
            markUnfinishedStepsFailed(error.message ?: "Could not create this bot.")
            _ui.update { it.copy(phase = BotCreatePhase.Editing) }
        }
    }

    private suspend fun createProfile(state: BotCreateState): Boolean {
        val outcomes = _ui.value.outcomes
        if (outcomes[BotCreateStep.Profile] == BotCreatorOutcome.Done) return true
        if (outcomes[BotCreateStep.Profile] == BotCreatorOutcome.Uncertain) {
            val found = profileExists()
            if (found) {
                setOutcome(BotCreateStep.Profile, BotCreatorOutcome.Done)
                return true
            }
        }
        val role = state.role.trim().takeIf { it.isNotEmpty() }
        val model = state.model?.takeIf { it.isWritable }?.let { model ->
            com.uzairansar.hermex.transport.HermesProfileModel(model.id.trim(), model.provider.trim())
        }
        val profile = if (source != null) {
            HermesNewProfile(
                name = name,
                description = role,
                cloneFrom = source.id,
                model = model,
                sharesCredentials = state.sharesCredentials,
            )
        } else {
            HermesNewProfile(
                name = name,
                description = role,
                soul = state.instructions.trim().takeIf { it.isNotEmpty() },
                model = model,
                skipsBundledSkills = state.skipsBundledSkills,
                sharesCredentials = state.sharesCredentials,
            )
        }
        val reply = wire?.call(HermesProfileCalls.createRequest(profile))
            ?: BotProfileReply.Refused(CREATE_FAILED)
        val outcome = when (reply) {
            is BotProfileReply.Refused -> failedOutcome(reply.message, CREATE_REFUSED)
            is BotProfileReply.Answered -> {
                if (BotRosterActions.createOutcome(reply) == BotCreateOutcome.Created) {
                    BotCreatorOutcome.Done
                } else {
                    BotCreatorOutcome.Failed(CREATE_REFUSED)
                }
            }
        }
        setOutcome(BotCreateStep.Profile, outcome)
        if (outcome != BotCreatorOutcome.Done) throw BotCreatorStop()
        val payload = (reply as? BotProfileReply.Answered)?.result as? JsonObject
        val modelSet = payload?.flag("model_set") == true
        val inherited = (payload?.get("mirrored") as? JsonObject)?.flag("model_inherited") == true
        if (!modelSet && !inherited) {
            _ui.update {
                it.copy(
                    note = "No model is set for this bot yet. Pick one in Edit or in Hermes Desktop before chatting.",
                )
            }
        }
        return true
    }

    private suspend fun profileExists(): Boolean {
        val client = wire ?: return false
        val reply = client.call(
            HermesHostRequest(
                HermesMethod.ProfilesList,
                buildJsonObject { put("include_sessions", false) },
            ),
        )
        val payload = (reply as? BotProfileReply.Answered)?.result as? JsonObject ?: return false
        val rows = payload["profiles"] as? JsonArray ?: return false
        return rows.any { row ->
            ((row as? JsonObject)?.get("name") as? JsonPrimitive)?.contentOrNull?.trim() == name
        }
    }

    private suspend fun configureLook(state: BotCreateState) {
        if (_ui.value.outcomes[BotCreateStep.Look] == BotCreatorOutcome.Done) return
        val client = wire
        if (client == null) {
            setOutcome(BotCreateStep.Look, BotCreatorOutcome.Failed(LOOK_NOT_SAVED))
            return
        }
        val look = HermesProfileLook(
            fields = BotDuplicate.lookFields(baseLook, state.title),
            revision = 0,
        ).withAppearance(state.appearance.write())
        val reply = client.call(
            HermesProfileCalls.configureRequest(
                HermesProfileChanges(name = name, look = look),
            ),
        )
        val outcome = when (reply) {
            is BotProfileReply.Refused -> BotCreatorOutcome.Failed(LOOK_NOT_SAVED)
            is BotProfileReply.Answered -> {
                val applied = HermesProfileCalls.decodeApplied(reply.result)
                if (applied.applied("ui_meta")) BotCreatorOutcome.Done else BotCreatorOutcome.Failed(LOOK_NOT_SAVED)
            }
        }
        setOutcome(BotCreateStep.Look, outcome)
    }

    private suspend fun ensureChat(state: BotCreateState): Boolean {
        if (_ui.value.outcomes[BotCreateStep.Chat] == BotCreatorOutcome.Done) return true
        val client = wire
        if (client == null) {
            setOutcome(BotCreateStep.Chat, BotCreatorOutcome.Failed(UNSUPPORTED))
            return false
        }
        val listReply = client.call(
            HermesHostRequest(
                HermesMethod.SessionList,
                buildJsonObject { put("profile", name) },
            ),
        )
        when (listReply) {
            is BotProfileReply.Refused -> {
                setOutcome(BotCreateStep.Chat, failedOutcome(listReply.message, UNSUPPORTED))
                return false
            }
            is BotProfileReply.Answered -> {
                val payload = listReply.result as? JsonObject
                val sessions = payload?.get("sessions") as? JsonArray
                if (sessions == null) {
                    setOutcome(BotCreateStep.Chat, BotCreatorOutcome.Failed(UNSUPPORTED))
                    return false
                }
                if (sessions.isNotEmpty()) {
                    setOutcome(BotCreateStep.Chat, BotCreatorOutcome.Done)
                    return true
                }
            }
        }
        val create = HermesSessionWrites.request(HermesSessionWrite.Create(profile = name))
        val reply = client.call(create)
        val outcome = when (reply) {
            is BotProfileReply.Refused -> failedOutcome(reply.message, UNSUPPORTED)
            is BotProfileReply.Answered -> {
                val payload = reply.result as? JsonObject
                val sessionId = listOf("session_id", "stored_session_id", "session_key")
                    .firstNotNullOfOrNull { key ->
                        (payload?.get(key) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                    }
                if (sessionId != null) BotCreatorOutcome.Done else BotCreatorOutcome.Failed(UNSUPPORTED)
            }
        }
        setOutcome(BotCreateStep.Chat, outcome)
        return outcome == BotCreatorOutcome.Done
    }

    private fun setOutcome(step: BotCreateStep, outcome: BotCreatorOutcome) {
        _ui.update { it.copy(outcomes = it.outcomes + (step to outcome)) }
    }

    private fun markUnfinishedStepsFailed(message: String) {
        val pending = BotCreateStep.entries.filter { _ui.value.outcomes[it] == null }
        _ui.update { current ->
            current.copy(outcomes = current.outcomes + pending.associateWith { BotCreatorOutcome.Failed(message) })
        }
    }

    private fun failedOutcome(message: String, fallback: String): BotCreatorOutcome {
        val trimmed = message.trim()
        return if (trimmed == "Not connected to the host.") {
            BotCreatorOutcome.Uncertain
        } else {
            BotCreatorOutcome.Failed(trimmed.takeIf { it.isNotEmpty() } ?: fallback)
        }
    }

    private fun JsonObject.flag(key: String): Boolean? {
        val value = get(key) as? JsonPrimitive ?: return null
        return value.booleanOrNull ?: value.contentOrNull?.toBooleanStrictOrNull()
    }

    private companion object {
        const val CREATE_FAILED = "Could not create this bot."
        const val CREATE_REFUSED = "Hermes refused this name. It may already exist on the host."
        const val LOOK_NOT_SAVED = "The look was not saved. Edit the bot to set it."
        const val UNSUPPORTED = "This Hermes connection does not support Bot chat here."
    }
}

private class BotCreatorStop : Exception()