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
 * not favorites — the OmniRoute personal/memory models a chat pins on use (#624). Issue #624:
 * every pinned Saved Custom entry stays visible on a Hermes host; a row the host catalog can
 * resolve maps onto the catalog model and provider, and a row it cannot resolve stays visible
 * but disabled with the short reason the shared picker surface renders.
 */
class SavedCustomPickerGroupTest {

    private val catalog = listOf(
        ModelSummary(id = "personal-go", name = "personal-go", label = "personal-go", provider = "omniroute"),
        ModelSummary(id = "personal-experiment", name = "personal-experiment", label = "personal-experiment", provider = "omniroute"),
        ModelSummary(id = "deepseek-v4.1-flash", name = "deepseek-v4.1-flash", label = "deepseek-v4.1-flash", provider = "opencode-go"),
        ModelSummary(id = "subq-savant-1.5", name = "subq-savant-1.5", label = "subq-savant-1.5", provider = "opencode-go"),
    )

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
    fun anUnknownFavoriteStaysVisibleDisabledWithAReason() {
        val groups = customModelGroups(
            catalogModels = catalog,
            selected = null,
            favoriteKeys = listOf(ModelFavoriteKey(modelId = "@opencode-go:muse-embed", providerId = "opencode-go")),
            recentKeys = emptyList(),
            query = "",
            isHermesHost = true,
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
    fun savedCustomKeepsPinnedRecentsResolvedAgainstTheHostCatalog() {
        val groups = customModelGroups(
            catalogModels = catalog,
            selected = null,
            favoriteKeys = emptyList(),
            recentKeys = recentCustomKeys + ModelFavoriteKey(modelId = "@opencode-go:muse-embed", providerId = "opencode-go"),
            query = "",
            isHermesHost = true,
        )

        assertTrue("no Favorites group without stars", groups.none { it.id == FAVORITES_MODEL_GROUP_ID })
        val saved = groups.single { it.id == "saved-custom-models" }
        assertEquals(
            listOf("personal-go", "personal-experiment", "@opencode-go:muse-embed"),
            saved.models.map { it.id },
        )
        assertEquals(listOf("omniroute", "omniroute", "opencode-go"), saved.models.map { it.provider })
        val unknownRow = saved.models.last()
        assertEquals(
            "only the unresolvable pinned row carries a reason",
            setOf(unknownRow.pickerRowKey()),
            saved.unavailableReasons.keys,
        )
    }

    @Test
    fun theWebuiGroupsKeepTheirStoredModels() {
        val groups = customModelGroups(
            catalogModels = catalog,
            selected = null,
            favoriteKeys = favoriteKeys,
            recentKeys = recentCustomKeys,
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
        assertEquals(listOf("personal-go", "personal-experiment"), saved.models.map { it.id })
        assertEquals(listOf("custom:omniroute", "custom:omniroute"), saved.models.map { it.provider })
        assertTrue("webui rows are never disabled", saved.unavailableReasons.isEmpty())
        assertFalse(groups.any { it.id == FAVORITES_MODEL_GROUP_ID && it.models.isEmpty() })
    }
}
