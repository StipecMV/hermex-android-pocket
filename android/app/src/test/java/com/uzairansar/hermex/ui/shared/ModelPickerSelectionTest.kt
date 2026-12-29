package com.uzairansar.hermex.ui.shared

import com.uzairansar.hermex.core.model.ModelSummary
import com.uzairansar.hermex.data.preferences.favoriteKeyOrNull
import com.uzairansar.hermex.core.model.ProfileSummary
import com.uzairansar.hermex.core.model.ProviderSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelPickerSelectionTest {
    private val catalog = listOf(
        ModelSummary(id = "gpt-5", provider = "openai", label = "GPT-5"),
        ModelSummary(id = "claude-sonnet", provider = "anthropic", label = "Claude Sonnet"),
    )

    @Test
    fun emptyListProducesNoGroupsAndNoSelection() {
        val groups = ModelPickerSelection.groups(emptyList(), emptyList(), "")
        assertTrue(groups.isEmpty())
        assertNull(ModelPickerSelection.resolveSelected(emptyList(), "gpt-5", "openai"))
        assertFalse(ModelPickerSelection.isSelected(catalog.first(), null))
    }

    @Test
    fun currentModelMissingFromListIsNeverSelectedButSelectionSurvives() {
        val groups = ModelPickerSelection.groups(catalog, emptyList(), "")
        val missing = ModelSummary(id = "local-llama", provider = "ollama")

        assertEquals(2, groups.size)
        assertNull(ModelPickerSelection.resolveSelected(catalog, "local-llama", "ollama"))
        assertTrue(catalog.none { ModelPickerSelection.isSelected(it, missing) })
        // The picker keeps showing the active value even though the catalog lacks it.
        assertTrue(ModelPickerSelection.isSelected(missing, "local-llama", "ollama"))
    }

    @Test
    fun systemDefaultEntryMatchesBareModelIdAndAnyProvider() {
        val withoutProvider = catalog.first()
        assertTrue(ModelPickerSelection.isSystemDefault(withoutProvider, "gpt-5", null))
        assertTrue(ModelPickerSelection.isSystemDefault(withoutProvider, "gpt-5", "openai"))
        assertFalse(ModelPickerSelection.isSystemDefault(withoutProvider, "gpt-5", "anthropic"))
        assertFalse(ModelPickerSelection.isSystemDefault(withoutProvider, "claude-sonnet", "openai"))
        assertFalse(ModelPickerSelection.isSystemDefault(withoutProvider, null, "openai"))
    }

    @Test
    fun sameValueSelectedInComposerAndDefaultModelSurfaces() {
        val model = catalog.first()
        val composerSelection = ModelSummary(id = "gpt-5", provider = "openai")
        val serverDefault = "gpt-5" to "openai"

        assertTrue(ModelPickerSelection.isSelected(model, composerSelection))
        assertTrue(ModelPickerSelection.isSystemDefault(model, serverDefault.first, serverDefault.second))
        // ...and the reverse: a value chosen in Settings shows selected in the composer.
        assertTrue(ModelPickerSelection.isSelected(model, ModelSummary(id = serverDefault.first, provider = serverDefault.second)))
    }

    @Test
    fun selectionIsCaseInsensitiveAcrossBothSurfaces() {
        val model = ModelSummary(id = "GPT-5", provider = "OpenAI", label = "GPT-5")

        assertTrue(ModelPickerSelection.isSelected(model, "gpt-5", "openai"))
        assertTrue(ModelPickerSelection.isSystemDefault(model, "gpt-5", "OPENAI"))
        assertFalse(ModelPickerSelection.isSelected(model, "gpt-5", "anthropic"))
        // A bare ID (server default) matches regardless of the model's provider.
        assertTrue(ModelPickerSelection.isSystemDefault(model, "gpt-5", null))
    }

    @Test
    fun groupsUseProviderDisplayNamesAndDropEmptyGroups() {
        val providers = listOf(ProviderSummary(id = "anthropic", name = "Anthropic"))
        val groups = ModelPickerSelection.groups(catalog, providers, "sonnet")

        assertEquals(1, groups.size)
        assertEquals("Anthropic", groups.single().title)
        assertEquals("anthropic", groups.single().providerId)
        assertEquals(listOf("claude-sonnet"), groups.single().models.map { it.id })
    }

    @Test
    fun searchMatchesTitleIdentifierAndProviderAndBlankQueryDoesNotFilter() {
        assertEquals(2, ModelPickerSelection.groups(catalog, emptyList(), "  ").size)
        assertTrue(ModelPickerSelection.matchesQuery(catalog.first(), "GPT"))
        assertTrue(ModelPickerSelection.matchesQuery(catalog.first(), "openai"))
        assertTrue(ModelPickerSelection.matchesQuery(catalog.last(), "claude-sonnet"))
        assertFalse(ModelPickerSelection.matchesQuery(catalog.first(), "gemini"))
    }

    @Test
    fun profilePickerSelectionAndServerDefaultBadgeRule() {
        val profiles = listOf(
            ProfileSummary(name = "default", isDefault = true),
            ProfileSummary(name = "work", isActive = true),
        )

        assertTrue(ProfilePickerSelection.isSelected(profiles.first(), "default"))
        assertTrue(ProfilePickerSelection.isSelected(profiles.first(), "  DEFAULT "))
        assertFalse(ProfilePickerSelection.isSelected(profiles.first(), "work"))
        assertFalse(ProfilePickerSelection.isSelected(ProfileSummary(displayName = "No name"), "default"))
        assertEquals("default", ProfilePickerSelection.serverDefault(profiles)?.name)
    }

    /** #676: a provider-less target used to check every same-named provider row (two ✓). */
    @Test
    fun aProviderLessSelectionMarksOneRowOnlyNotEverySameNamedProvider() {
        val duplicates = listOf(
            ModelSummary(id = "deepseek-v4.1-flash", provider = "opencode-go"),
            ModelSummary(id = "deepseek-v4.1-flash", provider = "opencode-zen"),
            ModelSummary(id = "deepseek-v4.1-flash", provider = "omniroute"),
        )
        val selected = ModelSummary(id = "deepseek-v4.1-flash", provider = null)

        val key = ModelPickerSelection.selectedRowKey(duplicates, selected)

        assertEquals(duplicates.first().favoriteKeyOrNull(), key)
        assertEquals(1, duplicates.count { it.favoriteKeyOrNull() == key })
    }

    @Test
    fun aSelectionWithAProviderMarksOnlyThatProvidersRow() {
        val duplicates = listOf(
            ModelSummary(id = "deepseek-v4.1-flash", provider = "opencode-go"),
            ModelSummary(id = "deepseek-v4.1-flash", provider = "opencode-zen"),
            ModelSummary(id = "deepseek-v4.1-flash", provider = "omniroute"),
        )
        val selected = ModelSummary(id = "deepseek-v4.1-flash", provider = "opencode-zen")

        assertEquals(duplicates[1].favoriteKeyOrNull(), ModelPickerSelection.selectedRowKey(duplicates, selected))
    }

    @Test
    fun aSelectionStillMarksItsOwnRowWhileTheCatalogIsEmpty() {
        val selected = ModelSummary(id = "deepseek-v4.1-flash", provider = "opencode-go")

        assertEquals(selected.favoriteKeyOrNull(), ModelPickerSelection.selectedRowKey(emptyList(), selected))
        assertNull(ModelPickerSelection.selectedRowKey(emptyList(), null))
    }

    /** #690: a provider that names no catalog row (host alias) still marks one row. */
    @Test
    fun anUnmatchedProviderStillMarksOneRow() {
        val models = listOf(
            ModelSummary(id = "deepseek-v4.1-flash", provider = "opencode-go"),
            ModelSummary(id = "deepseek-v4.1-flash", provider = "opencode-zen"),
        )
        val selected = ModelSummary(id = "deepseek-v4.1-flash", provider = "opencode")

        assertEquals(models.first().favoriteKeyOrNull(), ModelPickerSelection.selectedRowKey(models, selected))
    }
}
