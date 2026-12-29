package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.ModelSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ModelCatalogSelectionTest {
    @Test
    fun uniqueModelMatchSurvivesProviderAliasDifference() {
        val model = ModelSummary(
            id = "cx/gpt-5.6-sol",
            label = "GPT-5.6 Sol",
            provider = "custom:local-localhost-20128",
        )

        assertEquals(
            model,
            listOf(model).firstMatchingCatalogModel("cx/gpt-5.6-sol", "custom"),
        )
    }

    @Test
    fun exactProviderWinsWhenModelExistsAcrossProviders() {
        val openAi = ModelSummary(id = "shared-model", provider = "openai")
        val custom = ModelSummary(id = "shared-model", provider = "custom")

        assertEquals(
            custom,
            listOf(openAi, custom).firstMatchingCatalogModel("shared-model", "custom"),
        )
    }

    @Test
    fun unmatchedProviderDoesNotGuessBetweenAmbiguousModels() {
        val models = listOf(
            ModelSummary(id = "shared-model", provider = "openai"),
            ModelSummary(id = "shared-model", provider = "custom"),
        )

        assertNull(models.firstMatchingCatalogModel("shared-model", "unknown-provider"))
    }

    /** #690: the host reports a provider alias (`opencode`) for a catalog slug (`opencode-zen`). */
    @Test
    fun aHostProviderAliasResolvesToItsCatalogSlug() {
        val models = listOf(
            ModelSummary(id = "deepseek-v4.1-flash", provider = "opencode-zen"),
            ModelSummary(id = "deepseek-v4.1-flash", provider = "opencode-go"),
        )

        assertEquals(
            models[0],
            models.firstMatchingCatalogModel("deepseek-v4.1-flash", "opencode"),
        )
    }

    @Test
    fun aProviderFamilyStillDisambiguatesByTheAliasNotJustThePrefix() {
        val models = listOf(
            ModelSummary(id = "glm-5.3-fast", provider = "opencode-zen"),
            ModelSummary(id = "glm-5.3-fast", provider = "opencode-go"),
        )

        assertEquals(models[1], models.firstMatchingCatalogModel("glm-5.3-fast", "go"))
    }
}
