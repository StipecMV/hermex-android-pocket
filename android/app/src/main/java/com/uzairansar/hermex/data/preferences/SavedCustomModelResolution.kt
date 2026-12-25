package com.uzairansar.hermex.data.preferences

import com.uzairansar.hermex.core.model.ModelSummary

/**
 * A webui-era model id qualified as `@<provider>:<model>` (#624): the webui favourites store
 * keeps these ids, while a Hermes host's `model.options` catalog names the bare model plus its
 * provider slug. iOS parses the same shape (`ServerCatalog.swift` `modelIDProviderPrefix`).
 */
data class QualifiedModelReference(
    val providerId: String,
    val modelId: String,
)

/**
 * Reads the provider/model pair from `@<provider>:<model>` (the last colon separates them, the
 * same rule iOS `String.modelIDProviderPrefix` uses). Null for an unqualified or malformed id.
 */
fun String.qualifiedModelReferenceOrNull(): QualifiedModelReference? {
    val trimmed = trim()
    if (!trimmed.startsWith("@")) return null
    val separator = trimmed.lastIndexOf(':')
    if (separator <= 1 || separator == trimmed.lastIndex) return null
    val provider = trimmed.substring(1, separator).trim()
    val model = trimmed.substring(separator + 1).trim()
    if (provider.isEmpty() || model.isEmpty()) return null
    return QualifiedModelReference(providerId = provider, modelId = model)
}

/**
 * Resolves saved custom model entries against the active host's `model.options` catalog (#624).
 *
 * On a webui the stored entry is kept verbatim — the webui accepts its own `@provider:model`
 * ids and OmniRoute combos (`custom:omniroute`). On a Hermes host the catalog is authoritative:
 * a `@<provider>:<model>` entry maps to the catalog's `model=<model>, provider=<provider>` only
 * when both exist there, and an entry that cannot be resolved (an OmniRoute combo, an unknown
 * provider or model) returns null so the picker hides it and the pick code never sends it.
 */
object SavedCustomModelResolver {

    const val MODEL_RESOLUTION_FAILED_MESSAGE = "The host could not resolve that model."

    fun resolve(
        key: ModelFavoriteKey,
        catalogModels: List<ModelSummary>,
        isHermesHost: Boolean,
    ): ModelSummary? = resolve(key.fallbackModel(), catalogModels, isHermesHost)

    fun resolve(
        model: ModelSummary,
        catalogModels: List<ModelSummary>,
        isHermesHost: Boolean,
    ): ModelSummary? {
        if (!isHermesHost) return model
        val rawModelId = model.modelIdentifier?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val qualified = rawModelId.qualifiedModelReferenceOrNull()
        val modelId = qualified?.modelId ?: rawModelId
        val provider = qualified?.providerId ?: model.normalizedProvider ?: return null
        return catalogModels.firstOrNull { candidate ->
            candidate.modelIdentifier?.equals(modelId, ignoreCase = true) == true &&
                candidate.normalizedProvider?.equals(provider, ignoreCase = true) == true
        }
    }

    /** Applies [resolve] to a picker's stored custom models; webui keeps the list unchanged. */
    fun resolveSavedCustomModels(
        models: List<ModelSummary>,
        catalogModels: List<ModelSummary>,
        isHermesHost: Boolean,
    ): List<ModelSummary> {
        if (!isHermesHost) return models
        return models
            .mapNotNull { model -> resolve(model, catalogModels, isHermesHost = true) }
            .distinctBy { model -> model.favoriteKeyOrNull() }
    }
}

/**
 * The stored keys a catalog model may have come from: its own `model|provider` key and the
 * webui-era qualified `@provider:model|provider` key (#624), so the Saved Custom star and delete
 * still find a favourite after [SavedCustomModelResolver] mapped it onto the host catalog.
 */
fun ModelSummary.savedFavoriteKeyAliases(): List<ModelFavoriteKey> {
    val key = favoriteKeyOrNull() ?: return emptyList()
    val modelId = key.modelId
    val provider = key.providerId ?: return listOf(key)
    if (modelId.startsWith("@") || provider.startsWith("custom:", ignoreCase = true)) return listOf(key)
    return listOf(key, ModelFavoriteKey(modelId = "@$provider:$modelId", providerId = provider))
}
