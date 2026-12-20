package com.uzairansar.hermex.data.repository

import com.uzairansar.hermex.core.model.*
import com.uzairansar.hermex.core.network.ApiError
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.HermesJson
import com.uzairansar.hermex.core.network.HermesUpdateClient
import com.uzairansar.hermex.core.network.HermesUpdateHost
import com.uzairansar.hermex.data.settings.HermesHostRpc
import com.uzairansar.hermex.providerlimits.ProviderLimitsClient
import com.uzairansar.hermex.transport.HermesMethod
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

class PanelsRepository(
    private val client: HermesApiClient,
    private val hostRpc: HermesHostRpc? = null,
) : ProviderLimitsClient {
    /** True for a Hermes dashboard, false for hermes-webui; the Panels branches read it. */
    val isHermesHost: Boolean get() = client.isHermesDashboard

    @Volatile
    private var activeProfileResolved: Boolean = false
    @Volatile
    private var activeProfileValue: String? = null

    suspend fun crons(): List<CronJob> =
        if (isHermesHost) {
            hermesCronJobsFromJson(client.hermesCronJobsJson())
        } else {
            val response = client.crons()
            response.crons ?: response.jobs.orEmpty()
        }

    suspend fun createCron(request: CronCreateRequest): CronMutationResponse =
        if (isHermesHost) {
            val profile = request.profile?.trim()?.takeIf { it.isNotEmpty() } ?: hermesActiveProfile()
            hermesCronMutationResponse(client.hermesCreateCronJson(request, profile))
        } else {
            client.createCron(request)
        }

    suspend fun updateCron(request: CronUpdateRequest): CronMutationResponse =
        if (isHermesHost) {
            val profile = request.profile?.trim()?.takeIf { it.isNotEmpty() } ?: hermesActiveProfile()
            hermesCronMutationResponse(client.hermesUpdateCronJson(request, profile))
        } else {
            client.updateCron(request)
        }

    suspend fun runCron(jobId: String): CronMutationResponse =
        if (isHermesHost) hermesCronMutationResponse(client.hermesRunCronJson(jobId, null))
        else client.runCron(jobId)

    suspend fun pauseCron(jobId: String, reason: String? = null): CronMutationResponse =
        if (isHermesHost) hermesCronMutationResponse(client.hermesPauseCronJson(jobId, null))
        else client.pauseCron(jobId, reason)

    suspend fun resumeCron(jobId: String): CronMutationResponse =
        if (isHermesHost) hermesCronMutationResponse(client.hermesResumeCronJson(jobId, null))
        else client.resumeCron(jobId)

    suspend fun cancelCron(jobId: String): CronCancelResponse =
        if (isHermesHost) decodeHermes<CronCancelResponse>(client.hermesCancelCronJson(jobId, null))
        else client.cancelCron(jobId)

    suspend fun deleteCron(jobId: String): CronMutationResponse =
        if (isHermesHost) hermesCronMutationResponse(client.hermesDeleteCronJson(jobId, null))
        else client.deleteCron(jobId)

    /**
     * Hermes has no `/api/crons/status`; its job rows carry `latest_execution` / `live_execution`
     * and the ViewModel derives running state from those. Keep the webui endpoint untouched.
     */
    suspend fun cronStatus(): CronStatusResponse =
        if (isHermesHost) CronStatusResponse(runningJobs = emptyMap())
        else client.cronStatus()

    suspend fun cronOutput(jobId: String): CronOutputResponse =
        if (isHermesHost) CronOutputResponse(jobId = jobId, outputs = emptyList())
        else client.cronOutput(jobId)

    suspend fun cronHistory(jobId: String, offset: Int? = null, limit: Int? = 50): CronHistoryResponse =
        if (isHermesHost) {
            hermesCronHistoryFromJson(
                jobId = jobId,
                element = client.hermesCronHistoryJson(jobId, hermesActiveProfile(), offset, limit),
                offset = offset,
            )
        } else {
            client.cronHistory(jobId, offset, limit)
        }

    suspend fun cronRunDetail(jobId: String, filename: String): CronRunDetailResponse =
        if (isHermesHost) CronRunDetailResponse(jobId = jobId, filename = filename)
        else client.cronRunDetail(jobId, filename)

    suspend fun cronDeliveryOptions(): CronDeliveryOptionsResponse =
        if (isHermesHost) {
            hermesCronDeliveryOptionsFromJson(client.hermesCronDeliveryTargetsJson(hermesActiveProfile()))
        } else {
            client.cronDeliveryOptions()
        }

    suspend fun insights(days: Int = 30): InsightsResponse =
        if (isHermesHost) hermesInsights(days) else client.insights(days)

    private suspend fun hermesInsights(days: Int): InsightsResponse {
        val profile = hermesActiveProfile()
        val usage = client.hermesAnalyticsUsageJson(days, profile)
        val models = client.hermesAnalyticsModelsJson(days, profile)
        val counts = hostRpc?.let { rpc ->
            rpc.call(
                HermesMethod.InsightsGet,
                buildJsonObject {
                    put("days", days)
                    profile?.let { put("profile", it) }
                },
            )
        }
        return hermesInsightsFromJson(usage, models, counts, days)
    }

    /** One provider's quota (#415/#433, iOS `APIClient.providerQuota`). */
    override suspend fun providerQuota(provider: String, refresh: Boolean): ProviderQuotaResponse =
        client.providerQuota(provider, refresh)
    /** The host's active Profile, the Limits widget snapshot's scope (iOS passes it from the screen). */
    override suspend fun activeProfile(): String? =
        if (isHermesHost) {
            hermesActiveProfile()
        } else {
            client.profiles().active?.trim()?.takeIf { it.isNotEmpty() }
        }
    suspend fun sessions(): List<SessionSummary> = client.sessions(includeArchived = true).sessions.orEmpty()

    suspend fun skills(): List<SkillSummary> =
        if (isHermesHost) {
            hermesSkillsFromJson(client.hermesSkillsJson(hermesActiveProfile()))
        } else {
            client.skills().skills.orEmpty()
        }

    suspend fun skillContent(name: String, file: String? = null): SkillContentResponse =
        if (isHermesHost) {
            decodeHermes(client.hermesSkillContentJson(name, file, hermesActiveProfile()))
        } else {
            client.skillContent(name, file)
        }

    suspend fun toggleSkill(name: String, enabled: Boolean): ToggleSkillResponse =
        if (isHermesHost) {
            decodeHermes(client.hermesToggleSkillJson(name, enabled, hermesActiveProfile()))
        } else {
            client.toggleSkill(name, enabled)
        }

    suspend fun memory(): MemoryResponse =
        if (isHermesHost) hermesMemory() else client.memory()

    suspend fun writeMemory(section: String, content: String): MemoryWriteResponse =
        if (isHermesHost) hermesWriteMemory(section, content) else client.writeMemory(section, content)

    suspend fun settings(): SettingsResponse =
        if (isHermesHost) hermesSettingsFromConfig(client.hermesConfigJson(hermesActiveProfile()))
        else client.settings()
    suspend fun updateSettings(showCliSessions: Boolean): SettingsResponse = client.updateSettings(showCliSessions)
    suspend fun updateClaudeCodeSessionVisibility(enabled: Boolean): SettingsResponse =
        client.updateClaudeCodeSessionVisibility(enabled)
    suspend fun updatesCheck(): UpdatesCheckResponse =
        if (isHermesHost) UpdatesCheckResponse() else client.updatesCheck()
    suspend fun updatesCheckForced(): UpdatesCheckResponse =
        if (isHermesHost) hermesUpdateCheckResponse(updateHost().check(force = true))
        else client.updatesCheckForced()
    suspend fun applyUpdate(target: String = "webui"): UpdatesApplyResponse =
        if (isHermesHost) hermesApplyUpdate() else client.applyUpdate(target)
    /** The host update flow (#211), on this connection's sign-in (iOS `HermesUpdateClient`). */
    fun updateHost(): HermesUpdateHost = HermesUpdateClient(client)
    suspend fun models(): ModelCatalogResponse =
        if (isHermesHost) hermesModelOptionsCatalog(hermesModelOptionsJson())
        else client.models()
    override suspend fun providers(): ProvidersResponse =
        if (isHermesHost) hermesModelOptionsProvidersResponse(hermesModelOptionsJson())
        else client.providers()
    suspend fun modelsLive(): ModelsLiveResponse =
        if (isHermesHost) {
            val catalog = models()
            ModelsLiveResponse(models = catalog.models, count = catalog.models?.size)
        } else {
            client.modelsLive()
        }

    /** One-shot `model.options` on the host gateway, scoped to the active Profile (#533). */
    private suspend fun hermesModelOptionsJson(): JsonObject {
        val rpc = hostRpc
            ?: throw ApiError.InvalidResponse("The Hermes host socket is not available.")
        return rpc.call(
            HermesMethod.ModelOptions,
            buildJsonObject {
                hermesActiveProfile()?.let { put("profile", it) }
            },
        )
    }

    /** Starts the host update through `POST /api/hermes/update` instead of webui's route. */
    private suspend fun hermesApplyUpdate(): UpdatesApplyResponse {
        val reply = updateHost().start()
        return when (reply) {
            is com.uzairansar.hermex.core.model.HermesUpdateStart.Started ->
                UpdatesApplyResponse(ok = true, target = "hermes")
            is com.uzairansar.hermex.core.model.HermesUpdateStart.Refused ->
                UpdatesApplyResponse(
                    ok = false,
                    target = "hermes",
                    message = reply.message ?: reply.hostCommand,
                )
        }
    }
    suspend fun saveDefaultModel(model: String, provider: String? = null): DefaultModelResponse = client.defaultModel(model, provider)
    suspend fun profiles(): ProfilesResponse = client.profiles()
    suspend fun switchProfile(profile: String): ProfileSwitchResponse = client.switchProfile(profile)
    suspend fun createProfile(
        name: String,
        cloneConfig: Boolean = false,
        defaultModel: String? = null,
        modelProvider: String? = null,
        baseUrl: String? = null,
        apiKey: String? = null,
    ): ProfileCreateResponse = client.createProfile(name, cloneConfig, defaultModel, modelProvider, baseUrl, apiKey)
    suspend fun deleteProfile(name: String): ProfileDeleteResponse = client.deleteProfile(name)
    suspend fun reasoning(model: String? = null, provider: String? = null): ReasoningResponse = client.reasoning(model, provider)

    /** The signed-in `/api/status` body, for the Profiles-serving read (#375, iOS `HermesProfileServing`). */
    suspend fun signedInStatus(): kotlinx.serialization.json.JsonObject? = client.signedInStatus()

    /**
     * The Profile the dashboard is scoped to (`GET /api/profiles/active` -> `current`), cached for
     * this repository's lifetime. `custom` (a HERMES_HOME outside the profiles tree) is omitted so
     * optional `profile=` queries fall back to the host's own scope.
     */
    private suspend fun hermesActiveProfile(): String? {
        if (activeProfileResolved) return activeProfileValue
        val resolved = runCatching { client.hermesActiveProfileName() }
            .getOrNull()
            ?.trim()
            ?.takeIf { it.isNotEmpty() && it != "custom" }
        activeProfileValue = resolved
        activeProfileResolved = true
        return resolved
    }

    private suspend fun hermesMemoryProfile(): HermesProfileRef? {
        val active = hermesActiveProfile()
        val response = client.profiles()
        val rows = response.profiles.orEmpty()
        val chosen = rows.firstOrNull { it.name?.trim() == active }
            ?: rows.firstOrNull { it.isDefault == true }
            ?: rows.firstOrNull()
        val name = chosen?.name?.trim()?.takeIf { it.isNotEmpty() } ?: active
        val path = chosen?.path?.trim()?.takeIf { it.isNotEmpty() }
        return name?.let { HermesProfileRef(name, path) }
    }

    /**
     * Hermes' `/api/memory` only reports provider status; the notes live in the Profile's
     * memories/MEMORY.md, memories/USER.md and SOUL.md (iOS `HermesMemoryClient.memory`).
     */
    private suspend fun hermesMemory(): MemoryResponse {
        val ref = hermesMemoryProfile()
        val config = hermesMemoryConfig(
            runCatching { client.hermesConfigJson(ref?.name) }.getOrNull(),
        )
        val soul = ref?.name?.let { client.hermesProfileSoulContent(it) }.orEmpty()
        val folder = ref?.path?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() }?.let { "$it/memories" }
        val notes = if (config.memoryEnabled && folder != null) {
            client.hermesReadFile("$folder/MEMORY.md").orEmpty()
        } else {
            ""
        }
        val user = if (config.userProfileEnabled && folder != null) {
            client.hermesReadFile("$folder/USER.md").orEmpty()
        } else {
            ""
        }
        return MemoryResponse(
            memory = JsonPrimitive(notes),
            user = user,
            soul = soul,
        )
    }

    private suspend fun hermesWriteMemory(section: String, content: String): MemoryWriteResponse {
        val ref = hermesMemoryProfile()
        when (section) {
            "soul" -> {
                val name = ref?.name
                    ?: throw ApiError.InvalidResponse("No Hermes Profile is available to save the soul.")
                client.hermesSetProfileSoul(name, content)
            }
            else -> {
                val folder = ref?.path?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() }?.let { "$it/memories" }
                    ?: throw ApiError.InvalidResponse("No Hermes Profile path is available to save memory.")
                val filename = if (section == "user") "USER.md" else "MEMORY.md"
                client.hermesWriteFile("$folder/$filename", content)
            }
        }
        return MemoryWriteResponse(ok = true, section = section)
    }

    private inline fun <reified T> decodeHermes(element: JsonElement): T =
        try {
            HermesJson.decodeFromString<T>(element.toString())
        } catch (error: Throwable) {
            throw ApiError.Decoding(error)
        }
}

private data class HermesMemoryConfig(
    val memoryEnabled: Boolean = true,
    val userProfileEnabled: Boolean = true,
    val memoryLimit: Int = 2200,
    val userLimit: Int = 1375,
)

private fun hermesMemoryConfig(root: JsonObject?): HermesMemoryConfig {
    val section = root?.get("memory") as? JsonObject ?: return HermesMemoryConfig()
    return HermesMemoryConfig(
        memoryEnabled = section.hermesFlag("memory_enabled", default = true),
        userProfileEnabled = section.hermesFlag("user_profile_enabled", default = true),
        memoryLimit = section["memory_char_limit"].hermesIntOrNull() ?: 2200,
        userLimit = section["user_char_limit"].hermesIntOrNull() ?: 1375,
    )
}

private fun JsonObject.hermesFlag(key: String, default: Boolean): Boolean {
    val element = this[key] ?: return default
    val primitive = element as? JsonPrimitive ?: return default
    primitive.booleanOrNull?.let { return it }
    primitive.doubleOrNull?.let { return it != 0.0 }
    return when (primitive.contentOrNull?.trim()?.lowercase()) {
        "1", "true", "yes", "on" -> true
        "0", "false", "no", "off" -> false
        else -> default
    }
}

private fun JsonElement?.hermesIntOrNull(): Int? {
    val primitive = this as? JsonPrimitive ?: return null
    return primitive.intOrNull
        ?: primitive.doubleOrNull?.toInt()
        ?: primitive.contentOrNull?.trim()?.toDoubleOrNull()?.toInt()
}
