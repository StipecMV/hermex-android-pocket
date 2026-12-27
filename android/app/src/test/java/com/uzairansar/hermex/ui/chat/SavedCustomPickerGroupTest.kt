package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.ModelSummary
import com.uzairansar.hermex.data.preferences.ModelFavoriteKey
import com.uzairansar.hermex.data.preferences.SavedCustomModelResolver
import com.uzairansar.hermex.ui.shared.pickerRowKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Issue #664: the composer picker's Favorites group lists every starred model at the top
 * (resolved against the host catalog), and Saved Custom keeps the pinned custom entries that are
 * not favorites (#624). Issue #669: Saved Custom holds **only** the Profile's own provider combos
 * (`model.options` `is_user_defined`, the OmniRoute personal/memory models) — a pinned
 * catalog-provider recent stays in its provider group (or Favorites when starred).
 */
class SavedCustomPickerGroupTest {

    private val catalog = listOf(
        ModelSummary(id = "personal-go", name = "personal-go", label = "personal-go", provider = "omniroute"),
        ModelSummary(id = "personal-experiment", name = "personal-experiment", label = "personal-experiment", provider = "omniroute"),
        ModelSummary(id = "memory-stable", name = "memory-stable", label = "memory-stable", provider = "omniroute"),
        ModelSummary(id = "deepseek-v4.1-flash", name = "deepseek-v4.1-flash", label = "deepseek-v4.1-flash", provider = "opencode-go"),
        ModelSummary(id = "subq-savant-1.5", name = "subq-savant-1.5", label = "subq-savant-1.5", provider = "opencode-go"),
        ModelSummary(id = "kimi-k3", name = "kimi-k3", label = "kimi-k3", provider = "opencode-go"),
    )

    private val customProviders = setOf("omniroute")

    private val favoriteKeys = listOf(
        ModelFavoriteKey(modelId = "@opencode-go:deepseek-v4.1-flash", providerId = "opencode-go"),
        ModelFavoriteKey(modelId = "subq-savant-1.5", providerId = "opencode-go"),
    )

    private val recentCustomKeys = listOf(
        ModelFavoriteKey(modelId = "personal-go", providerId = "custom:omniroute"),
        ModelFavoriteKey(modelId = "personal-experiment", providerId = "custom:omniroute"),
    )

    @Test
    fun favoritesComeFirstAndResolveAgainstTheHostCatalog() {
        val groups = customModelGroups(
            catalogModels = catalog,
            selected = null,
            favoriteKeys = favoriteKeys,
            recentKeys = recentCustomKeys,
            query = "",
            isHermesHost = true,
            customProviders = customProviders,
        )

        val favorites = groups.first()
        assertEquals(FAVORITES_MODEL_GROUP_ID, favorites.id)
        assertEquals("Favorites", favorites.title)
        assertTrue("favorites open first", favorites.expandedByDefault)
        assertEquals(listOf("deepseek-v4.1-flash", "subq-savant-1.5"), favorites.models.map { it.id })
        assertEquals(listOf("opencode-go", "opencode-go"), favorites.models.map { it.provider })
        assertTrue("catalog favorites are enabled", favorites.unavailableReasons.isEmpty())

        val saved = groups.single { it.id == "saved-custom-models" }
        assertEquals(listOf("personal-go", "personal-experiment"), saved.models.map { it.id })
        assertEquals("a favorite is not repeated in Saved Custom", false, saved.models.any { it.id == "deepseek-v4.1-flash" })
        assertEquals(true, saved.allowsDelete)
    }

    @Test
    fun savedCustomHoldsOnlyCustomProviderEntries() {
        // #669: OmniRoute combos stay in Saved Custom; pinned catalog-provider recents do not,
        // whether they resolve onto the catalog, are spelled with the catalog slug, or cannot be
        // resolved at all.
        val groups = customModelGroups(
            catalogModels = catalog,
            selected = null,
            favoriteKeys = emptyList(),
            recentKeys = recentCustomKeys + listOf(
                ModelFavoriteKey(modelId = "memory-stable", providerId = "omniroute"),
                ModelFavoriteKey(modelId = "@opencode-go:kimi-k3", providerId = "opencode-go"),
                ModelFavoriteKey(modelId = "deepseek-v4.1-flash", providerId = "opencode-go"),
                ModelFavoriteKey(modelId = "@opencode-go:muse-embed", providerId = "opencode-go"),
            ),
            query = "",
            isHermesHost = true,
            customProviders = customProviders,
        )

        assertTrue("no Favorites group without stars", groups.none { it.id == FAVORITES_MODEL_GROUP_ID })
        val saved = groups.single { it.id == "saved-custom-models" }
        assertEquals(listOf("personal-go", "personal-experiment", "memory-stable"), saved.models.map { it.id })
        assertEquals(listOf("omniroute", "omniroute", "omniroute"), saved.models.map { it.provider })
        assertTrue("every remaining row resolves", saved.unavailableReasons.isEmpty())
    }

    @Test
    fun aHostWithoutTheUserDefinedFlagKeepsOnlyTheCustomSpelling() {
        val groups = customModelGroups(
            catalogModels = catalog,
            selected = null,
            favoriteKeys = emptyList(),
            recentKeys = recentCustomKeys + listOf(
                ModelFavoriteKey(modelId = "memory-stable", providerId = "omniroute"),
                ModelFavoriteKey(modelId = "@opencode-go:kimi-k3", providerId = "opencode-go"),
            ),
            query = "",
            isHermesHost = true,
            customProviders = emptySet(),
        )

        val saved = groups.single { it.id == "saved-custom-models" }
        assertEquals(listOf("personal-go", "personal-experiment"), saved.models.map { it.id })
    }

    @Test
    fun anUnknownFavoriteStaysVisibleDisabledWithAReason() {
        val groups = customModelGroups(
            catalogModels = catalog,
            selected = null,
            favoriteKeys = listOf(ModelFavoriteKey(modelId = "@opencode-go:muse-embed", providerId = "opencode-go")),
            recentKeys = emptyList(),
            query = "",
            isHermesHost = true,
            customProviders = customProviders,
        )

        val favorites = groups.single { it.id == FAVORITES_MODEL_GROUP_ID }
        assertEquals(listOf("@opencode-go:muse-embed"), favorites.models.map { it.id })
        assertEquals(
            SavedCustomModelResolver.UNAVAILABLE_REASON,
            favorites.unavailableReasons[favorites.models.single().pickerRowKey()],
        )
        assertTrue("no Saved Custom group without pinned recents", groups.none { it.id == "saved-custom-models" })
    }

    @Test
    fun anUnknownCustomEntryStaysVisibleAsUnavailable() {
        val groups = customModelGroups(
            catalogModels = catalog,
            selected = null,
            favoriteKeys = emptyList(),
            recentKeys = listOf(ModelFavoriteKey(modelId = "personal-legacy", providerId = "custom:omniroute")),
            query = "",
            isHermesHost = true,
            customProviders = customProviders,
        )

        val saved = groups.single { it.id == "saved-custom-models" }
        assertEquals(listOf("personal-legacy"), saved.models.map { it.id })
        assertEquals(
            SavedCustomModelResolver.UNAVAILABLE_REASON,
            saved.unavailableReasons[saved.models.single().pickerRowKey()],
        )
    }

    @Test
    fun theWebuiGroupsKeepTheirStoredModels() {
        val groups = customModelGroups(
            catalogModels = catalog,
            selected = null,
            favoriteKeys = favoriteKeys,
            recentKeys = recentCustomKeys + ModelFavoriteKey(modelId = "@opencode-go:kimi-k3", providerId = "opencode-go"),
            query = "",
            isHermesHost = false,
        )

        val favorites = groups.first()
        assertEquals(FAVORITES_MODEL_GROUP_ID, favorites.id)
        assertEquals(
            listOf("@opencode-go:deepseek-v4.1-flash", "subq-savant-1.5"),
            favorites.models.map { it.id },
        )
        assertTrue("webui favorites are never disabled", favorites.unavailableReasons.isEmpty())

        val saved = groups.single { it.id == "saved-custom-models" }
        assertEquals(
            "the webui Saved Custom keeps every pinned non-catalog entry",
            listOf("personal-go", "personal-experiment", "@opencode-go:kimi-k3"),
            saved.models.map { it.id },
        )
        assertEquals(
            listOf("custom:omniroute", "custom:omniroute", "opencode-go"),
            saved.models.map { it.provider },
        )
        assertTrue("webui rows are never disabled", saved.unavailableReasons.isEmpty())
        assertFalse(groups.any { it.id == FAVORITES_MODEL_GROUP_ID && it.models.isEmpty() })
    }
}
