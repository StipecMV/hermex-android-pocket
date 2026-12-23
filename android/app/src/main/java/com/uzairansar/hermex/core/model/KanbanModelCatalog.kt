package com.uzairansar.hermex.core.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * One model a Kanban Card can be pinned to, as `GET /api/plugins/kanban/model-options` answers
 * (iOS `ModelCatalogOption`, `Models/ServerCatalog.swift:650`). [displayName] is the model id the
 * host lists; [providerId] is the provider row's slug when the host sends one.
 */
data class KanbanModelOption(
    val id: String,
    val displayName: String,
    val providerId: String? = null,
) {
    /** Selection identity compared by the editor (iOS `ModelFavoriteKey(modelID:providerID:)`). */
    val favoriteKey: Pair<String, String?> get() = id to providerId
}

/** One provider row of the model-options answer (iOS `ModelCatalogGroup`). */
data class KanbanModelGroup(
    val id: String,
    val name: String,
    val providerId: String?,
    val models: List<KanbanModelOption>,
)

/**
 * Decodes the bundled Kanban plugin's `GET /model-options` the way iOS
 * `HermesModelCatalog` (`Networking/Hermes/HermesModelCatalog.swift`) reads it: providers in
 * wire order, duplicate slugs and unauthenticated rows skipped, unavailable and duplicate models
 * dropped, a provider with no models skipped, and the group named by `name`, then `label`, then
 * its slug. The `models` list carries plain strings; a non-string entry is skipped as `.text`
 * would in iOS.
 */
internal fun parseKanbanModelOptions(payload: JsonElement?): List<KanbanModelGroup> {
    val providers = ((payload as? JsonObject)?.get("providers") as? JsonArray)
        ?: return emptyList()
    val seenProviders = mutableSetOf<String>()
    return providers.mapNotNull { element ->
        val row = element as? JsonObject ?: return@mapNotNull null
        val provider = row["slug"].kanbanText()?.takeIf { it.isNotEmpty() }
            ?: return@mapNotNull null
        if (!seenProviders.add(provider)) return@mapNotNull null
        if (row["authenticated"].kanbanFlag() == false) return@mapNotNull null
        val unavailable = (row["unavailable_models"] as? JsonArray)
            .orEmpty()
            .mapNotNull { it.kanbanText() }
            .toSet()
        val seenModels = mutableSetOf<String>()
        val options = (row["models"] as? JsonArray).orEmpty().mapNotNull { value ->
            val id = value.kanbanText()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            if (id in unavailable || !seenModels.add(id)) return@mapNotNull null
            KanbanModelOption(id = id, displayName = id, providerId = provider)
        }
        if (options.isEmpty()) return@mapNotNull null
        val name = row["name"].kanbanText()?.takeIf { it.isNotEmpty() }
            ?: row["label"].kanbanText()?.takeIf { it.isNotEmpty() }
            ?: provider
        KanbanModelGroup(id = provider, name = name, providerId = provider, models = options)
    }
}

private fun JsonElement?.kanbanText(): String? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is kotlinx.serialization.json.JsonNull || !primitive.isString) return null
    return primitive.content
}

private fun JsonElement?.kanbanFlag(): Boolean? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is kotlinx.serialization.json.JsonNull || primitive.isString) return null
    return primitive.booleanOrNull
}
