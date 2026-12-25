package com.uzairansar.hermex.data.preferences

import com.uzairansar.hermex.core.model.ModelSummary

private const val CUSTOM_PROVIDER_PREFIX = "custom:"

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
 * Strips the webui-era `custom:` provider prefix (`custom:omniroute` -> `omniroute`, #624) so a
 * saved entry can match the Hermes host's `model.options` provider slug. Null when nothing is
 * left to match.
 */
fun String.canonicalProviderIdOrNull(): String? {
    val trimmed = trim()
    val withoutPrefix = if (trimmed.startsWith(CUSTOM_PROVIDER_PREFIX, ignoreCase = true)) {
        trimmed.substring(CUSTOM_PROVIDER_PREFIX.length).trim()
    } else {
        trimmed
    }
    return withoutPrefix.takeIf { it.isNotEmpty() }
}

/**
 * One row of the picker's Saved Custom group after resolution against the host catalog (#624).
 * Saved Custom entries are pinned/favourite models: every one stays visible. A row the host
 * catalog cannot resolve keeps its stored [model] and carries a short [unavailableReason] the
 * picker renders so the row is shown disabled instead of hidden.
 */
data class ResolvedSavedCustomModel(
    val model: ModelSummary,
    val unavailableReason: String? = null,
) {
    val isResolved: Boolean get() = unavailableReason == null
}

/**
 * Resolves saved custom model entries against the active host's `model.options` catalog (#624).
 *
 * On a webui the stored entry is kept verbatim — the webui accepts its own `@provider:model`
 * ids and OmniRoute combos (`custom:omniroute`). On a Hermes host the catalog is authoritative:
 *  - a `@<provider>:<model>` entry maps to the catalog's `model=<model>, provider=<provider>`;
 *  - a bare model id matches the stored provider's catalog after stripping `custom:` from the
 *    provider (`custom:omniroute` -> `omniroute`);
 *  - a bare model id with no stored provider matches across providers when the id is unique.
 * An entry that cannot be resolved stays visible (see [resolveSavedCustomModels]) and the pick
 * code never sends it to the host.
 */
object SavedCustomModelResolver {

    const val MODEL_RESOLUTION_FAILED_MESSAGE = "The host could not resolve that model."

    /** Existing localized copy key shown on a pinned row the host catalog cannot resolve. */
    const val UNAVAILABLE_REASON = "Not available"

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
        val provider = (qualified?.providerId ?: model.normalizedProvider)?.canonicalProviderIdOrNull()
        val candidates = catalogModels.filter { candidate ->
            listOfNotNull(candidate.id, candidate.name)
                .any { value -> value.trim().equals(modelId, ignoreCase = true) } &&
                (provider == null || candidate.normalizedProvider?.equals(provider, ignoreCase = true) == true)
        }
        if (provider != null) return candidates.firstOrNull()
        // No provider stored: only a model id that names exactly one catalog model resolves.
        return candidates.singleOrNull()
    }

    /**
     * Applies [resolve] to a picker's stored custom models and keeps every entry: a resolved one
     * maps onto the catalog model, an unresolvable one stays visible and disabled with
     * [UNAVAILABLE_REASON]. Webui keeps the list unchanged.
     */
    fun resolveSavedCustomModels(
        models: List<ModelSummary>,
        catalogModels: List<ModelSummary>,
        isHermesHost: Boolean,
    ): List<ResolvedSavedCustomModel> {
        if (!isHermesHost) return models.map { model -> ResolvedSavedCustomModel(model = model) }
        val rows = models.map { model ->
            resolve(model, catalogModels, isHermesHost = true)
                ?.let { resolved -> ResolvedSavedCustomModel(model = resolved) }
                ?: ResolvedSavedCustomModel(model = model, unavailableReason = UNAVAILABLE_REASON)
        }
        return rows.distinctBy { row -> row.model.favoriteKeyOrNull() }
    }
}

/**
 * The stored keys a model may have come from: its own `model|provider` key, the webui-era
 * qualified `@provider:model|provider` key and the webui-era `custom:<provider>` spelling
 * (#624), so the Saved Custom star and delete still find a favourite after
 * [SavedCustomModelResolver] mapped it onto the host catalog.
 */
fun ModelSummary.savedFavoriteKeyAliases(): List<ModelFavoriteKey> {
    val key = favoriteKeyOrNull() ?: return emptyList()
    val modelId = key.modelId
    val provider = key.providerId ?: return listOf(key)
    if (modelId.startsWith("@")) return listOf(key)
    return buildList {
        add(key)
        if (!provider.startsWith(CUSTOM_PROVIDER_PREFIX, ignoreCase = true)) {
            add(ModelFavoriteKey(modelId = "@$provider:$modelId", providerId = provider))
            add(ModelFavoriteKey(modelId = modelId, providerId = "$CUSTOM_PROVIDER_PREFIX$provider"))
        }
    }
}
