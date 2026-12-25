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
 * map onto the host's `model.options` catalog: the webui `custom:` provider prefix is stripped,
 * a bare model id matches its provider's catalog (or uniquely across providers with no provider
 * stored), and every saved custom entry stays visible — one the catalog cannot resolve is shown
 * disabled with a short reason, never hidden. The webui path stays verbatim.
 */
class SavedCustomModelResolutionTest {

    private val catalog = listOf(
        ModelSummary(id = "personal-go", name = "personal-go", label = "personal-go", provider = "omniroute"),
        ModelSummary(id = "personal-experiment", name = "personal-experiment", label = "personal-experiment", provider = "omniroute"),
        ModelSummary(id = "personal-experiment2", name = "personal-experiment2", label = "personal-experiment2", provider = "omniroute"),
        ModelSummary(id = "deepseek-v4.1-flash", name = "deepseek-v4.1-flash", label = "deepseek-v4.1-flash", provider = "opencode-go"),
        ModelSummary(id = "gpt-5", name = "gpt-5", label = "gpt-5", provider = "openai"),
    )

    @Test
    fun personalGoWithCustomOmnirouteProviderResolvesToTheHostOmnirouteCatalogModel() {
        val saved = ModelFavoriteKey(modelId = "personal-go", providerId = "custom:omniroute")

        val resolved = SavedCustomModelResolver.resolve(saved, catalog, isHermesHost = true)

        assertEquals("personal-go", resolved?.id)
        assertEquals("omniroute", resolved?.provider)
        assertEquals(catalog.first(), resolved)
    }

    @Test
    fun everyPinnedOmnirouteModelWithCustomPrefixResolvesAgainstTheOmnirouteCatalog() {
        listOf("personal-go", "personal-experiment", "personal-experiment2").forEach { modelId ->
            val resolved = SavedCustomModelResolver.resolve(
                ModelFavoriteKey(modelId = modelId, providerId = "custom:omniroute"),
                catalog,
                isHermesHost = true,
            )

            assertEquals("$modelId resolves to the omniroute catalog row", modelId, resolved?.id)
            assertEquals("omniroute", resolved?.provider)
        }
    }

    @Test
    fun customProviderPrefixIsStrippedBeforeMatching() {
        assertEquals("omniroute", "custom:omniroute".canonicalProviderIdOrNull())
        assertEquals("OmniRoute", "CUSTOM:OmniRoute".canonicalProviderIdOrNull())
        assertEquals("opencode-go", "opencode-go".canonicalProviderIdOrNull())
        assertNull("custom:".canonicalProviderIdOrNull())
        assertNull("  ".canonicalProviderIdOrNull())
    }

    @Test
    fun qualifiedSavedCustomIdResolvesToTheHostCatalogModelAndProvider() {
        val saved = ModelFavoriteKey(modelId = "@opencode-go:deepseek-v4.1-flash", providerId = "opencode-go")

        val resolved = SavedCustomModelResolver.resolve(saved, catalog, isHermesHost = true)

        assertEquals("deepseek-v4.1-flash", resolved?.id)
        assertEquals("opencode-go", resolved?.provider)
        assertEquals(catalog.first { it.id == "deepseek-v4.1-flash" }, resolved)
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
    fun aBareModelIdWithNoStoredProviderResolvesAcrossProvidersOnlyWhenUnique() {
        val unique = ModelFavoriteKey(modelId = "gpt-5", providerId = null)
        assertEquals("gpt-5", SavedCustomModelResolver.resolve(unique, catalog, isHermesHost = true)?.id)
        assertEquals("openai", SavedCustomModelResolver.resolve(unique, catalog, isHermesHost = true)?.provider)

        val ambiguousCatalog = catalog + ModelSummary(id = "gpt-5", provider = "omniroute")
        assertNull(
            "a model id present under two providers is ambiguous without a stored provider",
            SavedCustomModelResolver.resolve(unique, ambiguousCatalog, isHermesHost = true),
        )
    }

    @Test
    fun unknownCombosAndUnknownModelsStillDoNotResolveOnAHermesHost() {
        val unknownProvider = ModelFavoriteKey(modelId = "@unknown-provider:deepseek-v4.1-flash", providerId = "unknown-provider")
        val unknownModel = ModelFavoriteKey(modelId = "@opencode-go:missing-model", providerId = "opencode-go")
        val unknownOmnirouteModel = ModelFavoriteKey(modelId = "personal-missing", providerId = "custom:omniroute")

        assertNull("an unknown @provider never guesses another provider's model", SavedCustomModelResolver.resolve(unknownProvider, catalog, isHermesHost = true))
        assertNull(SavedCustomModelResolver.resolve(unknownModel, catalog, isHermesHost = true))
        assertNull(SavedCustomModelResolver.resolve(unknownOmnirouteModel, catalog, isHermesHost = true))
    }

    @Test
    fun everySavedCustomEntryStaysVisibleAndUnresolvableOnesAreDisabledWithAReason() {
        val rows = SavedCustomModelResolver.resolveSavedCustomModels(
            models = listOf(
                ModelSummary(id = "personal-go", provider = "custom:omniroute"),
                ModelSummary(id = "personal-experiment", provider = "custom:omniroute"),
                ModelSummary(id = "@opencode-go:deepseek-v4.1-flash", provider = "opencode-go"),
                ModelSummary(id = "@opencode-go:muse-embed", provider = "opencode-go"),
            ),
            catalogModels = catalog,
            isHermesHost = true,
        )

        assertEquals("all pinned saved customs stay visible", 4, rows.size)
        assertEquals(
            listOf("personal-go", "personal-experiment", "deepseek-v4.1-flash", "@opencode-go:muse-embed"),
            rows.map { it.model.id },
        )
        assertEquals(
            listOf("omniroute", "omniroute", "opencode-go", "opencode-go"),
            rows.map { it.model.provider },
        )
        assertTrue(rows.take(3).all { it.isResolved && it.unavailableReason == null })
        val unresolved = rows.last()
        assertFalse("an unknown combo is not resolved", unresolved.isResolved)
        assertEquals(SavedCustomModelResolver.UNAVAILABLE_REASON, unresolved.unavailableReason)
        assertEquals("Not available", unresolved.unavailableReason)
    }

    @Test
    fun aResolvedCatalogModelStillFindsItsWebuiEraSavedFavoriteKeys() {
        val resolvedOmniroute = catalog.first { it.id == "personal-go" && it.provider == "omniroute" }

        val aliases = resolvedOmniroute.savedFavoriteKeyAliases()

        assertTrue(ModelFavoriteKey("personal-go", "omniroute") in aliases)
        assertTrue(ModelFavoriteKey("personal-go", "custom:omniroute") in aliases)
        assertTrue(ModelFavoriteKey("@omniroute:personal-go", "omniroute") in aliases)
        assertEquals(
            "the stored webui custom: spelling is what the picker starred/deletes",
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
        assertEquals(listOf("@opencode-go:deepseek-v4.1-flash", "personal-go"), visible.map { it.model.id })
        assertEquals(listOf("opencode-go", "custom:omniroute"), visible.map { it.model.provider })
        assertTrue(visible.all { it.isResolved && it.unavailableReason == null })
    }
}
