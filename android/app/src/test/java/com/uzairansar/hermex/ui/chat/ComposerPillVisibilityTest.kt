package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.ModelSummary
import com.uzairansar.hermex.data.preferences.ModelFavoriteKey
import com.uzairansar.hermex.data.transport.ModelCapabilities
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Issue #612: the composer's Fast and Reasoning pills follow the iOS capability gating
 * (`BotChatControls.showsFast` / `supportsEffort`):
 * - Fast shows when `session.info` reported a fast mode, a model is active, and fast is on or
 *   `capabilities[active]["fast"] != false`;
 * - Reasoning shows when a model is active and `capabilities[active]["reasoning"] != false`.
 * Absent/unknown capabilities read as allowed, and `selectedFast` alone never shows a pill.
 */
class ComposerPillVisibilityTest {

    private val model = ModelSummary(id = "personal-go", provider = "opencode-go")
    private val key = ModelFavoriteKey(modelId = "personal-go", providerId = "opencode-go")

    private fun state(
        fast: Boolean?,
        reasoning: Boolean?,
        selectedFast: Boolean?,
        selectedModel: ModelSummary? = model,
    ): ChatUiState = ChatUiState(
        selectedModel = selectedModel,
        selectedFast = selectedFast,
        modelCapabilities = if (fast == null && reasoning == null) {
            emptyMap()
        } else {
            mapOf(key to ModelCapabilities(fast = fast, reasoning = reasoning))
        },
    )

    @Test
    fun fastIsHiddenWhenTheModelsCapabilitySaysNo() {
        assertFalse(state(fast = false, reasoning = true, selectedFast = false).showsFastControl)
        assertFalse(state(fast = false, reasoning = true, selectedFast = null).showsFastControl)
    }

    @Test
    fun fastShowsWhenTheCapabilityAllowsItOrIsAbsent() {
        assertTrue(state(fast = true, reasoning = true, selectedFast = false).showsFastControl)
        assertTrue("an absent flag reads as allowed, as iOS `!= false`", state(fast = null, reasoning = true, selectedFast = false).showsFastControl)
        assertTrue("a model without any capability map stays permissive", state(fast = null, reasoning = null, selectedFast = false).showsFastControl)
    }

    @Test
    fun fastBeingOnStillShowsThePill() {
        assertTrue(state(fast = false, reasoning = true, selectedFast = true).showsFastControl)
    }

    @Test
    fun selectedFastAloneNeverShowsTheFastPill() {
        assertFalse(
            "no active model means no pill",
            state(fast = true, reasoning = true, selectedFast = true, selectedModel = null).showsFastControl,
        )
        assertFalse(
            "no session.info fast reported means no pill",
            state(fast = true, reasoning = true, selectedFast = null).showsFastControl,
        )
    }

    @Test
    fun reasoningIsHiddenWhenTheModelsCapabilitySaysNo() {
        assertFalse(state(fast = true, reasoning = false, selectedFast = null).showsReasoningControl)
        assertFalse(state(fast = true, reasoning = false, selectedFast = false).showsReasoningControl)
    }

    @Test
    fun reasoningShowsWhenTheCapabilityAllowsItOrIsAbsent() {
        assertTrue(state(fast = true, reasoning = true, selectedFast = null).showsReasoningControl)
        assertTrue(state(fast = true, reasoning = null, selectedFast = null).showsReasoningControl)
        assertTrue(state(fast = null, reasoning = null, selectedFast = null).showsReasoningControl)
    }

    @Test
    fun aModelRestoredWithoutAProviderStillFindsItsCapabilities() {
        val state = ChatUiState(
            selectedModel = ModelSummary(id = "personal-go", provider = null),
            modelCapabilities = mapOf(key to ModelCapabilities(fast = false, reasoning = false)),
        )
        assertFalse(state.showsFastControl)
        assertFalse(state.showsReasoningControl)
    }
}
