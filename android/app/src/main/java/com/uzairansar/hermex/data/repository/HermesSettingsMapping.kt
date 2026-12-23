package com.uzairansar.hermex.data.repository

import com.uzairansar.hermex.core.model.HermesUpdateCheck
import com.uzairansar.hermex.core.model.HermesUpdateOffer
import com.uzairansar.hermex.core.model.ModelCatalogResponse
import com.uzairansar.hermex.core.model.ModelSummary
import com.uzairansar.hermex.core.model.ProviderModel
import com.uzairansar.hermex.core.model.ProviderSummary
import com.uzairansar.hermex.core.model.ProvidersResponse
import com.uzairansar.hermex.core.model.SettingsResponse
import com.uzairansar.hermex.core.model.UpdateTargetInfo
import com.uzairansar.hermex.core.model.UpdatesCheckResponse
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlin.math.roundToInt

/**
 * Hermes host Settings reads (#533): the host has no webui `/api/providers`, `/api/settings`
 * or `/api/models`; its providers and model catalogue come from the gateway's `model.options`
 * (iOS `HermesInsightsClient.providers` / `HermesModelCatalog`), its settings from
 * `GET /api/config` (iOS `HermesREST.config`). Every field decodes tolerantly.
 */
internal data class HermesModelOptionsProvider(
    val slug: String,
    val name: String?,
    val authenticated: Boolean?,
    val models: List<String>,
    val unavailableModels: Set<String>,
    val modelsTotal: Int?,
) {
    val isAuthenticated: Boolean get() = authenticated != false
    val availableModels: List<String>
        get() = models.filter { it !in unavailableModels }.distinct()

    fun toProviderSummary(): ProviderSummary = ProviderSummary(
        id = slug,
        name = name ?: slug,
        configured = authenticated,
        displayName = name,
        hasKey = isAuthenticated,
        models = availableModels.map { ProviderModel(id = it, label = it) },
        modelsTotal = modelsTotal ?: models.size,
    )
}

internal fun hermesModelOptionsProviders(reply: JsonObject): List<HermesModelOptionsProvider> {
    val rows = reply["providers"] as? JsonArray ?: return emptyList()
    val seen = mutableSetOf<String>()
    return rows.mapNotNull { element ->
        val row = element as? JsonObject ?: return@mapNotNull null
        val slug = row["slug"].hermesText() ?: return@mapNotNull null
        if (!seen.add(slug)) return@mapNotNull null
        val unavailable = (row["unavailable_models"] as? JsonArray).orEmpty()
            .mapNotNull { it.hermesText() }
            .toSet()
        val models = (row["models"] as? JsonArray).orEmpty().mapNotNull { value ->
            when (value) {
                is JsonPrimitive -> value.hermesText()
                is JsonObject -> value["id"].hermesText() ?: value["name"].hermesText()
                else -> null
            }
        }
        HermesModelOptionsProvider(
            slug = slug,
            name = row["name"].hermesText(),
            authenticated = row["authenticated"].hermesBoolean(),
            models = models,
            unavailableModels = unavailable,
            modelsTotal = row["total_models"].hermesInt(),
        )
    }
}

/** `model.options` as the webui `ProvidersResponse` the Settings Providers dialog renders. */
internal fun hermesModelOptionsProvidersResponse(reply: JsonObject): ProvidersResponse =
    ProvidersResponse(
        providers = hermesModelOptionsProviders(reply).map { it.toProviderSummary() },
        activeProvider = reply["provider"].hermesText(),
    )

/** `model.options` as the webui `ModelCatalogResponse`: authenticated providers' models. */
internal fun hermesModelOptionsCatalog(reply: JsonObject): ModelCatalogResponse {
    val providers = hermesModelOptionsProviders(reply)
    val models = providers.filter { it.isAuthenticated }.flatMap { provider ->
        provider.availableModels.map { id ->
            ModelSummary(id = id, name = id, label = id, provider = provider.slug)
        }
    }
    return ModelCatalogResponse(
        models = models,
        providers = providers.map { it.toProviderSummary() },
        activeProvider = reply["provider"].hermesText(),
        defaultModel = reply["model"].hermesText(),
    )
}

/** `GET /api/config` as the webui `SettingsResponse` the Settings screen loads. */
internal fun hermesSettingsFromConfig(config: JsonObject): SettingsResponse {
    val model = config["model"]
    val modelObject = model as? JsonObject
    val defaultModel = if (modelObject != null) {
        modelObject["default"].hermesText() ?: modelObject["name"].hermesText()
    } else {
        model.hermesText()
    }
    val defaultProvider = config["provider"].hermesText()
        ?: config["model_provider"].hermesText()
        ?: modelObject?.get("provider").hermesText()
    return SettingsResponse(
        webuiVersion = config["webui_version"].hermesText(),
        botName = config["bot_name"].hermesText(),
        showCliSessions = config["show_cli_sessions"].hermesBoolean(),
        showClaudeCodeSessions = config["show_claude_code_sessions"].hermesBoolean(),
        defaultModel = defaultModel,
        defaultModelProvider = defaultProvider,
    )
}

/** Maps the host's update check into the webui check shape for callers that still read it. */
internal fun hermesUpdateCheckResponse(check: HermesUpdateCheck): UpdatesCheckResponse {
    val available = check.updateAvailable || check.offer == HermesUpdateOffer.MoveBack
    return UpdatesCheckResponse(
        webui = UpdateTargetInfo(
            name = "hermes",
            // #564: keep the host's sentinel (-1) or omission as-is; a count is never invented.
            behind = check.behind,
            currentSha = check.currentVersion,
            updateAvailable = available,
        ),
        disabled = false,
    )
}

private fun JsonElement?.hermesText(): String? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    return primitive.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
}

private fun JsonElement?.hermesBoolean(): Boolean? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    primitive.booleanOrNull?.let { return it }
    return when (primitive.contentOrNull?.trim()?.lowercase()) {
        "true", "1", "yes", "on" -> true
        "false", "0", "no", "off" -> false
        else -> null
    }
}

private fun JsonElement?.hermesInt(): Int? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    return primitive.intOrNull
        ?: primitive.doubleOrNull?.takeIf { it.isFinite() }?.roundToInt()
        ?: primitive.contentOrNull?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() }?.roundToInt()
}
