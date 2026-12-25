package com.uzairansar.hermex.data.preferences

import com.uzairansar.hermex.core.model.ModelSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Issue #624: the composer's Saved Custom group keeps webui-era favourites — qualified
 * `@provider:model` ids and OmniRoute combos (`custom:omniroute`). On a Hermes host those must
 * map onto the host's `model.options` catalog, and anything the catalog cannot resolve must
 * never reach the host; the webui path stays verbatim.
 */
class SavedCustomModelResolutionTest {

    private val catalog = listOf(
        ModelSummary(id = "deepseek-v4.1-flash", name = "deepseek-v4.1-flash", label = "deepseek-v4.1-flash", provider = "opencode-go"),
        ModelSummary(id = "personal-go", name = "personal-go", label = "personal-go", provider = "opencode-go"),
        ModelSummary(id = "gpt-5", name = "gpt-5", label = "gpt-5", provider = "openai"),
    )

    @Test
    fun qualifiedSavedCustomIdResolvesToTheHostCatalogModelAndProvider() {
        val saved = ModelFavoriteKey(modelId = "@opencode-go:deepseek-v4.1-flash", providerId = "opencode-go")

        val resolved = SavedCustomModelResolver.resolve(saved, catalog, isHermesHost = true)

        assertEquals("deepseek-v4.1-flash", resolved?.id)
        assertEquals("opencode-go", resolved?.provider)
        assertEquals(catalog.first(), resolved)
    }

    @Test
    fun qualifiedSavedCustomIdReadsTheProviderBeforeTheLastColon() {
        val reference = "@opencode-go:deepseek-v4.1-flash".qualifiedModelReferenceOrNull()

        assertEquals(QualifiedModelReference(providerId = "opencode-go", modelId = "deepseek-v4.1-flash"), reference)
        assertEquals(
            QualifiedModelReference(providerId = "vendor:team:model", modelId = "tag"),
            "@vendor:team:model:tag".qualifiedModelReferenceOrNull(),
        )
        assertNull("bare ids are not qualified", "deepseek-v4.1-flash".qualifiedModelReferenceOrNull())
        assertNull("@:missing-provider".qualifiedModelReferenceOrNull())
        assertNull("@provider:".qualifiedModelReferenceOrNull())
        assertNull("@provider".qualifiedModelReferenceOrNull())
    }

    @Test
    fun unresolvableCombosAndUnknownModelsAreNotResolvedOnAHermesHost() {
        val omniRouteCombo = ModelFavoriteKey(modelId = "personal-go", providerId = "custom:omniroute")
        val unknownProvider = ModelFavoriteKey(modelId = "@unknown-provider:deepseek-v4.1-flash", providerId = "unknown-provider")
        val unknownModel = ModelFavoriteKey(modelId = "@opencode-go:missing-model", providerId = "opencode-go")

        assertNull("provider custom:omniroute is not the catalog's opencode-go", SavedCustomModelResolver.resolve(omniRouteCombo, catalog, isHermesHost = true))
        assertNull(SavedCustomModelResolver.resolve(unknownProvider, catalog, isHermesHost = true))
        assertNull(SavedCustomModelResolver.resolve(unknownModel, catalog, isHermesHost = true))
    }

    @Test
    fun unresolvableSavedCustomEntriesAreHiddenFromTheHermesPicker() {
        val visible = SavedCustomModelResolver.resolveSavedCustomModels(
            models = listOf(
                ModelSummary(id = "@opencode-go:deepseek-v4.1-flash", provider = "opencode-go"),
                ModelSummary(id = "personal-go", provider = "custom:omniroute"),
                ModelSummary(id = "@unknown-provider:deepseek-v4.1-flash", provider = "unknown-provider"),
            ),
            catalogModels = catalog,
            isHermesHost = true,
        )

        assertEquals(listOf("deepseek-v4.1-flash"), visible.map { it.id })
        assertTrue(visible.all { it.provider == "opencode-go" })
    }

    @Test
    fun aResolvedCatalogModelStillFindsItsQualifiedSavedFavoriteKey() {
        val resolved = catalog.first()

        val aliases = resolved.savedFavoriteKeyAliases()

        assertTrue(ModelFavoriteKey("@opencode-go:deepseek-v4.1-flash", "opencode-go") in aliases)
        assertTrue(ModelFavoriteKey("deepseek-v4.1-flash", "opencode-go") in aliases)
        assertEquals(
            listOf(ModelFavoriteKey("personal-go", "custom:omniroute")),
            ModelSummary(id = "personal-go", provider = "custom:omniroute").savedFavoriteKeyAliases(),
        )
    }

    @Test
    fun webuiSavedCustomEntriesStayVerbatim() {
        val saved = ModelFavoriteKey(modelId = "@opencode-go:deepseek-v4.1-flash", providerId = "opencode-go")
        val combo = ModelFavoriteKey(modelId = "personal-go", providerId = "custom:omniroute")

        val resolvedSaved = SavedCustomModelResolver.resolve(saved, catalog, isHermesHost = false)
        val resolvedCombo = SavedCustomModelResolver.resolve(combo, catalog, isHermesHost = false)
        assertEquals("@opencode-go:deepseek-v4.1-flash", resolvedSaved?.id)
        assertEquals("opencode-go", resolvedSaved?.provider)
        assertEquals("personal-go", resolvedCombo?.id)
        assertEquals("custom:omniroute", resolvedCombo?.provider)

        val visible = SavedCustomModelResolver.resolveSavedCustomModels(
            models = listOf(resolvedSaved!!, resolvedCombo!!),
            catalogModels = catalog,
            isHermesHost = false,
        )
        assertEquals(listOf("@opencode-go:deepseek-v4.1-flash", "personal-go"), visible.map { it.id })
        assertEquals(listOf("opencode-go", "custom:omniroute"), visible.map { it.provider })
        assertFalse(visible.any { it.provider == null })
    }
}
