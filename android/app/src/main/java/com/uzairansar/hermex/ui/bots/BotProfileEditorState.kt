package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.core.model.ProfileSummary
import com.uzairansar.hermex.transport.HermesHostRequest
import com.uzairansar.hermex.transport.HermesProfileCalls
import com.uzairansar.hermex.transport.HermesProfileCapability
import com.uzairansar.hermex.transport.HermesProfileChanges
import com.uzairansar.hermex.transport.HermesProfileLook
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * What one gateway call came back as. A socket that never wrote the frame is a [Refused] too:
 * the caller must not read a lost send as a save.
 */
sealed interface BotProfileReply {
    /** The host answered; `result` is its JSON-RPC `result`. */
    data class Answered(val result: JsonElement?) : BotProfileReply

    /** The frame was not sent, or the host answered an error. Nothing was written. */
    data class Refused(val message: String) : BotProfileReply
}

/**
 * The one call the persona editor makes. The app binds it to the host's gateway socket
 * (`ChatHostTransport.send`), so nothing here knows about sockets, retries or auth.
 */
fun interface BotProfileWire {
    suspend fun call(request: HermesHostRequest): BotProfileReply
}

/** A Profile as the roster already drew it, before `profiles.describe` answered. */
data class BotProfileSeed(
    /** The canonical Profile name — every call addresses the bot by it. */
    val name: String,
    /** The title the roster showed; the look's own `title` wins once it is read. */
    val title: String,
    /** The roster row's `ui_meta`, whose `hermes-bots` block is Desktop's look. */
    val uiMeta: JsonElement? = null,
    /** `ui_meta_revisions["hermes-bots"]`; null reads as revision 0, as Desktop does. */
    val lookRevision: Int? = null,
    /**
     * The stored avatar asset the roster already fetched (`profiles.get_asset`), as a `data:`
     * URL (#718): the editor previews the bot's real photo instead of the drawn face. Null when
     * the host holds no asset or it has not loaded yet; a bot whose look is a drawn face ignores it.
     */
    val photoDataUrl: String? = null,
) {
    companion object {
        /**
         * A bot as the roster drew it (`BotSummary`, itself from `profiles.list` or `/api/profiles`).
         * The look and its revision travel with it so a title save is written at the revision the
         * user actually saw; a row without a name cannot seed an editor and yields null.
         */
        fun from(row: ProfileSummary, photoDataUrl: String? = null): BotProfileSeed? {
            val name = row.name?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val identity = BotIdentity.resolve(
                name = name,
                botTitle = row.botTitle,
                displayName = row.displayName,
                description = row.description,
                uiMeta = row.uiMeta,
            )
            return BotProfileSeed(
                name = name,
                title = identity.title,
                uiMeta = row.uiMeta,
                lookRevision = BotIdentity.lookRevision(row.uiMetaRevisions),
                photoDataUrl = photoDataUrl,
            )
        }
    }
}

/**
 * One bot's persona editor: loads it over `profiles.describe`, lets the user edit the display
 * name, the appearance (shape, colour, expression, reset), the description, the instructions and
 * the three capability lists, and writes only what changed over `profiles.configure`.
 *
 * iOS `BotProfileEditor` (HermesMobile/Features/Bots/BotProfileEditor.swift) is the reference: a
 * section is saved only when the host reports it under `applied`, and only then does its baseline
 * advance — a refused section stays dirty and visible instead of looking saved.
 *
 * Deliberately out of this state: per-bot model choice. The Model section's row opens
 * `BotModelSheet` (#155), which reads and writes the pair through its own `BotModelGateway`;
 * the avatar photo asset is the remaining slice of #266.
 */
class BotProfileEditorState(
    private val seed: BotProfileSeed,
    private val wire: BotProfileWire,
) {
    /** The sections this slice edits. Each has its own wire key, below. */
    enum class Field {
        /** Desktop's look `title`: a bot's display name lives in `ui_meta`, not in the Profile. */
        Title,
        Description,
        Instructions,

        /** iOS's Appearance card: the look's `shape`/`color`/`expression`/`custom` keys. */
        Appearance,

        /** iOS's Capabilities card: three lists, each written under its own wire key. */
        Skills,
        Toolsets,
        McpServers,

        /**
         * The avatar photo asset (iOS `Field.avatar`): written *after* the look by its own
         * `profiles.set_asset` call, so it is never part of the `profiles.configure` block.
         */
        Avatar,
        ;

        /** The key the host reports this section under in `applied`; avatar has none. */
        val wireKey: String
            get() = when (this) {
                Title, Appearance -> "ui_meta"
                Description -> "description"
                Instructions -> "soul"
                Skills -> "skills"
                Toolsets -> "toolsets"
                McpServers -> "mcp_servers"
                Avatar -> ""
            }

        /** True for the sections written as one `ui_meta` block, under one revision. */
        val isLook: Boolean get() = wireKey == "ui_meta"

        /** True for the three lists the Capabilities card edits. */
        val isCapability: Boolean
            get() = this == Skills || this == Toolsets || this == McpServers

        /** True for the photo asset, which is not part of `profiles.configure`. */
        val isAvatar: Boolean get() = this == Avatar
    }

    /** iOS `AvatarChange`: nothing to write, a new photo, or clear the stored one. */
    private sealed interface PhotoChange {
        data object Unchanged : PhotoChange
        data class Replace(val dataUrl: String) : PhotoChange
        data object Remove : PhotoChange
    }

    /** What one field's last save did (iOS `BotProfileEditor.Outcome`). */
    sealed interface Outcome {
        data object Saved : Outcome

        data class Failed(val message: String) : Outcome
    }

    /** iOS `BotProfileEditor.LoadState`. */
    sealed interface Status {
        data object Idle : Status
        data object Loading : Status
        data object Loaded : Status
        data class Failed(val message: String) : Status
    }

    /** Everything the sheet draws; one immutable value so Compose recomposes on each change. */
    data class Ui(
        val profile: String = "",
        val title: String = "",
        val description: String = "",
        val instructions: String = "",
        /** The look's static face: shape, colour and expression, as the host stores them. */
        val appearance: BotAppearance = BotAppearance.Default,
        /** iOS's Capabilities card: the three grants, as `profiles.describe` reported them. */
        val skills: List<HermesProfileCapability> = emptyList(),
        val toolsets: List<HermesProfileCapability> = emptyList(),
        val mcpServers: List<HermesProfileCapability> = emptyList(),
        /** The host's model for this bot, as `profiles.describe` named it. */
        val model: String? = null,
        /** The provider half of that pair; both are required before the Model row names one. */
        val modelProvider: String? = null,
        /** The chosen or host photo as a `data:image/…` URL; the preview draws it over the mark. */
        val photoDataUrl: String? = null,
        val status: Status = Status.Idle,
        val outcomes: Map<Field, Outcome> = emptyMap(),
        val isSaving: Boolean = false,
        /** True while an edit is unsaved, so Save is enabled and closing warns. */
        val isDirty: Boolean = false,
    )

    private data class Draft(
        val title: String,
        val description: String,
        val instructions: String,
        val appearance: BotAppearance,
        val skills: List<HermesProfileCapability> = emptyList(),
        val toolsets: List<HermesProfileCapability> = emptyList(),
        val mcpServers: List<HermesProfileCapability> = emptyList(),
        /** The photo this draft shows; null when the bot keeps its drawn face. */
        val photoDataUrl: String? = null,
        val photoChange: PhotoChange = PhotoChange.Unchanged,
    ) {
        fun text(field: Field): String = when (field) {
            Field.Title -> title
            Field.Description -> description
            Field.Instructions -> instructions
            // Appearance and the capability lists are values, compared as such below.
            else -> ""
        }

        fun with(field: Field, value: String): Draft = when (field) {
            Field.Title -> copy(title = value)
            Field.Description -> copy(description = value)
            Field.Instructions -> copy(instructions = value)
            else -> this
        }

        /** The list [field] edits; empty for a field that is not a capability list. */
        fun capabilities(field: Field): List<HermesProfileCapability> = when (field) {
            Field.Skills -> skills
            Field.Toolsets -> toolsets
            Field.McpServers -> mcpServers
            else -> emptyList()
        }

        fun withCapabilities(field: Field, values: List<HermesProfileCapability>): Draft = when (field) {
            Field.Skills -> copy(skills = values)
            Field.Toolsets -> copy(toolsets = values)
            Field.McpServers -> copy(mcpServers = values)
            else -> this
        }

        /** The look block this draft writes: iOS `BotProfileAppearance.merging(into:)`. */
        fun lookWrite(look: HermesProfileLook): HermesProfileLook =
            look.withTitle(title).withAppearance(appearance.write())
    }

    /**
     * The look as the roster read it, and the revision it was read at. Desktop's compare-and-swap
     * takes both, so the whole block is rewritten on a title or appearance save and the revision
     * advances to whatever the host reports.
     */
    private var look: HermesProfileLook =
        (HermesProfileLook.from(seed.uiMeta) ?: HermesProfileLook(JsonObject(emptyMap()), 0))
            .copy(revision = seed.lookRevision ?: 0)

    /**
     * The stored photo the editor opens with (#718): only a bot whose look is `imageKind: photo`
     * shows it; a drawn face keeps the mark even if an old asset is still on disk.
     */
    private val storedPhotoDataUrl: String? =
        seed.photoDataUrl?.takeIf { BotAppearance.read(look).imageKind == BotAppearance.PHOTO_KIND }

    /** The appearance the look held when the roster was read; null keys are Desktop's default. */
    private var draft = Draft(
        title = seed.title,
        description = "",
        instructions = "",
        appearance = BotAppearance.read(look),
        photoDataUrl = storedPhotoDataUrl,
    )
    private var saved = draft

    private val _ui = MutableStateFlow(
        Ui(profile = seed.name, title = seed.title, status = Status.Idle),
    )

    val ui: StateFlow<Ui> = _ui

    /**
     * Loads the persona (iOS `load()`): the host's `description` and `soul` replace the blank
     * draft, and the look's own `title` replaces the roster title when it has one. A host that
     * answers another Profile fails the load rather than seeding a draft for the wrong bot.
     */
    suspend fun load() {
        _ui.update { it.copy(status = Status.Loading, outcomes = emptyMap()) }
        when (val reply = wire.call(HermesProfileCalls.describeRequest(seed.name))) {
            is BotProfileReply.Refused -> failLoad(reply.message)
            is BotProfileReply.Answered -> {
                val details = HermesProfileCalls.decodeDetails(reply.result, seed.name)
                if (details == null) {
                    failLoad(WRONG_IDENTITY)
                } else {
                    draft = Draft(
                        title = lookTitle() ?: seed.title,
                        description = details.description,
                        instructions = details.instructions,
                        appearance = BotAppearance.read(look),
                        skills = details.skills,
                        toolsets = details.toolsets,
                        mcpServers = details.mcpServers,
                        photoDataUrl = storedPhotoDataUrl,
                    )
                    saved = draft
                    _ui.update {
                        it.copy(
                            title = draft.title,
                            description = draft.description,
                            instructions = draft.instructions,
                            appearance = draft.appearance,
                            skills = draft.skills,
                            toolsets = draft.toolsets,
                            mcpServers = draft.mcpServers,
                            model = details.modelId,
                            modelProvider = details.modelProvider,
                            photoDataUrl = draft.photoDataUrl,
                            status = Status.Loaded,
                            outcomes = emptyMap(),
                            isDirty = false,
                        )
                    }
                }
            }
        }
    }

    fun setTitle(value: String) = edit(Field.Title, value)

    fun setDescription(value: String) = edit(Field.Description, value)

    fun setInstructions(value: String) = edit(Field.Instructions, value)

    /** iOS `setShape`: the face becomes custom and drawn (`imageKind = "shape"`). */
    fun setShape(shape: BotAvatarShape) = editAppearance { it.withShape(shape) }

    /** iOS `setColor`: paints the stored shape, or the circle when the bot never had one. */
    fun setColor(color: BotAvatarColor) = editAppearance { it.withColor(color) }

    /** iOS `setExpression`: neutral clears the key; only the eyes change. */
    fun setExpression(expression: BotAvatarExpression) = editAppearance { it.withExpression(expression) }

    /** iOS `resetAppearance`: drop every look key this slice owns and return to Desktop's face. */
    fun resetAppearance() = editAppearance { it.reset() }

    /**
     * iOS `selectAvatar(_ data: Data)`: the picked photo becomes the face. The look flips to
     * `custom`/`photo` in the same draft, so a Save writes the look first and the bytes second.
     */
    fun selectAvatar(dataUrl: String) {
        if (_ui.value.status != Status.Loaded || _ui.value.isSaving) return
        if (!HermesProfileCalls.isAvatarDataAdmissible(dataUrl)) return
        draft = draft.copy(
            photoDataUrl = dataUrl,
            photoChange = PhotoChange.Replace(dataUrl),
            appearance = draft.appearance.withPhoto(),
        )
        _ui.update {
            it.copy(
                appearance = draft.appearance,
                photoDataUrl = draft.photoDataUrl,
                outcomes = it.outcomes - Field.Appearance - Field.Avatar,
                isDirty = draft != saved,
            )
        }
    }

    /** iOS `removeAvatar`: the drawn face returns; the asset is cleared on Save. */
    fun removeAvatar() {
        if (_ui.value.status != Status.Loaded || _ui.value.isSaving) return
        draft = draft.copy(
            photoDataUrl = null,
            photoChange = PhotoChange.Remove,
            appearance = draft.appearance.withRemovedPhoto(),
        )
        _ui.update {
            it.copy(
                appearance = draft.appearance,
                photoDataUrl = draft.photoDataUrl,
                outcomes = it.outcomes - Field.Appearance - Field.Avatar,
                isDirty = draft != saved,
            )
        }
    }

    /**
     * Grants or revokes one capability (iOS `setEnabled`). A toolset can never be switched off
     * by this control while it is the last enabled one — iOS guards it on the same condition,
     * because a Profile with no toolsets cannot run anything.
     */
    fun setEnabled(field: Field, id: String, enabled: Boolean) {
        if (_ui.value.status != Status.Loaded || _ui.value.isSaving) return
        if (!field.isCapability) return
        if (field == Field.Toolsets && !enabled && draft.toolsets.count { it.enabled } <= 1) return
        val current = draft.capabilities(field)
        val index = current.indexOfFirst { it.id == id }
        // A toggle for a row the host never reported changes nothing, as iOS's `update` does.
        if (index < 0) return
        if (current[index].enabled == enabled) return
        val updated = current.toMutableList().also { it[index] = it[index].copy(enabled = enabled) }
        draft = draft.withCapabilities(field, updated)
        _ui.update {
            it.copy(
                skills = draft.skills,
                toolsets = draft.toolsets,
                mcpServers = draft.mcpServers,
                outcomes = it.outcomes - field,
                isDirty = draft != saved,
            )
        }
    }

    /** Only a loaded draft is editable: a failed load has nothing trustworthy to write back. */
    private fun edit(field: Field, value: String) {
        if (_ui.value.status != Status.Loaded || _ui.value.isSaving) return
        draft = draft.with(field, value)
        _ui.update {
            it.copy(
                title = draft.title,
                description = draft.description,
                instructions = draft.instructions,
                outcomes = it.outcomes - field,
                isDirty = draft != saved,
            )
        }
    }

    /** The same guard for the appearance keys, which are a value rather than a text field. */
    private fun editAppearance(update: (BotAppearance) -> BotAppearance) {
        if (_ui.value.status != Status.Loaded || _ui.value.isSaving) return
        draft = draft.copy(appearance = update(draft.appearance))
        _ui.update {
            it.copy(
                appearance = draft.appearance,
                outcomes = it.outcomes - Field.Appearance,
                isDirty = draft != saved,
            )
        }
    }

    /** iOS `dirtyFields`: only the sections whose draft differs from what the host last had. */
    fun dirtyFields(): Set<Field> = Field.entries.filter { field ->
        when {
            field == Field.Appearance -> draft.appearance != saved.appearance
            field.isAvatar -> draft.photoChange != PhotoChange.Unchanged
            field.isCapability -> draft.capabilities(field) != saved.capabilities(field)
            else -> draft.text(field) != saved.text(field)
        }
    }.toSet()

    /** iOS `canSave`. */
    fun canSave(): Boolean = _ui.value.status == Status.Loaded &&
        !_ui.value.isSaving &&
        dirtyFields().isNotEmpty()

    /**
     * True once any section of a write was accepted by the host, so a caller can re-read the
     * roster this editor changed (iOS `BotProfileEditor`'s `onSaved` revision).
     */
    fun savedSomething(): Boolean =
        _ui.value.outcomes.values.any { outcome -> outcome is Outcome.Saved }

    /**
     * Writes only the dirty sections (iOS `save(fields:)`). Each section's outcome follows the
     * host's own `applied` flag, and a section's baseline advances only when it was applied.
     */
    suspend fun save() {
        if (!canSave()) return
        val fields = dirtyFields()
        _ui.update { it.copy(isSaving = true, outcomes = it.outcomes - fields) }
        val lookField: Field? = fields.firstOrNull { it.isLook }
        // iOS `save(fields:)`: the avatar is not part of `profiles.configure`; its bytes go in a
        // second `profiles.set_asset` call once the look was applied.
        val configured = fields - Field.Avatar
        val changes = HermesProfileChanges(
            name = seed.name,
            description = draft.description.takeIf { Field.Description in configured },
            soul = draft.instructions.takeIf { Field.Instructions in configured },
            // Title and appearance are one block: whichever of them was edited, the look is sent
            // whole (title included) under the revision it was read at.
            look = draft.lookWrite(look).takeIf { lookField != null },
            // iOS `changes(for:)` writes grants in the host's negative form for skills and its
            // positive form for toolsets/MCP; an all-enabled toolset list is written as `[]`,
            // which is the host's own "no restriction" spelling.
            disabledSkills = draft.skills.filterNot { it.enabled }.map { it.id }
                .takeIf { Field.Skills in configured },
            enabledToolsets = draft.toolsets.filter { it.enabled }.map { it.id }
                .takeIf { Field.Toolsets in configured }
                ?.let { enabled -> if (enabled.size == draft.toolsets.size) emptyList() else enabled },
            enabledMcpServers = draft.mcpServers.filter { it.enabled }.map { it.id }
                .takeIf { Field.McpServers in configured },
        )
        val configuredOutcomes = if (configured.isEmpty()) {
            emptyMap()
        } else {
            when (val reply = wire.call(HermesProfileCalls.configureRequest(changes))) {
                is BotProfileReply.Refused -> return markFailed(fields, reply.message)
                is BotProfileReply.Answered -> applyReply(configured, reply.result)
            }
        }
        if (Field.Avatar in fields) {
            // iOS: the asset is written only when the look block was not refused.
            val appearanceApplied = Field.Appearance !in configured ||
                configuredOutcomes[Field.Appearance] == Outcome.Saved
            saveAvatar(appliedLook = appearanceApplied, configured = configuredOutcomes)
        } else {
            finishSave(configuredOutcomes)
        }
    }

    /**
     * Writes the photo asset (iOS `saveAvatar(_:owner:)`): a replace carries the `data:` URL, a
     * clear carries `{clear: true}`. Only `{ok: true, asset: "avatar"}` moves the look and the
     * cached face; anything else leaves both untouched and marks the section failed.
     */
    private suspend fun saveAvatar(appliedLook: Boolean, configured: Map<Field, Outcome>) {
        val change = draft.photoChange
        if (change == PhotoChange.Unchanged) return finishSave(configured)
        // iOS: the asset is written only when the appearance block was also accepted.
        if (!appliedLook) {
            return finishSave(configured + (Field.Avatar to Outcome.Failed(NEEDS_ATTENTION)))
        }
        val request = when (change) {
            is PhotoChange.Replace -> HermesProfileCalls.setAvatarRequest(seed.name, change.dataUrl)
            PhotoChange.Remove -> HermesProfileCalls.clearAvatarRequest(seed.name)
            PhotoChange.Unchanged -> return finishSave(configured)
        }
        val outcome = when (val reply = wire.call(request)) {
            is BotProfileReply.Refused -> Outcome.Failed(reply.message)
            is BotProfileReply.Answered -> {
                val result = HermesProfileCalls.decodeAssetSet(reply.result)
                if (result?.isAvatar == true) {
                    saved = saved.copy(photoDataUrl = draft.photoDataUrl, photoChange = PhotoChange.Unchanged)
                    draft = draft.copy(photoChange = PhotoChange.Unchanged)
                    Outcome.Saved
                } else {
                    Outcome.Failed(FAILED)
                }
            }
        }
        finishSave(configured + (Field.Avatar to outcome))
    }

    /** Publishes the section outcomes and the settled draft as the sheet's state. */
    private fun finishSave(outcomes: Map<Field, Outcome>) {
        _ui.update {
            it.copy(
                title = draft.title,
                description = draft.description,
                instructions = draft.instructions,
                appearance = draft.appearance,
                photoDataUrl = draft.photoDataUrl,
                skills = draft.skills,
                toolsets = draft.toolsets,
                mcpServers = draft.mcpServers,
                outcomes = it.outcomes + outcomes,
                isSaving = false,
                isDirty = dirtyFields().isNotEmpty(),
            )
        }
    }

    /**
     * The editor is closing mid-save: iOS `suspend()` keeps every draft and makes the uncertainty
     * visible instead of retrying a write whose outcome the host never confirmed.
     */
    fun close() {
        if (!_ui.value.isSaving) return
        val uncertain = dirtyFields()
            .filter { field -> _ui.value.outcomes[field] !is Outcome.Failed }
            .associateWith { Outcome.Failed(UNCERTAIN) }
        _ui.update { it.copy(isSaving = false, outcomes = it.outcomes + uncertain) }
    }

    private fun applyReply(fields: Set<Field>, result: JsonElement?): Map<Field, Outcome> {
        val applied = HermesProfileCalls.decodeApplied(result)
        val outcomes = fields.associateWith { field ->
            when {
                applied.applied(field.wireKey) -> Outcome.Saved
                // Another writer moved the look past the revision this save sent.
                field.isLook && applied.lookConflict -> Outcome.Failed(CONFLICT)
                else -> Outcome.Failed(FAILED)
            }
        }
        val savedFields = outcomes.filterValues { it == Outcome.Saved }.keys
        savedFields.forEach(::advance)
        // One block was written: keep the local copy of it in step with what the host took.
        if (savedFields.any { it.isLook }) look = draft.lookWrite(look)
        applied.lookRevision?.let { revision -> look = look.copy(revision = revision) }
        return outcomes
    }

    /**
     * Takes an applied section as the new baseline, trimmed as iOS trims it: title and
     * description lose their surrounding whitespace, instructions are kept verbatim, and the
     * appearance keys are stored exactly as they were chosen.
     */
    private fun advance(field: Field) {
        when {
            field == Field.Appearance -> saved = saved.copy(appearance = draft.appearance)
            field.isCapability -> saved = saved.withCapabilities(field, draft.capabilities(field))
            else -> {
                // Title and description trim on save; instructions are kept verbatim.
                val value = if (field == Field.Instructions) draft.text(field) else draft.text(field).trim()
                draft = draft.with(field, value)
                saved = saved.with(field, value)
            }
        }
    }

    private fun markFailed(fields: Set<Field>, message: String) {
        _ui.update { state ->
            state.copy(
                outcomes = state.outcomes + fields.associateWith { Outcome.Failed(message) },
                isSaving = false,
            )
        }
    }

    private fun failLoad(message: String) {
        _ui.update { it.copy(status = Status.Failed(message), isSaving = false) }
    }

    /** The look's own `title`, or null when Desktop never stored one. */
    private fun lookTitle(): String? =
        (look.fields["title"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    private companion object {
        const val WRONG_IDENTITY = "This bot answered with a different Profile."
        const val FAILED = "Failed"

        /** iOS's `Needs Attention` on the avatar when the look half of the write was refused. */
        const val NEEDS_ATTENTION = "Needs Attention"
        const val CONFLICT = "Another device changed this bot's look. Reopen the editor to see it."
        const val UNCERTAIN = "Outcome Uncertain"
    }
}
