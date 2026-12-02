package com.uzairansar.hermex.ui.shared

import com.uzairansar.hermex.core.model.ModelSummary
import com.uzairansar.hermex.core.model.ProviderSummary
import com.uzairansar.hermex.data.preferences.modelIdentifier
import com.uzairansar.hermex.data.preferences.normalizedProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression cover for the one picker behind the composer, Settings > Default Model and the
 * Default Profile sheet (#45/#46, iOS `2739afe3`/`b4f1d4b4`).
 *
 * Before the refactor the composer and Settings each answered "is this row the selected one?"
 * with their own comparison, and the two answers drifted: Settings compared the raw model id and
 * provider (case- and whitespace-sensitive, bare provider meaning "any"), the composer compared
 * `ModelSummary.matchesSelection`. The merged code answers both surfaces with
 * [ModelPickerSelection], so a value chosen on one surface has to come back selected on the
 * other, and it has to come back as exactly one row.
 */
class SharedPickerSelectionParityTest {
    private val catalog = listOf(
        ModelSummary(id = "gpt-5", provider = "openai", label = "GPT-5"),
        ModelSummary(id = "claude-sonnet", provider = "anthropic", label = "Claude Sonnet"),
        ModelSummary(id = "shared-model", provider = "openai", label = "Shared (OpenAI)"),
        ModelSummary(id = "shared-model", provider = "custom", label = "Shared (Custom)"),
        ModelSummary(id = null, name = "legacy-model", provider = null, label = "Legacy"),
    )

    /** What the composer's sheet asks of a row: is this the model the composer would send? */
    private fun composerSelects(model: ModelSummary, selected: ModelSummary): Boolean =
        ModelPickerSelection.isSelected(model, selected)

    /** What Settings' Default Model dialog asks of a row for the saved server value. */
    private fun settingsSelects(model: ModelSummary, modelId: String?, providerId: String?): Boolean =
        ModelPickerSelection.isSystemDefault(model, modelId, providerId)

    @Test
    fun aChoiceSavedInSettingsComesBackAsTheComposersSelectionAndViceVersa() {
        catalog.forEach { chosen ->
            val modelId = requireNotNull(chosen.modelIdentifier)
            val providerId = chosen.normalizedProvider
            // What Settings POSTs and later reads back from the server.
            val savedPair = modelId to providerId

            // Settings -> composer: the composer is handed the saved pair as its current model.
            val composerSelection = ModelSummary(id = savedPair.first, provider = savedPair.second)
            assertEquals(chosen, ModelPickerSelection.resolveSelected(catalog, savedPair.first, savedPair.second))
            assertEquals(listOf(chosen), catalog.filter { composerSelects(it, composerSelection) })
            assertEquals(listOf(chosen), catalog.filter { settingsSelects(it, savedPair.first, savedPair.second) })

            // Composer -> Settings: a model picked in the composer is what Settings shows selected.
            val composerPick = ModelSummary(id = chosen.modelIdentifier, provider = chosen.normalizedProvider)
            assertEquals(
                catalog.filter { composerSelects(it, composerPick) },
                catalog.filter { settingsSelects(it, chosen.modelIdentifier, chosen.normalizedProvider) },
            )
        }
    }

    @Test
    fun aServerValueThatDiffersInCaseOrPaddingStillSelectsTheSameRowOnBothSurfaces() {
        val padded = ModelSummary(id = " GPT-5 ", provider = " OPENAI ")
        val row = catalog.first()

        assertTrue(composerSelects(row, padded))
        assertTrue(settingsSelects(row, " GPT-5 ", " OPENAI "))
        assertEquals(listOf(row), catalog.filter { composerSelects(it, padded) })
        assertEquals(listOf(row), catalog.filter { settingsSelects(it, " GPT-5 ", " OPENAI ") })

        // A row the server itself returned with different casing is the same model.
        val casedRow = ModelSummary(id = "GPT-5", provider = "OpenAI", label = "GPT-5")
        assertTrue(composerSelects(casedRow, padded))
        assertTrue(settingsSelects(casedRow, "gpt-5", "openai"))
    }

    @Test
    fun aBareServerDefaultMarksEveryProviderRowExactlyLikeTheComposerDoes() {
        val settingsRows = catalog.filter { settingsSelects(it, "shared-model", null) }
        val composerRows = catalog.filter { composerSelects(it, ModelSummary(id = "shared-model")) }

        // The server default names a model, not a provider: both rows of that id are candidates.
        assertEquals(listOf(catalog[2], catalog[3]), settingsRows)
        assertEquals(settingsRows, composerRows)

        // A provider-qualified value narrows it to one row on both surfaces.
        assertEquals(listOf(catalog[3]), catalog.filter { settingsSelects(it, "shared-model", "custom") })
        assertEquals(
            listOf(catalog[3]),
            catalog.filter { composerSelects(it, ModelSummary(id = "shared-model", provider = "custom")) },
        )
    }

    @Test
    fun aValueTheCatalogNoLongerListsSelectsNoRowOnEitherSurface() {
        val retired = "local-llama" to "ollama"

        assertNull(ModelPickerSelection.resolveSelected(catalog, retired.first, retired.second))
        assertTrue(catalog.none { settingsSelects(it, retired.first, retired.second) })
        assertTrue(catalog.none { composerSelects(it, ModelSummary(id = retired.first, provider = retired.second)) })
        // It is still the active value, so it renders as selected where it is shown at all.
        val retiredModel = ModelSummary(id = retired.first, provider = retired.second)
        assertTrue(composerSelects(retiredModel, retiredModel))
        assertTrue(settingsSelects(retiredModel, retired.first, retired.second))
    }

    @Test
    fun bothSurfacesGroupAndFilterTheSameCatalogIdentically() {
        val providers = listOf(
            ProviderSummary(id = "OpenAI", name = "OpenAI"),
            ProviderSummary(id = "anthropic", name = "Anthropic"),
        )

        listOf("", "sonnet", "shared", "custom", "no-such-model").forEach { query ->
            // The composer renders groups without provider metadata, Settings with it.
            val composerGroups = ModelPickerSelection.groups(catalog, emptyList(), query, idPrefix = "catalog")
            val settingsGroups = ModelPickerSelection.groups(catalog, providers, query)

            assertEquals(
                composerGroups.flatMap { group -> group.models.map { it.modelIdentifier } },
                settingsGroups.flatMap { group -> group.models.map { it.modelIdentifier } },
            )
            assertEquals(
                composerGroups.map { group -> group.providerId },
                settingsGroups.map { group -> group.providerId },
            )
            assertEquals(composerGroups.size, settingsGroups.size)
        }

        val groups = ModelPickerSelection.groups(catalog, providers, "")
        val choices = ModelPickerSelection.providerChoices(catalog, providers)
        // The composer's custom-model provider dropdown offers exactly the grouped provider ids.
        assertEquals(groups.mapNotNull { it.providerId }, choices.map { it.id })
        // Provider display names are matched case-insensitively on both surfaces; the
        // provider-less tail group is titled the same way everywhere.
        assertEquals(listOf("OpenAI", "Anthropic", "custom", "Models"), groups.map { it.title })
        assertEquals(listOf("OpenAI", "Anthropic", "custom"), choices.map { it.name })
    }
}
