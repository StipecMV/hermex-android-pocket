package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.core.model.AgentCommand
import com.uzairansar.hermex.core.model.ModelSummary
import com.uzairansar.hermex.core.model.ProfilesResponse
import com.uzairansar.hermex.core.model.SkillSummary
import com.uzairansar.hermex.core.model.WorkspaceRoot
import com.uzairansar.hermex.core.model.WorkspacesResponse
import com.uzairansar.hermex.core.network.HermesJson
import com.uzairansar.hermex.data.preferences.ModelFavoriteKey
import com.uzairansar.hermex.data.repository.HermesProjectTree
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesServerFrame
import com.uzairansar.hermex.transport.HermesSessionWrites
import com.uzairansar.hermex.transport.HermesTransportState
import com.uzairansar.hermex.ui.bots.BotSlashCatalog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * One model's capability flags from `model.options`
 * (`providers[].capabilities[modelId]`, iOS `HermesModelCatalog.capabilities`).
 * Null means the host said nothing about that flag, which iOS reads as allowed
 * (`capabilities[key]["fast"].flag != false`); false is the only value that hides the control.
 */
data class ModelCapabilities(
    val fast: Boolean? = null,
    val reasoning: Boolean? = null,
)

/**
 * The chat composer's host data: the Profile roster, workspace folders, slash commands and model
 * catalog a Hermes host answers over `/api/ws` (iOS `HermesChatSettings` / `HermesSlashCommands` /
 * `BotChatControls`). Every field may be empty: a failed or unsupported call degrades silently and
 * never stops the chat from attaching or showing its transcript.
 */
data class HermesComposerSnapshot(
    val profiles: ProfilesResponse? = null,
    val workspaces: WorkspacesResponse? = null,
    val commands: List<AgentCommand> = emptyList(),
    val models: List<ModelSummary> = emptyList(),
    val skills: List<SkillSummary> = emptyList(),
    /**
     * `model.options`' top-level `model`/`provider` pair: the Profile's own model a new chat
     * starts on (#552, iOS `HermesModelCatalog.defaultModel`). Null when the host named none.
     */
    val defaultModel: ModelSummary? = null,
    /**
     * Each catalog model's capability flags, keyed like the composer's favorite keys
     * (`ModelFavoriteKey(modelId, providerId)`, iOS `HermesModelCatalog.capabilities`). Empty
     * for a host that names none or does not answer `model.options`.
     */
    val capabilities: Map<ModelFavoriteKey, ModelCapabilities> = emptyMap(),
    /**
     * `model.options` provider slugs the Profile defines itself (`is_user_defined: true`) — the
     * OmniRoute combos and other custom providers (#669). The composer's Saved Custom group lists
     * only these; empty for a host that names no user-defined provider.
     */
    val customProviders: Set<String> = emptySet(),
)

/**
 * The composer's host reads on a Hermes dashboard. Null/empty answers are allowed; only
 * cancellation escapes.
 */
interface HermesChatConfigWire {
    suspend fun read(profileHint: String?, sessionId: String): HermesComposerSnapshot
}

/**
 * [HermesChatConfigWire] over the host's `/api/ws` gateway: one fresh socket per config load,
 * then `profiles.list`, `projects.tree`, `commands.catalog` and `model.options` — the reads iOS
 * makes on its chat socket (`HermesChatSettings.swift:148`, `HermesChatTurnCoordinator.swift:587`,
 * `HermesSlashCommands.swift:259`, `BotChatControls.swift:128`).
 *
 * Each call is best-effort: a refusal, a timeout or a method this host does not have leaves that
 * piece empty while the rest of the snapshot still lands. A socket that never becomes ready
 * returns an empty snapshot rather than an error.
 */
class HermesSocketChatConfig(
    private val openTransport: () -> ChatHostTransport,
    private val timeoutMillis: Long = READ_TIMEOUT_MILLIS,
    private val callTimeoutMillis: Long = CALL_TIMEOUT_MILLIS,
    /** `model.options` is the heavy call (every provider, the whole OmniRoute catalog): #675. */
    private val modelOptionsTimeoutMillis: Long = MODEL_OPTIONS_TIMEOUT_MILLIS,
) : HermesChatConfigWire {

    override suspend fun read(profileHint: String?, sessionId: String): HermesComposerSnapshot =
        withTimeoutOrNull(timeoutMillis) {
            val transport = openTransport()
            try {
                val ready = CompletableDeferred<Boolean>()
                transport.open(
                    object : ChatHostTransport.Listener {
                        override fun onState(state: HermesTransportState) {
                            if (state is HermesTransportState.Ready) ready.complete(true)
                        }

                        override fun onFrame(frame: HermesServerFrame) = Unit

                        override fun onFailure(message: String) {
                            ready.complete(false)
                        }
                    },
                )
                val isReady = transport.state is HermesTransportState.Ready || ready.await()
                if (!isReady) return@withTimeoutOrNull HermesComposerSnapshot()

                val profilesReply = call(
                    transport,
                    HermesMethod.ProfilesList,
                    buildJsonObject { put("include_sessions", false) },
                ) as? JsonObject
                val profiles = profilesReply?.let(::parseProfiles)
                val profile = profileHint?.trim()?.takeIf { it.isNotEmpty() }
                    ?: profiles?.active?.takeIf { it.isNotBlank() }
                    ?: profiles?.profiles?.firstOrNull { it.isActive == true }?.name
                    ?: profiles?.profiles?.firstOrNull { it.isDefault == true }?.name
                    ?: profiles?.profiles?.firstOrNull()?.name
                    ?: HermesSessionWrites.DEFAULT_PROFILE

                val projectsReply = call(
                    transport,
                    HermesMethod.ProjectsTree,
                    buildJsonObject { put("profile", profile) },
                ) as? JsonObject
                val workspaces = projectsReply?.let(::parseWorkspaces)

                val commandsReply = if (sessionId.isNotBlank()) {
                    call(
                        transport,
                        HermesMethod.CommandsCatalog,
                        buildJsonObject { put("session_id", sessionId) },
                    ) as? JsonObject
                } else {
                    null
                }
                val commands = commandsReply?.let(::parseCommands).orEmpty()
                // `commands.catalog` also carries the host's skills (`skills` keys, `pairs`
                // descriptions, `canon`/`commands` shadowing); iOS `BotSlashCatalog.skills`
                // turns them into `/slug` suggestions for the composer and bot chats.
                val skills = commandsReply?.let { reply ->
                    BotSlashCatalog.skills(reply).map { skill ->
                        SkillSummary(
                            name = skill.name,
                            description = skill.description,
                            category = skill.category,
                        )
                    }
                }.orEmpty()

                val modelsReply = if (sessionId.isNotBlank()) {
                    // #675: `model.options` builds every provider's catalog (11 providers, 3313
                    // OmniRoute rows — ~2.5 s on this host): the short per-call timeout cut it
                    // off on a busy host and left the picker with an empty catalog (Favorites
                    // only, all "Not available"), so it gets its own, longer bound.
                    call(
                        transport,
                        HermesMethod.ModelOptions,
                        buildJsonObject {
                            put("session_id", sessionId)
                            put("profile", profile)
                        },
                        timeoutMillis = modelOptionsTimeoutMillis,
                    ) as? JsonObject
                } else {
                    null
                }
                val catalog = modelsReply?.let(::parseCatalog)
                val models = catalog?.models.orEmpty()
                val capabilities = catalog?.capabilities.orEmpty()
                val defaultModel = modelsReply?.let(::parseDefaultModel)

                HermesComposerSnapshot(
                    profiles = profiles,
                    workspaces = workspaces,
                    commands = commands,
                    models = models,
                    skills = skills,
                    defaultModel = defaultModel,
                    capabilities = capabilities,
                    customProviders = catalog?.customProviders.orEmpty(),
                )
            } finally {
                transport.close(CLOSE_REASON)
            }
        } ?: HermesComposerSnapshot()

    /** One call on the socket this read owns; null for a refusal, no answer, or nothing sent. */
    private suspend fun call(
        transport: ChatHostTransport,
        method: String,
        params: JsonObject,
        timeoutMillis: Long = callTimeoutMillis,
    ): JsonElement? = withTimeoutOrNull(timeoutMillis) {
        val pending = CompletableDeferred<JsonElement?>()
        val sent = transport.send(method, params) { frame ->
            when (frame) {
                is HermesServerFrame.Response -> pending.complete(frame.result)
                is HermesServerFrame.Failure -> pending.complete(null)
                is HermesServerFrame.Event -> Unit
                is HermesServerFrame.ServerRequest -> Unit
            }
        }
        if (sent == null) {
            pending.complete(null)
            return@withTimeoutOrNull null
        }
        pending.await()
    }

    /**
     * `profiles.list` on hermes-agent 1.0.6 names no active Profile at all (its rows carry
     * `name`/`is_default`/`model`/`provider`, not `is_active`). An `is_default` row is the
     * default Profile, not necessarily the active one: never promote it here (#552). The
     * caller resolves the host's active Profile from `/api/profiles/active` instead
     * (iOS `HermesProfilePreference.starting` -> `wire.currentProfile()`).
     */
    private fun parseProfiles(reply: JsonObject): ProfilesResponse? {
        val decoded = runCatching {
            HermesJson.decodeFromString<ProfilesResponse>(reply.toString())
        }.getOrNull() ?: return null
        val rows = decoded.profiles.orEmpty()
        val active = decoded.active?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
            ?: rows.firstOrNull { it.isActive == true }?.name?.takeIf { it.isNotBlank() }
        return if (decoded.active == active) decoded else decoded.copy(active = active)
    }

    /** `model.options`' top-level `model`/`provider`: the Profile's own default model. */
    private fun parseDefaultModel(reply: JsonObject): ModelSummary? {
        val model = reply.text("model") ?: return null
        return ModelSummary(id = model, name = model, label = model, provider = reply.text("provider"))
    }

    private fun parseWorkspaces(reply: JsonObject): WorkspacesResponse {
        val roots = HermesProjectTree.fromReply(reply).projects
            .mapNotNull { project ->
                val folder = project.hermes?.folder?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                WorkspaceRoot(path = folder, name = project.name, exists = true)
            }
            .distinctBy { it.path }
        return WorkspacesResponse(workspaces = roots, last = roots.firstOrNull()?.path)
    }

    private fun parseCommands(reply: JsonObject): List<AgentCommand> {
        val pairs = reply["pairs"] as? JsonArray ?: return emptyList()
        val seen = mutableSetOf<String>()
        return pairs.mapNotNull { row ->
            val cells = row as? JsonArray ?: return@mapNotNull null
            val rawName = (cells.firstOrNull() as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val name = rawName.removePrefix("/").trim()
            if (name.isEmpty() || !seen.add(name.lowercase())) return@mapNotNull null
            val description = (cells.drop(1).firstOrNull() as? JsonPrimitive)?.contentOrNull?.trim()
            AgentCommand(name = name, description = description?.takeIf { it.isNotEmpty() })
        }
    }

    private data class ModelCatalog(
        val models: List<ModelSummary>,
        val capabilities: Map<ModelFavoriteKey, ModelCapabilities>,
        val customProviders: Set<String>,
    )

    /**
     * `model.options`' catalog and each model's `capabilities` (iOS `HermesModelCatalog.init`):
     * one row per authenticated provider, each listed model keyed as `ModelFavoriteKey(id, slug)`
     * with the provider row's `capabilities[id]` flags. Missing, non-boolean or malformed
     * capability entries leave the flag null (allowed), so an older host never hides a control.
     */
    private fun parseCatalog(reply: JsonObject): ModelCatalog {
        val providers = reply["providers"] as? JsonArray ?: return ModelCatalog(emptyList(), emptyMap(), emptySet())
        val seen = mutableSetOf<String>()
        val models = mutableListOf<ModelSummary>()
        val capabilities = linkedMapOf<ModelFavoriteKey, ModelCapabilities>()
        val customProviders = linkedSetOf<String>()
        for (element in providers) {
            val row = element as? JsonObject ?: continue
            val slug = row.text("slug") ?: continue
            if (row["is_user_defined"]?.let { (it as? JsonPrimitive)?.booleanOrNull } == true) {
                customProviders += slug
            }
            if (row["authenticated"]?.let { (it as? JsonPrimitive)?.booleanOrNull } == false) continue
            val unavailable = (row["unavailable_models"] as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                .toSet()
            val values = row["models"] as? JsonArray ?: continue
            val rowCapabilities = row["capabilities"] as? JsonObject
            for (value in values) {
                val id = when (value) {
                    is JsonPrimitive -> value.contentOrNull?.trim()
                    is JsonObject -> value.text("id") ?: value.text("name")
                    else -> null
                }?.takeIf { it.isNotEmpty() && it !in unavailable } ?: continue
                if (!seen.add("$slug\u001f$id")) continue
                models += ModelSummary(id = id, name = id, label = id, provider = slug)
                rowCapabilities?.get(id)?.let { raw ->
                    capabilities[ModelFavoriteKey(modelId = id, providerId = slug)] = parseCapabilities(raw)
                }
            }
        }
        return ModelCatalog(models, capabilities, customProviders)
    }

    /** One `capabilities[modelId]` object, read tolerantly (iOS `BotJSON.flag`). */
    private fun parseCapabilities(raw: JsonElement): ModelCapabilities {
        val row = raw as? JsonObject ?: return ModelCapabilities()
        return ModelCapabilities(
            fast = row.flag("fast"),
            reasoning = row.flag("reasoning"),
        )
    }

    /**
     * A capability flag: a bare JSON boolean, or an object carrying it under `flag`/`enabled`/
     * `supported` (a newer host's shape). Anything else is null: the host did not say.
     */
    private fun JsonObject.flag(key: String): Boolean? = when (val value = get(key)) {
        is JsonPrimitive -> value.booleanOrNull
        is JsonObject -> listOf("flag", "enabled", "supported", "value")
            .firstNotNullOfOrNull { nested -> (value[nested] as? JsonPrimitive)?.booleanOrNull }
        else -> null
    }

    private fun JsonObject.text(key: String): String? =
        (get(key) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it != "null" }

    private companion object {
        const val CLOSE_REASON = "chat config read finished"
        const val READ_TIMEOUT_MILLIS = 30_000L
        const val CALL_TIMEOUT_MILLIS = 3_000L

        /** `model.options` builds the whole provider catalog; the light calls keep 3 s. */
        const val MODEL_OPTIONS_TIMEOUT_MILLIS = 15_000L
    }
}
