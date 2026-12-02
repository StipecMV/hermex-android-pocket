package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.core.model.ModelSummary
import com.uzairansar.hermex.core.model.ProviderSummary
import com.uzairansar.hermex.data.preferences.displayModelTitle
import com.uzairansar.hermex.transport.HermesProfileApplied
import com.uzairansar.hermex.transport.HermesProfileChanges
import com.uzairansar.hermex.transport.HermesProfileDetails
import com.uzairansar.hermex.transport.HermesProfileModel
import com.uzairansar.hermex.ui.shared.ModelPickerSelection

/**
 * A bot's Default Model — the `model` + `provider` pair `profiles.configure` writes and
 * `profiles.describe` reads back (iOS `BotProfileEditor.Draft.model`, a
 * `ModelCatalogOption` whose `id` and `providerID` are both required to write).
 *
 * Both halves are host strings and both are required: iOS refuses a write whose model has no
 * provider (`ProfileChanges.isAdmissible`), so a row that names only `model` cannot be saved
 * and is shown, not edited.
 */
data class BotDefaultModel(
    val id: String,
    val provider: String,
) {
    /** True when the pair can be sent: iOS writes both keys or neither. */
    val isWritable: Boolean
        get() = id.trim().isNotEmpty() && provider.trim().isNotEmpty()

    /** The picker row for this model, matched exactly as the composer's picker does. */
    fun matches(model: ModelSummary): Boolean =
        ModelPickerSelection.isSelected(model, id, provider)

    companion object {
        /** The model a `profiles.describe` answer names, or null when it names none. */
        fun from(details: HermesProfileDetails?): BotDefaultModel? =
            details?.let { from(it.modelId, it.modelProvider) }

        /** The model a `profiles.list` / `/api/profiles` row carries, or null when it names none. */
        fun from(bot: BotSummary): BotDefaultModel? = from(bot.model, bot.provider)

        /** Null unless both halves are non-blank after trimming. */
        fun from(modelId: String?, provider: String?): BotDefaultModel? {
            val id = modelId?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val providerId = provider?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return BotDefaultModel(id, providerId)
        }
    }
}

/**
 * What one `profiles.configure` answered, in the editor's terms (iOS
 * `BotProfileEditor.apply`, `BotProfileEditor.swift:406-411`): the host wrote `model`, or it
 * wants the change confirmed first (`confirm_required` + `confirm_message`), or it wrote
 * nothing. Confirmation is a state of the write, never a success: iOS keeps the selection
 * unsaved until the user confirms.
 */
sealed interface BotModelSaveOutcome {
    data class Saved(val model: BotDefaultModel) : BotModelSaveOutcome

    data class ConfirmationRequired(
        val model: BotDefaultModel,
        val message: String?,
    ) : BotModelSaveOutcome

    data class Failed(
        val model: BotDefaultModel,
        val message: String?,
    ) : BotModelSaveOutcome
}

/**
 * The Default Model write policy, kept out of the composable so it is testable without Compose:
 * which model a bot starts on, the exact `profiles.configure` body, and how its answer reads.
 *
 * The body is built through the merged `HermesProfileChanges` (#166): only `name`, `model` and
 * `provider` travel, plus `confirm_expensive_model: true` on the resent write. A description or
 * soul this screen never read is never sent, so saving a model cannot blank a persona.
 */
object BotDefaultModelPolicy {
    /** The `applied` key the host sets when it wrote the model pair. */
    const val MODEL_FIELD = "model"

    /**
     * Which model to show when the editor opens. A `profiles.describe` answer is authoritative
     * (iOS reads `details.model`, `BotProfileEditor.swift:380-383`); the roster row is the
     * fallback so the current choice is visible before — or without — a socket.
     */
    fun initial(details: HermesProfileDetails?, roster: BotSummary): BotDefaultModel? =
        BotDefaultModel.from(details) ?: BotDefaultModel.from(roster)

    /** One `profiles.configure` that writes the model pair, and nothing else. */
    fun changes(
        botId: String,
        model: BotDefaultModel,
        confirmExpensiveModel: Boolean = false,
    ): HermesProfileChanges = HermesProfileChanges(
        name = botId,
        model = HermesProfileModel(id = model.id.trim(), provider = model.provider.trim()),
        confirmExpensiveModel = confirmExpensiveModel,
    )

    /** How the host's answer reads; iOS checks `applied.model` before `confirm_required`. */
    fun outcome(model: BotDefaultModel, applied: HermesProfileApplied): BotModelSaveOutcome = when {
        applied.applied(MODEL_FIELD) -> BotModelSaveOutcome.Saved(model)
        applied.confirmRequired -> BotModelSaveOutcome.ConfirmationRequired(model, applied.confirmMessage)
        else -> BotModelSaveOutcome.Failed(model, null)
    }
}

/**
 * Copy-free label lookups for the sheet: the catalog name of a model and a provider's display
 * name, falling back to the host's own identifiers. The strings these return are server data or
 * catalog values, never invented UI copy.
 */
object BotModelLabels {
    /** The catalog title for [model] (label, then name, then id), else its raw id. */
    fun modelName(model: BotDefaultModel?, models: List<ModelSummary>): String? {
        val choice = model ?: return null
        val catalogModel = models.firstOrNull { choice.matches(it) }
        return catalogModel?.displayModelTitle ?: choice.id
    }

    /** The provider's display name from `/api/providers`, else the host's provider id. */
    fun providerName(provider: String?, providers: List<ProviderSummary>): String? {
        val id = provider?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val match = providers.firstOrNull { it.id?.equals(id, ignoreCase = true) == true }
        return match?.name?.trim()?.takeIf { it.isNotEmpty() }
            ?: match?.displayName?.trim()?.takeIf { it.isNotEmpty() }
            ?: id
    }
}
