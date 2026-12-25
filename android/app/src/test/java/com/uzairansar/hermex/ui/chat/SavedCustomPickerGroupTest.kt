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
 * Issue #624: the composer's Saved Custom group is the person's pinned models. Every stored
 * entry stays in the group on a Hermes host; a row the host catalog can resolve maps onto the
 * catalog model and provider, and a row it cannot resolve stays visible but disabled with the
 * short reason the shared picker surface renders.
 */
class SavedCustomPickerGroupTest {

    private val catalog = listOf(
        ModelSummary(id = "personal-go", name = "personal-go", label = "personal-go", provider = "omniroute"),
        ModelSummary(id = "personal-experiment", name = "personal-experiment", label = "personal-experiment", provider = "omniroute"),
        ModelSummary(id = "deepseek-v4.1-flash", name = "deepseek-v4.1-flash", label = "deepseek-v4.1-flash", provider = "opencode-go"),
    )

    private val pinnedKeys = listOf(
        ModelFavoriteKey(modelId = "personal-go", providerId = "custom:omniroute"),
        ModelFavoriteKey(modelId = "personal-experiment", providerId = "custom:omniroute"),
        ModelFavoriteKey(modelId = "@opencode-go:deepseek-v4.1-flash", providerId = "opencode-go"),
        ModelFavoriteKey(modelId = "@opencode-go:muse-embed", providerId = "opencode-go"),
    )

    @Test
    fun allPinnedSavedCustomEntriesStayVisibleAndOnlyTheUnknownOneIsDisabledWithAReason() {
        val groups = customModelGroups(
            catalogModels = catalog,
            selected = null,
            favoriteKeys = pinnedKeys,
            recentKeys = emptyList(),
            query = "",
            isHermesHost = true,
        )

        val saved = groups.single { it.id == "saved-custom-models" }
        assertEquals(
            listOf("personal-go", "personal-experiment", "deepseek-v4.1-flash", "@opencode-go:muse-embed"),
            saved.models.map { it.id },
        )
        assertEquals(listOf("omniroute", "omniroute", "opencode-go", "opencode-go"), saved.models.map { it.provider })

        val unknownRow = saved.models.last()
        assertEquals(
            SavedCustomModelResolver.UNAVAILABLE_REASON,
            saved.unavailableReasons[unknownRow.pickerRowKey()],
        )
        assertTrue(
            "resolved rows are enabled",
            saved.models.dropLast(1).none { it.pickerRowKey() in saved.unavailableReasons },
        )
        assertEquals(
            "only the unresolvable pinned row carries a reason",
            setOf(unknownRow.pickerRowKey()),
            saved.unavailableReasons.keys,
        )
    }

    @Test
    fun anUnknownPinnedRowIsNeverDroppedEvenWhenNothingResolves() {
        val groups = customModelGroups(
            catalogModels = catalog,
            selected = null,
            favoriteKeys = listOf(ModelFavoriteKey(modelId = "personal-go", providerId = "custom:missing")),
            recentKeys = emptyList(),
            query = "",
            isHermesHost = true,
        )

        val saved = groups.single { it.id == "saved-custom-models" }
        assertEquals(listOf("personal-go"), saved.models.map { it.id })
        assertEquals("custom:missing", saved.models.single().provider)
        assertFalse(saved.unavailableReasons.isEmpty())
        assertEquals(
            SavedCustomModelResolver.UNAVAILABLE_REASON,
            saved.unavailableReasons[saved.models.single().pickerRowKey()],
        )
    }

    @Test
    fun theWebuiSavedCustomGroupIsUnchanged() {
        val groups = customModelGroups(
            catalogModels = catalog,
            selected = null,
            favoriteKeys = pinnedKeys,
            recentKeys = emptyList(),
            query = "",
            isHermesHost = false,
        )

        val saved = groups.single { it.id == "saved-custom-models" }
        assertEquals(
            listOf("personal-go", "personal-experiment", "@opencode-go:deepseek-v4.1-flash", "@opencode-go:muse-embed"),
            saved.models.map { it.id },
        )
        assertEquals(
            listOf("custom:omniroute", "custom:omniroute", "opencode-go", "opencode-go"),
            saved.models.map { it.provider },
        )
        assertTrue("webui rows are never disabled", saved.unavailableReasons.isEmpty())
    }
}
