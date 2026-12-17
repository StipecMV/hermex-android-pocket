package com.uzairansar.hermex.data.repository

import com.uzairansar.hermex.core.model.*
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.HermesUpdateClient
import com.uzairansar.hermex.core.network.HermesUpdateHost
import com.uzairansar.hermex.providerlimits.ProviderLimitsClient

class PanelsRepository(private val client: HermesApiClient) : ProviderLimitsClient {
    suspend fun crons(): List<CronJob> {
        val response = client.crons()
        return response.crons ?: response.jobs.orEmpty()
    }
    suspend fun createCron(request: CronCreateRequest): CronMutationResponse = client.createCron(request)
    suspend fun updateCron(request: CronUpdateRequest): CronMutationResponse = client.updateCron(request)
    suspend fun runCron(jobId: String): CronMutationResponse = client.runCron(jobId)
    suspend fun pauseCron(jobId: String, reason: String? = null): CronMutationResponse = client.pauseCron(jobId, reason)
    suspend fun resumeCron(jobId: String): CronMutationResponse = client.resumeCron(jobId)
    suspend fun cancelCron(jobId: String): CronCancelResponse = client.cancelCron(jobId)
    suspend fun deleteCron(jobId: String): CronMutationResponse = client.deleteCron(jobId)
    suspend fun cronStatus(): CronStatusResponse = client.cronStatus()
    suspend fun cronOutput(jobId: String): CronOutputResponse = client.cronOutput(jobId)
    suspend fun cronHistory(jobId: String, offset: Int? = null, limit: Int? = 50): CronHistoryResponse =
        client.cronHistory(jobId, offset, limit)
    suspend fun cronRunDetail(jobId: String, filename: String): CronRunDetailResponse =
        client.cronRunDetail(jobId, filename)
    suspend fun cronDeliveryOptions(): CronDeliveryOptionsResponse = client.cronDeliveryOptions()
    suspend fun insights(days: Int = 30): InsightsResponse = client.insights(days)
    /** One provider's quota (#415/#433, iOS `APIClient.providerQuota`). */
    override suspend fun providerQuota(provider: String, refresh: Boolean): ProviderQuotaResponse =
        client.providerQuota(provider, refresh)
    /** The host's active Profile, the Limits widget snapshot's scope (iOS passes it from the screen). */
    override suspend fun activeProfile(): String? =
        client.profiles().active?.trim()?.takeIf { it.isNotEmpty() }
    suspend fun sessions(): List<SessionSummary> = client.sessions(includeArchived = true).sessions.orEmpty()
    suspend fun skills(): List<SkillSummary> = client.skills().skills.orEmpty()
    suspend fun skillContent(name: String, file: String? = null): SkillContentResponse = client.skillContent(name, file)
    suspend fun toggleSkill(name: String, enabled: Boolean): ToggleSkillResponse = client.toggleSkill(name, enabled)
    suspend fun memory(): MemoryResponse = client.memory()
    suspend fun writeMemory(section: String, content: String): MemoryWriteResponse = client.writeMemory(section, content)
    suspend fun settings(): SettingsResponse = client.settings()
    suspend fun updateSettings(showCliSessions: Boolean): SettingsResponse = client.updateSettings(showCliSessions)
    suspend fun updateClaudeCodeSessionVisibility(enabled: Boolean): SettingsResponse =
        client.updateClaudeCodeSessionVisibility(enabled)
    suspend fun updatesCheck(): UpdatesCheckResponse = client.updatesCheck()
    suspend fun updatesCheckForced(): UpdatesCheckResponse = client.updatesCheckForced()
    suspend fun applyUpdate(target: String = "webui"): UpdatesApplyResponse = client.applyUpdate(target)
    /** The host update flow (#211), on this connection's sign-in (iOS `HermesUpdateClient`). */
    fun updateHost(): HermesUpdateHost = HermesUpdateClient(client)
    suspend fun models(): ModelCatalogResponse = client.models()
    override suspend fun providers(): ProvidersResponse = client.providers()
    suspend fun modelsLive(): ModelsLiveResponse = client.modelsLive()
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
}
