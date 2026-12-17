package com.uzairansar.hermex.data.preferences

import android.content.Context
import com.uzairansar.hermex.core.model.ModelSummary
import com.uzairansar.hermex.core.network.HermesJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

/**
 * The Thinking level and Fast setting last chosen for one model (iOS `ModelPreset`, #1750).
 */
@Serializable
data class ModelPreset(
    val effort: String? = null,
    val fast: Boolean? = null,
)

/**
 * One server's remembered Thinking and Fast per model, applied when the model is picked in a
 * Hermes chat (#1750, iOS `ModelPresetStore`). Local only: nothing is written to the host. An
 * unreadable blob is empty.
 */
interface ModelPresetPersisting {
    fun preset(serverUrl: String, key: ModelFavoriteKey): ModelPreset?

    fun recordEffort(serverUrl: String, key: ModelFavoriteKey, effort: String)

    fun recordFast(serverUrl: String, key: ModelFavoriteKey, fast: Boolean)

    fun remove(serverUrl: String)
}

/** The preset keys use the same server/model identity the favorites store uses. */
@Serializable
private data class ModelPresetDocument(
    val presets: Map<String, ModelPreset> = emptyMap(),
)

internal fun ModelFavoriteKey.presetStorageKey(): String =
    "$modelId|${providerId.orEmpty()}"

internal fun ModelSummary.modelFavoriteKeyOrNull(): ModelFavoriteKey? = favoriteKeyOrNull()

/**
 * What a model pick should send, in order: Thinking then Fast. A value equal to the current one,
 * a level the model's ladder lacks, and Fast on a model that hides it are skipped (iOS
 * `HermesChatSettings.applyPreset`, #1750/#1771).
 */
data class ModelPresetApplication(
    val effort: String? = null,
    val fast: Boolean? = null,
)

object ModelPresetPolicy {
    fun plan(
        preset: ModelPreset?,
        currentEffort: String?,
        currentFast: Boolean?,
        effortLevels: List<String>,
        showsEffort: Boolean,
        showsFast: Boolean,
    ): ModelPresetApplication {
        if (preset == null) return ModelPresetApplication()
        val effort = preset.effort?.takeIf { value ->
            showsEffort && value != currentEffort && effortLevels.contains(value)
        }
        val fast = preset.fast?.takeIf { value ->
            showsFast && value != currentFast
        }
        return ModelPresetApplication(effort = effort, fast = fast)
    }
}

class SharedPreferencesModelPresetStore(
    context: Context,
    private val preferencesName: String = "hermex_model_presets",
) : ModelPresetPersisting {
    private val preferences = context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)

    @Synchronized
    override fun preset(serverUrl: String, key: ModelFavoriteKey): ModelPreset? =
        readDocument(serverUrl).presets[key.presetStorageKey()]

    @Synchronized
    override fun recordEffort(serverUrl: String, key: ModelFavoriteKey, effort: String) {
        update(serverUrl, key) { (it ?: ModelPreset()).copy(effort = effort) }
    }

    @Synchronized
    override fun recordFast(serverUrl: String, key: ModelFavoriteKey, fast: Boolean) {
        update(serverUrl, key) { (it ?: ModelPreset()).copy(fast = fast) }
    }

    @Synchronized
    override fun remove(serverUrl: String) {
        preferences.edit().remove(storageKey(serverUrl)).apply()
    }

    private fun update(
        serverUrl: String,
        key: ModelFavoriteKey,
        transform: (ModelPreset?) -> ModelPreset,
    ) {
        val document = readDocument(serverUrl)
        val storageKey = key.presetStorageKey()
        val next = document.copy(
            presets = document.presets + (storageKey to transform(document.presets[storageKey])),
        )
        preferences.edit()
            .putString(storageKey(serverUrl), HermesJson.encodeToString(next))
            .apply()
    }

    private fun readDocument(serverUrl: String): ModelPresetDocument {
        val raw = preferences.getString(storageKey(serverUrl), null) ?: return ModelPresetDocument()
        return runCatching {
            HermesJson.decodeFromString<ModelPresetDocument>(raw)
        }.getOrDefault(ModelPresetDocument())
    }

    private fun storageKey(serverUrl: String): String = "hermes.mobile.modelPresets|$serverUrl"
}
